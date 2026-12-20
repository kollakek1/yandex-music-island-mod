param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$Root
)

# Идемпотентно патчит 2 smali-файла декомпилированного apktool-дерева Яндекс Музыки 2026.12.2
# (папка-корень apktool, где лежат smali/, smali_classes2/...):
#   smali_classes2/exm.smali -> IslandBrowse.onGetChildren(...)  в начале H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;
#                               IslandBrowse.onSubscribe(...)    в начале J(Lu0n;Ljava/lang/String;Lswm;)Lkji;
#   smali_classes2/qwm.smali -> IslandBrowse.onGetLibraryRoot(...) в начале b(Lu0n;Lswm;)Lwkk;
#                               IslandBrowse.onGetItem(...)        в начале e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;
#                               IslandBrowse.onAddMediaItems(...)  в начале c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;
# Ничего вне переданного корня не изменяется. Повторный запуск ничего не дублирует.
#
# ВАЖНО: скрипт не пересекается с apply-core-patches.ps1 (helper), который патчит
# smali/ixm.smali, smali_classes2/twm.smali, smali_classes3/b14.smali.
# После этого скрипта обязательно запустите apply-legacy-gates.ps1 (снимает session-command
# гейты Media3 в zwm/r4a/rs2, иначе com.vivo.musicwidgetmix не доходит до наших колбэков).

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $Root)) {
    Write-Error "Root not found: $Root"
    exit 1
}
$rootPath = (Resolve-Path -LiteralPath $Root).Path

$exmPath = Join-Path $rootPath 'smali_classes2\exm.smali'
$qwmPath = Join-Path $rootPath 'smali_classes2\qwm.smali'
foreach ($p in @($exmPath, $qwmPath)) {
    if (-not (Test-Path -LiteralPath $p)) {
        Write-Error "Required smali file not found: $p"
        exit 1
    }
}

function Read-Utf8 {
    param([string]$Path)
    $sr = New-Object System.IO.StreamReader($Path, [System.Text.Encoding]::UTF8, $true)
    try { return $sr.ReadToEnd() } finally { $sr.Dispose() }
}

function Split-TextLines {
    param([string]$Text, [ref]$NewLine)
    if ($Text.Contains("`r`n")) { $NewLine.Value = "`r`n" } else { $NewLine.Value = "`n" }
    $list = New-Object System.Collections.Generic.List[string]
    foreach ($l in ($Text -split "`r?`n")) { $list.Add($l) }
    return ,$list
}

function Save-TextLines {
    param([string]$Path, $Lines, [string]$NewLine)
    $out = [string]::Join($NewLine, $Lines.ToArray())
    [System.IO.File]::WriteAllText($Path, $out, (New-Object System.Text.UTF8Encoding($false)))
}

