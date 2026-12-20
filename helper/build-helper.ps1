param(
    # Дополнительные Java-исходники (файлы или папки), например IslandBrowse.java.
    # Компилируются вместе с helper и попадают в тот же classes8.dex.
    [string[]]$Sources = @(),
    # Smali-файлы/папки, перенесённые из переполненных dex (apply-core-patches.ps1 кладёт
    # twm.smali и b14.smali в <root>\smali_classes8). Собираются smali.jar и мержатся d8
    # с Java-классами в один classes8.dex. Пример: -MovedSmali C:\path\apktool\smali_classes8
    [string[]]$MovedSmali = @(),
    # Куда класть результат (по умолчанию <helper>\out).
    [string]$OutDir = '',
    # Имя итогового dex-файла (он же будет лежать в out\dex\<DexName> и out\<DexName>).
    [string]$DexName = 'classes8.dex',
    # Только скомпилировать классы, не собирать dex.
    [switch]$NoDex
)

# Собирает Java-классы com.kolla.ymisland.* в out\helper-classes и dex (classes8.dex) через d8.
# Примеры:
#   .\build-helper.ps1
#   .\build-helper.ps1 -MovedSmali "C:\work\apktool\smali_classes8"
#   .\build-helper.ps1 -MovedSmali "C:\work\apktool\smali_classes8" -Sources ..\browse\src\com\kolla\ymisland\IslandBrowse.java
#   .\build-helper.ps1 -Sources @('..\browse\src') -OutDir .\out-browse
#   .\build-helper.ps1 -NoDex

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
if ([string]::IsNullOrWhiteSpace($OutDir)) { $OutDir = Join-Path $here 'out' }
if (-not [System.IO.Path]::IsPathRooted($OutDir)) { $OutDir = [System.IO.Path]::GetFullPath((Join-Path (Get-Location).Path $OutDir)) }

function Find-AndroidJar {
    $candidates = New-Object System.Collections.Generic.List[string]
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk'), 'C:\Android\Sdk')) {
        if ([string]::IsNullOrWhiteSpace($sdk)) { continue }
        $p35 = Join-Path $sdk 'platforms\android-35\android.jar'
        if (Test-Path -LiteralPath $p35) { return $p35 }
        $platDir = Join-Path $sdk 'platforms'
        if (Test-Path -LiteralPath $platDir) {
            $dirs = Get-ChildItem -LiteralPath $platDir -Directory | Sort-Object Name -Descending
            foreach ($d in $dirs) {
                $jar = Join-Path $d.FullName 'android.jar'
                if (Test-Path -LiteralPath $jar) { $candidates.Add($jar) }
            }
        }
    }
    if ($candidates.Count -gt 0) { return $candidates[0] }
    return $null
}

function Find-D8Jar {
    $sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk'), 'C:\Android\Sdk')
    foreach ($sdk in $sdkRoots) {
        if ([string]::IsNullOrWhiteSpace($sdk)) { continue }
        $preferred = Join-Path $sdk 'build-tools\35.0.0\lib\d8.jar'
        if (Test-Path -LiteralPath $preferred) { return $preferred }
        $bt = Join-Path $sdk 'build-tools'
        if (Test-Path -LiteralPath $bt) {
            $dirs = Get-ChildItem -LiteralPath $bt -Directory | Sort-Object Name -Descending
            foreach ($d in $dirs) {
                $jar = Join-Path $d.FullName 'lib\d8.jar'
                if (Test-Path -LiteralPath $jar) { return $jar }
            }
        }
    }
    return $null
}

$androidJar = Find-AndroidJar
if (-not $androidJar) { Write-Error 'android.jar not found (set ANDROID_HOME or install platforms;android-35)'; exit 1 }
$d8Jar = $null
if (-not $NoDex) {
    $d8Jar = Find-D8Jar
    if (-not $d8Jar) { Write-Error 'd8.jar not found (Android SDK build-tools 35.0.0 required)'; exit 1 }
}
$javac = Get-Command javac -ErrorAction SilentlyContinue
if (-not $javac) { Write-Error 'javac not found in PATH'; exit 1 }
$java = Get-Command java -ErrorAction SilentlyContinue
if (-not $java) { Write-Error 'java not found in PATH'; exit 1 }

