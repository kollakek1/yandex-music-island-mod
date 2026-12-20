param(
    [switch]$Rebuild
)

# Компилирует и запускает JVM-самотест чистой логики (Json, Lrc, HMAC, Http, LyricsFallback/LRCLIB, Yandex search).
# Android-классы и org.json не используются: helper и тесты компилируются только против JDK + helper-classes.

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$outDir = Join-Path $here 'out'
$classesDir = Join-Path $outDir 'helper-classes'
$testClassesDir = Join-Path $outDir 'test-classes'
$testSrcDir = Join-Path $here 'test\com'

$javac = Get-Command javac -ErrorAction SilentlyContinue
$java = Get-Command java -ErrorAction SilentlyContinue
if (-not $javac) { Write-Error 'javac not found in PATH'; exit 1 }
if (-not $java) { Write-Error 'java not found in PATH'; exit 1 }

if ($Rebuild -or -not (Test-Path -LiteralPath $classesDir)) {
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $here 'build-helper.ps1') -NoDex
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

if (Test-Path -LiteralPath $testClassesDir) { Remove-Item -LiteralPath $testClassesDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $testClassesDir | Out-Null

$testFiles = @(Get-ChildItem -LiteralPath $testSrcDir -Recurse -File -Filter '*.java' | ForEach-Object { $_.FullName })
if ($testFiles.Count -eq 0) { Write-Error 'No test Java files found'; exit 1 }

$jArgs = New-Object System.Collections.Generic.List[string]
foreach ($a in @('-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:-options', '-classpath', $classesDir, '-d', $testClassesDir)) { $jArgs.Add($a) }
foreach ($f in $testFiles) { $jArgs.Add($f) }
& javac @jArgs
if ($LASTEXITCODE -ne 0) { Write-Error "test javac failed ($LASTEXITCODE)"; exit 1 }

& java -cp "$classesDir;$testClassesDir" com.kolla.ymisland.HelperSelfTest
exit $LASTEXITCODE