# Патчит один метод: добавляет 1 locals-регистр (vN) и вставляет трамплин сразу после .locals.
# Возвращает 'patched' либо 'already'.
function Patch-SmaliMethod {
    param(
        [string]$FilePath,
        [string]$MethodPattern,     # regex на строку .method
        [string]$Marker,            # подстрока-маркер idempotency (имя нашего метода IslandBrowse)
        [string[]]$BodyTemplate,    # строки кода; {R} -> scratch-регистр, {LABEL} -> метка
        [string]$Label
    )

    $nl = "`n"
    $lines = Split-TextLines (Read-Utf8 $FilePath) ([ref]$nl)
    $methodStart = -1
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i].Trim() -match $MethodPattern) { $methodStart = $i; break }
    }
    if ($methodStart -lt 0) {
        Write-Error "$([IO.Path]::GetFileName($FilePath)): method matching /$MethodPattern/ not found"
        exit 1
    }
    $methodEnd = -1
    for ($i = $methodStart + 1; $i -lt $lines.Count; $i++) {
        if ($lines[$i].Trim() -eq '.end method') { $methodEnd = $i; break }
    }
    if ($methodEnd -lt 0) {
        Write-Error "$([IO.Path]::GetFileName($FilePath)): .end method not found for /$MethodPattern/"
        exit 1
    }
    for ($i = $methodStart; $i -lt $methodEnd; $i++) {
        if ($lines[$i].Contains($Marker)) {
            return 'already'
        }
    }

    $localsIdx = -1
    $localsVal = -1
    for ($i = $methodStart + 1; $i -lt $methodEnd; $i++) {
        $t = $lines[$i].Trim()
        if ($t -match '^\.locals\s+(\d+)$') {
            $localsIdx = $i
            $localsVal = [int]$Matches[1]
            break
        }
        if ($t -match '^\.registers\s+\d+$') {
            Write-Error "$([IO.Path]::GetFileName($FilePath)): method /$MethodPattern/ uses .registers; refusing to patch blindly"
            exit 1
        }
        if ($t -ne '' -and -not $t.StartsWith('.') -and -not $t.StartsWith('#')) {
            Write-Error "$([IO.Path]::GetFileName($FilePath)): first instruction before .locals in /$MethodPattern/; refusing"
            exit 1
        }
    }
    if ($localsIdx -lt 0) {
        Write-Error "$([IO.Path]::GetFileName($FilePath)): .locals directive not found in /$MethodPattern/"
        exit 1
    }

    $scratch = 'v' + $localsVal
    $newLocals = $localsVal + 1
    # Убедимся, что исходный код метода не использует числовой регистр vN (он станет нашим scratch).
    $regRe = '(?<![A-Za-z0-9_])' + [regex]::Escape($scratch) + '(?![0-9A-Za-z_])'
    for ($i = $methodStart + 1; $i -lt $methodEnd; $i++) {
        if ($lines[$i] -match $regRe) {
            Write-Error "$([IO.Path]::GetFileName($FilePath)): register $scratch is already used in /$MethodPattern/; refusing"
            exit 1
        }
    }

    $oldLocalsLine = $lines[$localsIdx]
    $indent = '    '
    if ($oldLocalsLine -match '^(\s*)\.locals') { $indent = $Matches[1] }
    $lines[$localsIdx] = $indent + '.locals ' + $newLocals

    $inject = New-Object System.Collections.Generic.List[string]
    foreach ($tpl in $BodyTemplate) {
        $code = $tpl.Replace('{R}', $scratch).Replace('{LABEL}', $Label)
        if ($code.StartsWith(':')) {
            $inject.Add($code)
        } elseif ($code -eq '') {
            $inject.Add('')
        } else {
            $inject.Add($indent + $code)
        }
    }
    # Вставляем блок после .locals
    $lines.InsertRange($localsIdx + 1, $inject)
    Save-TextLines $FilePath $lines $nl
    return 'patched'
}

$results = New-Object System.Collections.Generic.List[string]
$changed = 0

# --------------------------------------------------------------------------- exm.smali
$res = Patch-SmaliMethod -FilePath $exmPath `
    -MethodPattern '^\.method\s+(?:public\s+)?final\s+H\(Lu0n;Ljava/lang/String;ILswm;\)Lu1l;$' `
    -Marker 'Lcom/kolla/ymisland/IslandBrowse;->onGetChildren' `
    -Label ':island_browse_H_orig' `
    -BodyTemplate @(
        'invoke-static/range {p1 .. p4}, Lcom/kolla/ymisland/IslandBrowse;->onGetChildren(Ljava/lang/Object;Ljava/lang/String;ILjava/lang/Object;)Ljava/lang/Object;',
        '',
        'move-result-object {R}',
        '',
        'if-eqz {R}, {LABEL}',
        '',
        'check-cast {R}, Lu1l;',
        '',
        'return-object {R}',
        '',
        '{LABEL}'
    )
if ($res -eq 'patched') { $changed++ }
$results.Add("exm.H(Lu0n;Ljava/lang/String;ILswm;)Lu1l: $res")

