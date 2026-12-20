param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$Root
)

# Идемпотентно патчит 3 smali-файла декомпилированного apktool-дерева Яндекс Музыки 2026.12.2:
#   smali/ixm.smali          -> IslandPatch.onBuildMetadata(p1) в начале <init>(Lhxm;)V
#   smali_classes2/twm.smali -> IslandPatch.onSessionCreated(p0) перед return-void в <init>(...)V
#   smali_classes3/b14.smali -> IslandPatch.onAuthHeader(v1) перед добавлением заголовка Authorization
#
# ВАЖНО (лимит DEX): в оригинальном APK dex-файлы classes2.dex и classes3.dex уже содержат
# ровно 65536 method_ids (16-битный предел DEX). Любая новая ссылка на метод (вызов IslandPatch.*)
# в этих dex-файлах переполняет пул методов (smali: "Unsigned short value out of range: 65536").
# Поэтому twm.smali и b14.smali после патча переносятся в новый root\smali_classes8\:
#   classes2 без twm: 65521 method_ids (+15 свободных слотов), classes3 без b14: 65517 (+19);
#   smali_classes8 (twm+b14) собирается в dex и объединяется с Java-классами helper/browse
#   в новый classes8.dex (см. build-helper.ps1 -MovedSmali <root>\smali_classes8).
# Пути smali_classes2/exm.smali, qwm.smali (их патчит browse-агент) не меняются.
# Ничего вне переданного корня не изменяется. Повторный запуск ничего не дублирует.

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $Root)) {
    Write-Error "Root not found: $Root"
    exit 1
}
$rootPath = (Resolve-Path -LiteralPath $Root).Path
$ixmPath = Join-Path $rootPath 'smali\ixm.smali'
$twmOrig = Join-Path $rootPath 'smali_classes2\twm.smali'
$b14Orig = Join-Path $rootPath 'smali_classes3\b14.smali'
$relocDir = Join-Path $rootPath 'smali_classes8'
$twmReloc = Join-Path $relocDir 'twm.smali'
$b14Reloc = Join-Path $relocDir 'b14.smali'

if (-not (Test-Path -LiteralPath $ixmPath)) { Write-Error "Required smali file not found: $ixmPath"; exit 1 }
if (-not (Test-Path -LiteralPath $twmOrig) -and -not (Test-Path -LiteralPath $twmReloc)) {
    Write-Error "twm.smali not found in smali_classes2 or smali_classes8"
    exit 1
}
if (-not (Test-Path -LiteralPath $b14Orig) -and -not (Test-Path -LiteralPath $b14Reloc)) {
    Write-Error "b14.smali not found in smali_classes3 or smali_classes8"
    exit 1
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

$changedCount = 0

# --------------------------------------------------------------------------- 1. smali/ixm.smali
$nlIxm = "`n"
$lines = Split-TextLines (Read-Utf8 $ixmPath) ([ref]$nlIxm)
$methodStart = -1
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i].Trim() -match '^\.method\s+(public\s+)?constructor\s+<init>\(Lhxm;\)V$') {
        $methodStart = $i
        break
    }
}
if ($methodStart -lt 0) { Write-Error "ixm.smali: method <init>(Lhxm;)V not found"; exit 1 }
$methodEnd = -1
for ($i = $methodStart + 1; $i -lt $lines.Count; $i++) {
    if ($lines[$i].Trim() -eq '.end method') { $methodEnd = $i; break }
}
if ($methodEnd -lt 0) { Write-Error "ixm.smali: .end method for <init>(Lhxm;)V not found"; exit 1 }
$already = $false
for ($i = $methodStart; $i -lt $methodEnd; $i++) {
    if ($lines[$i].Contains('Lcom/kolla/ymisland/IslandPatch;->onBuildMetadata')) { $already = $true; break }
}
if ($already) {
    Write-Output "ixm.smali: already patched (skip)"
} else {
    $localsIdx = -1
    for ($i = $methodStart + 1; $i -lt $methodEnd; $i++) {
        if ($lines[$i].Trim() -match '^\.locals\s+\d+$') { $localsIdx = $i; break }
        if ($lines[$i].Trim() -match '^\.registers\s+\d+$') {
            Write-Error "ixm.smali: method uses .registers instead of .locals; refusing to patch blindly"
            exit 1
        }
    }
    if ($localsIdx -lt 0) { Write-Error "ixm.smali: .locals directive not found in <init>(Lhxm;)V"; exit 1 }
    $lines.Insert($localsIdx + 1, '    invoke-static {p1}, Lcom/kolla/ymisland/IslandPatch;->onBuildMetadata(Ljava/lang/Object;)V')
    Save-TextLines $ixmPath $lines $nlIxm
    Write-Output "ixm.smali: PATCHED (onBuildMetadata inserted after .locals at line $($localsIdx + 2))"
    $changedCount++
}