# --- collect sources
$javaFiles = New-Object System.Collections.Generic.List[string]
$seen = New-Object System.Collections.Generic.HashSet[string]

function Add-JavaFile([string]$Path) {
    $full = [System.IO.Path]::GetFullPath($Path)
    if ($seen.Add($full)) { $javaFiles.Add($full) }
}

$srcDir = Join-Path $here 'src'
if (-not (Test-Path -LiteralPath $srcDir)) { Write-Error "Helper source dir not found: $srcDir"; exit 1 }
Get-ChildItem -LiteralPath $srcDir -Recurse -File -Filter '*.java' | ForEach-Object { Add-JavaFile $_.FullName }

if ($Sources.Count -gt 0) {
    foreach ($s in $Sources) {
        if ([string]::IsNullOrWhiteSpace($s)) { continue }
        $p = $s
        if (-not [System.IO.Path]::IsPathRooted($p)) {
            # Сначала относительно текущего каталога, затем относительно helper.
            $relCwd = Join-Path (Get-Location).Path $p
            if (Test-Path -LiteralPath $relCwd) { $p = $relCwd }
            else { $p = Join-Path $here $p }
        }
        if (-not (Test-Path -LiteralPath $p)) { Write-Error "Extra source not found: $s"; exit 1 }
        $item = Get-Item -LiteralPath $p
        if ($item.PSIsContainer) {
            Get-ChildItem -LiteralPath $item.FullName -Recurse -File -Filter '*.java' | ForEach-Object { Add-JavaFile $_.FullName }
        } else {
            Add-JavaFile $item.FullName
        }
    }
}
if ($javaFiles.Count -eq 0) { Write-Error 'No Java sources found'; exit 1 }