$res = Patch-SmaliMethod -FilePath $exmPath `
    -MethodPattern '^\.method\s+(?:public\s+)?final\s+J\(Lu0n;Ljava/lang/String;Lswm;\)Lkji;$' `
    -Marker 'Lcom/kolla/ymisland/IslandBrowse;->onSubscribe' `
    -Label ':island_browse_J_orig' `
    -BodyTemplate @(
        'invoke-static/range {p1 .. p3}, Lcom/kolla/ymisland/IslandBrowse;->onSubscribe(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/Object;',
        '',
        'move-result-object {R}',
        '',
        'if-eqz {R}, {LABEL}',
        '',
        'check-cast {R}, Lkji;',
        '',
        'return-object {R}',
        '',
        '{LABEL}'
    )
if ($res -eq 'patched') { $changed++ }
$results.Add("exm.J(Lu0n;Ljava/lang/String;Lswm;)Lkji: $res")

# --------------------------------------------------------------------------- qwm.smali
$res = Patch-SmaliMethod -FilePath $qwmPath `
    -MethodPattern '^\.method\s+(?:public\s+)?final\s+b\(Lu0n;Lswm;\)Lwkk;$' `
    -Marker 'Lcom/kolla/ymisland/IslandBrowse;->onGetLibraryRoot' `
    -Label ':island_browse_b_orig' `
    -BodyTemplate @(
        'invoke-static/range {p1 .. p2}, Lcom/kolla/ymisland/IslandBrowse;->onGetLibraryRoot(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;',
        '',
        'move-result-object {R}',
        '',
        'if-eqz {R}, {LABEL}',
        '',
        'check-cast {R}, Lwkk;',
        '',
        'return-object {R}',
        '',
        '{LABEL}'
    )
if ($res -eq 'patched') { $changed++ }
$results.Add("qwm.b(Lu0n;Lswm;)Lwkk: $res")

$res = Patch-SmaliMethod -FilePath $qwmPath `
    -MethodPattern '^\.method\s+(?:public\s+)?final\s+e\(Ltwm;Lu0n;Ljava/lang/String;\)Lkji;$' `
    -Marker 'Lcom/kolla/ymisland/IslandBrowse;->onGetItem' `
    -Label ':island_browse_e_orig' `
    -BodyTemplate @(
        'invoke-static/range {p1 .. p3}, Lcom/kolla/ymisland/IslandBrowse;->onGetItem(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;',
        '',
        'move-result-object {R}',
        '',
        'if-eqz {R}, {LABEL}',
        '',
        'check-cast {R}, Lkji;',
        '',
        'return-object {R}',
        '',
        '{LABEL}'
    )
if ($res -eq 'patched') { $changed++ }
$results.Add("qwm.e(Ltwm;Lu0n;Ljava/lang/String;)Lkji: $res")

$res = Patch-SmaliMethod -FilePath $qwmPath `
    -MethodPattern '^\.method\s+(?:public\s+)?final\s+c\(Ltwm;Lu0n;Ljava/util/List;\)Lu1l;$' `
    -Marker 'Lcom/kolla/ymisland/IslandBrowse;->onAddMediaItems' `
    -Label ':island_browse_c_orig' `
    -BodyTemplate @(
        'invoke-static/range {p1 .. p3}, Lcom/kolla/ymisland/IslandBrowse;->onAddMediaItems(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/List;)Ljava/lang/Object;',
        '',
        'move-result-object {R}',
        '',
        'if-eqz {R}, {LABEL}',
        '',
        'check-cast {R}, Lu1l;',
        '',
        'return-object {R}',
        '',
        '{LABEL}'
    )
if ($res -eq 'patched') { $changed++ }
$results.Add("qwm.c(Ltwm;Lu0n;Ljava/util/List;)Lu1l: $res")

foreach ($r in $results) { Write-Output $r }
Write-Output "Done. Changed methods: $changed (root: $rootPath)"
exit 0
