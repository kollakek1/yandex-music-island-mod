# build-ref.ps1 - reproducible compat-only reference build of Yandex Music 2026.12.2 as com.kugou.android.
# ASCII only (Windows PowerShell 5.1+). Reads originals and pack keystore read-only; writes only under compat\.
#
# What it applies (on top of originals):
#   manifest (base): package + 11 provider authorities + foreign <permission> declarations removed + vivo action
#                    (via snapshotted DirectModTool), plus compat in-place pool edits: <pkg>.passport scheme,
#                    /magic-link/<pkg>/finish path, provider labels.
#   manifest (splits): package only (via DirectModTool).
#   resources.arsc (base): package name -> com.kugou.android, sync authority string -> ...com.kugou.android.
#   resources.arsc (split ru, xxxhdpi): package name -> com.kugou.android.
#   classes.dex (base): Passport releaseRuntimeChecks signature check bypass (dex-sigcheck-patch.mjs).
#   NOTE: this reference build does NOT include helper/browse dex patches from other workstreams.
param(
    [string]$RepoRoot = '',
    [string]$OutDir = '',
    [string]$BuildToolsDir = 'C:\Users\kolla\AppData\Local\Android\Sdk\build-tools\35.0.0',
    [string]$KeystorePath = '',
    [string]$StorePass = 'directmod',
    [string]$KeyAlias = 'direct-mod'
)
$ErrorActionPreference = 'Stop'
$CompatRoot = $PSScriptRoot
if (-not $RepoRoot) { $RepoRoot = (Resolve-Path (Join-Path $CompatRoot '..\..\..')).Path }
if (-not $OutDir) { $OutDir = Join-Path $CompatRoot 'out\ref' }
if (-not $KeystorePath) { $KeystorePath = Join-Path $CompatRoot '..\pack\keystore\direct.jks' }
$SrcDir = Join-Path $RepoRoot 'yandex-music-apk'
$Tools = Join-Path $CompatRoot 'tools'
$Work = Join-Path $CompatRoot 'build\ref-work'
$PackClasses = Join-Path $CompatRoot 'build\packtool-classes'
$OldPkg = 'ru.yandex.music'
$NewPkg = 'com.kugou.android'
$Service = 'com.yandex.music.shared.media.session.session.Media3LibraryService'
$Action = 'com.vivo.musicwidgetmix.support.service'

function Invoke-Checked([string]$Exe, [string[]]$ArgList) {
    & $Exe @ArgList
    if ($LASTEXITCODE -ne 0) { throw "FAILED ($LASTEXITCODE): $Exe $($ArgList -join ' ')" }
}

if (-not (Test-Path -LiteralPath (Join-Path $PackClasses 'DirectModTool.class'))) {
    Write-Host '[step] compiling snapshot of pack\DirectModTool.java'
    if (-not (Test-Path -LiteralPath (Join-Path $CompatRoot '..\pack\DirectModTool.java'))) { throw 'DirectModTool.java not found and no snapshot in build\packtool-classes' }
    New-Item -ItemType Directory -Force -Path $PackClasses | Out-Null
    Invoke-Checked 'javac' @('-encoding', 'UTF-8', '-d', $PackClasses, (Join-Path $CompatRoot '..\pack\DirectModTool.java'))
}