# --------------------------------------------------------------------------- 2. twm.smali (+ перенос в smali_classes8)
$twmPath = if (Test-Path -LiteralPath $twmOrig) { $twmOrig } else { $twmReloc }
$nlTwm = "`n"
$lines = Split-TextLines (Read-Utf8 $twmPath) ([ref]$nlTwm)
$methodStart = -1
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i].Trim() -match '^\.method\s+(public\s+)?constructor\s+<init>\(') {
        $methodStart = $i
        break
    }
}
if ($methodStart -lt 0) { Write-Error "twm.smali: constructor <init>(...)V not found"; exit 1 }
$methodEnd = -1
for ($i = $methodStart + 1; $i -lt $lines.Count; $i++) {
    if ($lines[$i].Trim() -eq '.end method') { $methodEnd = $i; break }
}
if ($methodEnd -lt 0) { Write-Error "twm.smali: .end method for constructor not found"; exit 1 }
$already = $false
$returns = New-Object System.Collections.Generic.List[int]
for ($i = $methodStart; $i -lt $methodEnd; $i++) {
    $t = $lines[$i].Trim()
    if ($t.Contains('Lcom/kolla/ymisland/IslandPatch;->onSessionCreated')) { $already = $true }
    if ($t -eq 'return-void') { $returns.Add($i) }
}
$twmPatchedNow = $false
if ($already) {
    Write-Output "twm.smali: already patched"
} else {
    if ($returns.Count -ne 1) {
        Write-Error "twm.smali: expected exactly one return-void in constructor, found $($returns.Count)"
        exit 1
    }
    $retIdx = $returns[0]
    $lines.Insert($retIdx, '    invoke-static {p0}, Lcom/kolla/ymisland/IslandPatch;->onSessionCreated(Ljava/lang/Object;)V')
    Save-TextLines $twmPath $lines $nlTwm
    $twmPatchedNow = $true
    Write-Output "twm.smali: PATCHED (onSessionCreated inserted before return-void at line $($retIdx + 1))"
    $changedCount++
}
if ($twmPath -eq $twmOrig) {
    if (-not (Test-Path -LiteralPath $relocDir)) { New-Item -ItemType Directory -Force -Path $relocDir | Out-Null }
    Move-Item -LiteralPath $twmOrig -Destination $twmReloc -Force
    Write-Output "twm.smali: relocated smali_classes2/twm.smali -> smali_classes8/twm.smali (frees method_ids in classes2)"
    $changedCount++
} else {
    Write-Output "twm.smali: already relocated in smali_classes8/twm.smali"
}

# --------------------------------------------------------------------------- 3. b14.smali (+ перенос в smali_classes8)
$b14Path = if (Test-Path -LiteralPath $b14Orig) { $b14Orig } else { $b14Reloc }
$nlB14 = "`n"
$lines = Split-TextLines (Read-Utf8 $b14Path) ([ref]$nlB14)
$anchors = New-Object System.Collections.Generic.List[int]
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i].Trim() -match '^const-string\s+v2,\s*"Authorization"$') { $anchors.Add($i) }
}
if ($anchors.Count -lt 1) { Write-Error "b14.smali: anchor const-string v2, `"Authorization`" not found"; exit 1 }
$insertedAny = $false
$alreadyAny = $false
for ($a = $anchors.Count - 1; $a -ge 0; $a--) {
    $idx = $anchors[$a]
    $hasNew = $false
    $hasInit = $false
    $hasOauth = $false
    $alreadyHere = $false
    $lo = [Math]::Max(0, $idx - 40)
    for ($j = $lo; $j -lt $idx; $j++) {
        $t = $lines[$j].Trim()
        if ($t.Contains('Lcom/kolla/ymisland/IslandPatch;->onAuthHeader')) { $alreadyHere = $true; break }
        if ($t -eq 'new-instance v11, Ljen;') { $hasNew = $true }
        if ($t.Contains('invoke-direct {v11}, Ljava/lang/Object;-><init>()V')) { $hasInit = $true }
    }
    $lo2 = [Math]::Max(0, $idx - 140)
    for ($j = $lo2; $j -lt $idx; $j++) {
        if ($lines[$j].Trim() -match '^const-string\s+v3,\s*"OAuth "$') { $hasOauth = $true; break }
    }
    if ($alreadyHere) { $alreadyAny = $true; continue }
    if (-not ($hasNew -and $hasInit -and $hasOauth)) {
        Write-Error "b14.smali: anchor at line $($idx + 1) does not look like the OAuth Authorization block (new=$hasNew, init=$hasInit, oauth=$hasOauth); refusing to patch"
        exit 1
    }
    $lines.Insert($idx, '    invoke-static {v1}, Lcom/kolla/ymisland/IslandPatch;->onAuthHeader(Ljava/lang/String;)V')
    $insertedAny = $true
}
if ($insertedAny) {
    Save-TextLines $b14Path $lines $nlB14
    Write-Output "b14.smali: PATCHED (onAuthHeader inserted before Authorization header)"
    $changedCount++
} elseif ($alreadyAny) {
    Write-Output "b14.smali: already patched"
} else {
    Write-Error "b14.smali: nothing patched"
    exit 1
}
if ($b14Path -eq $b14Orig) {
    if (-not (Test-Path -LiteralPath $relocDir)) { New-Item -ItemType Directory -Force -Path $relocDir | Out-Null }
    Move-Item -LiteralPath $b14Orig -Destination $b14Reloc -Force
    Write-Output "b14.smali: relocated smali_classes3/b14.smali -> smali_classes8/b14.smali (frees method_ids in classes3)"
    $changedCount++
} else {
    Write-Output "b14.smali: already relocated in smali_classes8/b14.smali"
}

Write-Output "Done. Changes: $changedCount (root: $rootPath)"
Write-Output "Relocated smali for combined classes8.dex: $relocDir"
exit 0
