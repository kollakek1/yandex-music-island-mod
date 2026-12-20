param(
    [string]$ApktoolRoot = ''
)

# Проверка smali-патчей на КОПИИ exm.smali/qwm.smali (исходники не изменяются):
#   1) копирует smali_classes2\exm.smali и qwm.smali из apktool-дерева в build\test-smali
#   2) применяет apply-browse-patches.ps1 (должен пропатчить 5 методов)
#   3) применяет повторно (должен сообщить "already" и ничего не изменить)
#   4) собирает dex через tools\smali (проверка синтаксиса)
#   5) проверяет, что в собранном dex есть ссылки на все 5 методов IslandBrowse

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$repo = (Resolve-Path (Join-Path $here '..\..\..')).Path
if (-not $ApktoolRoot) { $ApktoolRoot = Join-Path $repo 'yandex-music-apk\decompiled\apktool' }
$src2 = Join-Path $ApktoolRoot 'smali_classes2'
if (-not (Test-Path -LiteralPath (Join-Path $src2 'exm.smali'))) { Write-Error "exm.smali not found under $src2"; exit 1 }
if (-not (Test-Path -LiteralPath (Join-Path $src2 'qwm.smali'))) { Write-Error "qwm.smali not found under $src2"; exit 1 }

$work = Join-Path $here 'build\test-smali'
if (Test-Path -LiteralPath $work) { Remove-Item -Recurse -Force -LiteralPath $work }
$dst2 = Join-Path $work 'smali_classes2'
New-Item -ItemType Directory -Force -Path $dst2 | Out-Null
Copy-Item -LiteralPath (Join-Path $src2 'exm.smali') -Destination (Join-Path $dst2 'exm.smali')
Copy-Item -LiteralPath (Join-Path $src2 'qwm.smali') -Destination (Join-Path $dst2 'qwm.smali')

Write-Host '[1/3] apply-browse-patches (1-й проход)'
$out1 = & (Join-Path $here 'apply-browse-patches.ps1') $work
$out1 | ForEach-Object { Write-Host "  $_" }
$h1 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $dst2 'exm.smali')).Hash + '|' + (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $dst2 'qwm.smali')).Hash

Write-Host '[2/3] apply-browse-patches (2-й проход, идемпотентность)'
$out2 = & (Join-Path $here 'apply-browse-patches.ps1') $work
$out2 | ForEach-Object { Write-Host "  $_" }
$h2 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $dst2 'exm.smali')).Hash + '|' + (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $dst2 'qwm.smali')).Hash
if ($h1 -ne $h2) { Write-Error 'Idempotency check FAILED: files changed on second run'; exit 1 }
$patchedCount = @($out1 | Where-Object { $_ -match ': patched$' }).Count
if ($patchedCount -ne 5) { Write-Error "Expected 5 patched methods, got $patchedCount"; exit 1 }
$alreadyCount = @($out2 | Where-Object { $_ -match ': already$' }).Count
if ($alreadyCount -ne 5) { Write-Error "Expected 5 already-patched methods on rerun, got $alreadyCount"; exit 1 }

Write-Host '[3/3] smali assemble (API 35)'
$dex = Join-Path $here 'build\test-smali-patched.dex'
if (Test-Path -LiteralPath $dex) { Remove-Item -Force -LiteralPath $dex }
Push-Location $repo
try {
    & java -cp 'tools/smali/*' com.android.tools.smali.smali.Main assemble -a 35 -j 4 -o $dex $work
    if ($LASTEXITCODE -ne 0) { Write-Error 'smali assemble failed'; exit 1 }
} finally { Pop-Location }
if (-not (Test-Path -LiteralPath $dex)) { Write-Error 'assembled dex missing'; exit 1 }

$bytes = [IO.File]::ReadAllBytes($dex)
$latin = [Text.Encoding]::GetEncoding(28591).GetString($bytes)
foreach ($needle in @('onGetChildren', 'onSubscribe', 'onGetLibraryRoot', 'onGetItem', 'onAddMediaItems')) {
    if (-not $latin.Contains($needle)) { Write-Error "Assembled dex does not reference IslandBrowse.$needle"; exit 1 }
}
Write-Host "OK: patched 5 methods, idempotent, smali assemble ok ($($bytes.Length) bytes) -> $dex"
exit 0