if (Test-Path -LiteralPath $Work) { Remove-Item -LiteralPath $Work -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Work, $OutDir | Out-Null

$zipalign = Join-Path $BuildToolsDir 'zipalign.exe'
$apksigner = Join-Path $BuildToolsDir 'apksigner.bat'
$aapt2 = Join-Path $BuildToolsDir 'aapt2.exe'

$baseSrc = Join-Path $SrcDir 'base.apk'
$splits = @('split_config.arm64_v8a.apk', 'split_config.ru.apk', 'split_config.xxxhdpi.apk')

Write-Host '[step 1] DirectModTool: package, authorities, permissions, vivo action, split package'
$baseTmp = Join-Path $Work 'base-01-directmod.apk'
Invoke-Checked 'java' @('-cp', $PackClasses, 'DirectModTool', 'build-base', $baseSrc, $baseTmp, $OldPkg, $NewPkg, $Service, $Action, '-')
foreach ($s in $splits) {
    Invoke-Checked 'java' @('-cp', $PackClasses, 'DirectModTool', 'build-split', (Join-Path $SrcDir $s), (Join-Path $Work ('01-' + $s)), $OldPkg, $NewPkg)
}

Write-Host '[step 2] compat manifest pool edits (scheme, magic-link path, labels)'
$baseMan = Join-Path $Work 'base-02-manifest.apk'
Invoke-Checked 'node' @((Join-Path $Tools 'axml-replace.mjs'), 'patch', $baseTmp, $baseMan,
    '--replace', 'ru.yandex.music.passport=>com.kugou.android.passport',
    '--replace', '/magic-link/ru.yandex.music/finish=>/magic-link/com.kugou.android/finish',
    '--replace', 'Accounts: ru.yandex.music=>Accounts: com.kugou.android',
    '--replace', 'LoginSDK: ru.yandex.music=>LoginSDK: com.kugou.android',
    '--replace', 'SSO: ru.yandex.music=>SSO: com.kugou.android')

Write-Host '[step 3] resources.arsc (base + splits) and classes.dex sigcheck bypass'
$baseArsc = Join-Path $Work 'base-03-arsc.apk'
Invoke-Checked 'node' @((Join-Path $Tools 'arsc-tool.mjs'), 'patch', $baseMan, $baseArsc, '--pkg', $NewPkg,
    '--replace', 'com.yandex.passport.sync.ru.yandex.music=>com.yandex.passport.sync.com.kugou.android')
$baseFull = Join-Path $Work 'base-04-full.apk'
Invoke-Checked 'node' @((Join-Path $Tools 'dex-sigcheck-patch.mjs'), $baseArsc, $baseFull)

$splitRu = Join-Path $Work '03-split_config.ru.apk'
Invoke-Checked 'node' @((Join-Path $Tools 'arsc-tool.mjs'), 'patch', (Join-Path $Work '01-split_config.ru.apk'), $splitRu, '--pkg', $NewPkg)
$splitXx = Join-Path $Work '03-split_config.xxxhdpi.apk'
Invoke-Checked 'node' @((Join-Path $Tools 'arsc-tool.mjs'), 'patch', (Join-Path $Work '01-split_config.xxxhdpi.apk'), $splitXx, '--pkg', $NewPkg)

Write-Host '[step 4] zipalign + apksigner (pack keystore, read-only)'
$pairs = @(
    @($baseFull, 'base.apk'),
    @((Join-Path $Work '01-split_config.arm64_v8a.apk'), 'split_config.arm64_v8a.apk'),
    @($splitRu, 'split_config.ru.apk'),
    @($splitXx, 'split_config.xxxhdpi.apk')
)
foreach ($p in $pairs) {
    $aligned = Join-Path $Work ('aligned-' + $p[1])
    Invoke-Checked $zipalign @('-P', '16', '-f', '4', $p[0], $aligned)
    $outApk = Join-Path $OutDir $p[1]
    Invoke-Checked $apksigner @('sign', '--ks', $KeystorePath, '--ks-type', 'PKCS12', '--ks-key-alias', $KeyAlias,
        '--ks-pass', ('pass:' + $StorePass), '--key-pass', ('pass:' + $StorePass),
        '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true', '--v3-signing-enabled', 'true', '--v4-signing-enabled', 'false',
        '--out', $outApk, $aligned)
}

Write-Host '[step 5] verification'
foreach ($p in $pairs) {
    $outApk = Join-Path $OutDir $p[1]
    & $apksigner 'verify' '--verbose' '--print-certs' '--min-sdk-version' '21' $outApk | Select-String -Pattern 'Verifies|Verified using v[123] scheme|SHA-256 digest' | ForEach-Object { $_.Line.Trim() }
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed: $outApk" }
    & $zipalign '-c' '-P' '16' '4' $outApk
    if ($LASTEXITCODE -ne 0) { throw "zipalign check failed: $outApk" }
}
& $aapt2 'dump' 'badging' (Join-Path $OutDir 'base.apk') | Select-Object -First 1
Invoke-Checked 'node' @((Join-Path $Tools 'arsc-tool.mjs'), 'verify', (Join-Path $OutDir 'base.apk'), '--pkg', $NewPkg, '--expect', 'com.yandex.passport.sync.ru.yandex.music=>com.yandex.passport.sync.com.kugou.android')
Write-Host '[ok] reference build complete:'
Get-ChildItem -LiteralPath $OutDir -File | ForEach-Object { '{0}  {1}  {2}' -f (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLower(), $_.Length, $_.Name }
