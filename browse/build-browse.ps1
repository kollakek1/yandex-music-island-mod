param(
    [switch]$Test,
    [string]$AndroidJar = '',
    [string]$AndroidSdk = ''
)

# Сборка Java-хелпера IslandBrowse и dex-а для прямого мода Яндекс Музыки 2026.12.2.
#   1) javac (Java 8, bootclasspath android.jar API 35)
#   2) (опционально, -Test) JVM-тесты чистой логики (test-stub IslandPatch + org.json из test-libs)
#   3) d8 --min-api 24 -> out\island-browse.dex (в dex попадает ТОЛЬКО com.kolla.ymisland.IslandBrowse*)
#   4) проверка: в dex нет IslandPatch (stub не включается)
#
# Требования: JDK (javac/java), Android SDK build-tools 35.0.0 + platforms/android-35.

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path

if (-not $AndroidSdk) {
    if ($env:ANDROID_HOME) { $AndroidSdk = $env:ANDROID_HOME }
    elseif ($env:ANDROID_SDK_ROOT) { $AndroidSdk = $env:ANDROID_SDK_ROOT }
    else { $AndroidSdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
}
if (-not $AndroidJar) { $AndroidJar = Join-Path $AndroidSdk 'platforms\android-35\android.jar' }
$d8 = Join-Path $AndroidSdk 'build-tools\35.0.0\d8.bat'

if (-not (Test-Path -LiteralPath $AndroidJar)) { Write-Error "android.jar not found: $AndroidJar (pass -AndroidJar / -AndroidSdk)"; exit 1 }
if (-not (Test-Path -LiteralPath $d8)) { Write-Error "d8.bat not found: $d8"; exit 1 }

$src = Join-Path $here 'src\com\kolla\ymisland\IslandBrowse.java'
$classesDir = Join-Path $here 'build\classes'
$testClassesDir = Join-Path $here 'build\test-classes'
$dexOutDir = Join-Path $here 'build\dex'
$outDir = Join-Path $here 'out'

New-Item -ItemType Directory -Force -Path $classesDir, $dexOutDir, $outDir | Out-Null
Get-ChildItem -Recurse -File $classesDir -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue

Write-Host '[1/4] javac IslandBrowse.java (Java 8, android.jar API 35)'
& javac -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath $AndroidJar -cp $AndroidJar -d $classesDir $src
if ($LASTEXITCODE -ne 0) { Write-Error 'javac failed'; exit 1 }

if ($Test) {
    Write-Host '[test] JVM unit tests'
    $jsonJar = Join-Path $here 'test-libs\json-20240303.jar'
    if (-not (Test-Path -LiteralPath $jsonJar)) { Write-Error "org.json jar not found: $jsonJar"; exit 1 }
    New-Item -ItemType Directory -Force -Path $testClassesDir | Out-Null
    Get-ChildItem -Recurse -File $testClassesDir -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
    & javac -Xlint:-options -encoding UTF-8 -source 8 -target 8 -cp "$AndroidJar;$jsonJar;$classesDir" -d $testClassesDir `
        (Join-Path $here 'test-stub\com\kolla\ymisland\IslandPatch.java') `
        (Join-Path $here 'test\com\kolla\ymisland\BrowseUnitTest.java')
    if ($LASTEXITCODE -ne 0) { Write-Error 'test javac failed'; exit 1 }
    & java -cp "$testClassesDir;$classesDir;$jsonJar;$AndroidJar" com.kolla.ymisland.BrowseUnitTest
    if ($LASTEXITCODE -ne 0) { Write-Error 'unit tests failed'; exit 1 }
}

Write-Host '[2/4] d8 -> build\dex\classes.dex'
Get-ChildItem -File $dexOutDir -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
$classFiles = @(Get-ChildItem -Recurse -File $classesDir -Filter *.class | ForEach-Object { $_.FullName })
if ($classFiles.Count -eq 0) { Write-Error 'no compiled classes'; exit 1 }
$d8Args = @('--min-api', '24', '--lib', $AndroidJar, '--output', $dexOutDir) + $classFiles
& $d8 @d8Args
if ($LASTEXITCODE -ne 0) { Write-Error 'd8 failed'; exit 1 }

Write-Host '[3/4] copy -> out\island-browse.dex'
$outDex = Join-Path $outDir 'island-browse.dex'
Copy-Item -LiteralPath (Join-Path $dexOutDir 'classes.dex') -Destination $outDex -Force

Write-Host '[4/4] sanity: dex classes'
$dexBytes = [IO.File]::ReadAllBytes($outDex)
$latin = [Text.Encoding]::GetEncoding(28591).GetString($dexBytes)
if ($latin.Contains('com/kolla/ymisland/IslandPatch')) {
    Write-Error 'IslandPatch reference found in dex descriptor table — stub must not be included!'
    exit 1
}
if (-not $latin.Contains('Lcom/kolla/ymisland/IslandBrowse;')) { Write-Error 'IslandBrowse class missing in dex'; exit 1 }
if (-not $latin.Contains('onGetChildren')) { Write-Error 'entry points missing in dex'; exit 1 }
$len = (Get-Item $outDex).Length
Write-Host "OK: $outDex ($len bytes). Dex содержит только com.kolla.ymisland.IslandBrowse* (IslandPatch — рефлексией, stub не включён)."
exit 0