$outFull = $OutDir
$classesDir = Join-Path $outFull 'helper-classes'
$dexDir = Join-Path $outFull 'dex'
if (Test-Path -LiteralPath $classesDir) { Remove-Item -LiteralPath $classesDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null

Write-Output "android.jar: $androidJar"
Write-Output "sources: $($javaFiles.Count) file(s)"
Write-Output "classes -> $classesDir"

$javacArgs = New-Object System.Collections.Generic.List[string]
foreach ($a in @('-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:-options', '-classpath', $androidJar, '-d', $classesDir)) { $javacArgs.Add($a) }
foreach ($f in $javaFiles) { $javacArgs.Add($f) }
& javac @javacArgs
if ($LASTEXITCODE -ne 0) { Write-Error "javac failed with exit code $LASTEXITCODE"; exit 1 }

$classFiles = @(Get-ChildItem -LiteralPath $classesDir -Recurse -File -Filter '*.class' | ForEach-Object { $_.FullName })
Write-Output "compiled class files: $($classFiles.Count)"
if ($classFiles.Count -eq 0) { Write-Error 'javac produced no .class files'; exit 1 }

if ($NoDex) {
    Write-Output "NoDex set: dex build skipped."
    exit 0
}

if (Test-Path -LiteralPath $dexDir) { Remove-Item -LiteralPath $dexDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $dexDir | Out-Null
$finalDex = Join-Path $outFull $DexName
if (Test-Path -LiteralPath $finalDex) { Remove-Item -LiteralPath $finalDex -Force }

# --- optional relocated smali (twm/b14 from saturated classes2/classes3) -> moved.dex
$movedDex = $null
if ($MovedSmali.Count -gt 0) {
    $stageDir = Join-Path $outFull 'moved-smali'
    if (Test-Path -LiteralPath $stageDir) { Remove-Item -LiteralPath $stageDir -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $stageDir | Out-Null
    $smaliCount = 0
    foreach ($m in $MovedSmali) {
        if ([string]::IsNullOrWhiteSpace($m)) { continue }
        $p = $m
        if (-not [System.IO.Path]::IsPathRooted($p)) {
            $relCwd = Join-Path (Get-Location).Path $p
            if (Test-Path -LiteralPath $relCwd) { $p = $relCwd } else { $p = Join-Path $here $p }
        }
        if (-not (Test-Path -LiteralPath $p)) { Write-Error "MovedSmali path not found: $m"; exit 1 }
        $item = Get-Item -LiteralPath $p
        if ($item.PSIsContainer) {
            Get-ChildItem -LiteralPath $item.FullName -Recurse -File -Filter '*.smali' | ForEach-Object {
                $rel = $_.FullName.Substring($item.FullName.Length).TrimStart('\', '/')
                $dst = Join-Path $stageDir $rel
                $dstParent = Split-Path $dst -Parent
                if (-not (Test-Path -LiteralPath $dstParent)) { New-Item -ItemType Directory -Force -Path $dstParent | Out-Null }
                Copy-Item -LiteralPath $_.FullName -Destination $dst -Force
                $smaliCount++
            }
        } elseif ($item.Extension -ieq '.smali') {
            Copy-Item -LiteralPath $item.FullName -Destination (Join-Path $stageDir $item.Name) -Force
            $smaliCount++
        } else {
            Write-Error "MovedSmali file is not .smali: $($item.FullName)"
            exit 1
        }
    }
    if ($smaliCount -eq 0) { Write-Error 'MovedSmali specified but no .smali files found'; exit 1 }
    $repoRoot = [System.IO.Path]::GetFullPath((Join-Path $here '..\..\..'))
    $smaliDir = Join-Path $repoRoot 'tools\smali'
    if (-not (Test-Path -LiteralPath (Join-Path $smaliDir 'smali.jar'))) {
        Write-Error "tools\smali\smali.jar not found under repo root: $smaliDir"
        exit 1
    }
    $smaliJars = (Get-ChildItem -LiteralPath $smaliDir -File -Filter '*.jar' | ForEach-Object { $_.FullName }) -join ';'
    $movedDex = Join-Path $outFull 'moved.dex'
    if (Test-Path -LiteralPath $movedDex) { Remove-Item -LiteralPath $movedDex -Force }
    Write-Output "moved smali: $smaliCount file(s) -> $movedDex"
    & java -Xmx2g -cp $smaliJars com.android.tools.smali.smali.Main assemble -a 28 -j 4 -o $movedDex $stageDir
    if ($LASTEXITCODE -ne 0) { Write-Error "smali assemble of MovedSmali failed with exit code $LASTEXITCODE"; exit 1 }
    if (-not (Test-Path -LiteralPath $movedDex)) { Write-Error "smali did not produce $movedDex"; exit 1 }
}

Write-Output "d8.jar: $d8Jar"
$d8Args = New-Object System.Collections.Generic.List[string]
foreach ($a in @('-cp', $d8Jar, 'com.android.tools.r8.D8', '--min-api', '32', '--lib', $androidJar, '--output', $dexDir)) { $d8Args.Add($a) }
if ($movedDex) { $d8Args.Add($movedDex) }
foreach ($cf in $classFiles) { $d8Args.Add($cf) }
& java @d8Args
if ($LASTEXITCODE -ne 0) { Write-Error "d8 failed with exit code $LASTEXITCODE"; exit 1 }

$extraDex = Join-Path $dexDir 'classes2.dex'
if (Test-Path -LiteralPath $extraDex) {
    Write-Error "d8 produced multiple dex files (classes.dex + classes2.dex): combined classes8.dex exceeds one dex. Reduce inputs or split dexes."
    exit 1
}
$produced = Join-Path $dexDir 'classes.dex'
if (-not (Test-Path -LiteralPath $produced)) { Write-Error "d8 did not produce $produced"; exit 1 }
$namedDex = Join-Path $dexDir $DexName
Move-Item -LiteralPath $produced -Destination $namedDex -Force
Copy-Item -LiteralPath $namedDex -Destination $finalDex -Force
$len = (Get-Item -LiteralPath $finalDex).Length
Write-Output "dex -> $finalDex ($len bytes)"
exit 0
