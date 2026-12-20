param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$Root
)

# Idempotent bypass of Media3's session-command gates in Yandex Music 2026.12.2's
# legacy MediaBrowserService bridge. Without these, com.vivo.musicwidgetmix gets
# "No root for client" / "Failed to get lists" before IslandBrowse callbacks run.
#
# Patched methods (all in apktool root/smali_classes2):
#   zwm.e(Bundle)       - skip LIBRARY_GET_LIBRARY_ROOT (50000) gate on both paths
#   r4a.run()           - skip LIBRARY_GET_ITEM (50004) and SUBSCRIBE (50001) gates
#   rs2.run()           - skip LIBRARY_GET_CHILDREN (50003) gate
#
# Run after apply-browse-patches.ps1. Re-running is a no-op ("already").

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $Root)) {
    Write-Error "Root not found: $Root"
    exit 1
}
$rootPath = (Resolve-Path -LiteralPath $Root).Path
$smali2 = Join-Path $rootPath 'smali_classes2'

function Read-Text {
    param([string]$Path)
    $sr = New-Object System.IO.StreamReader($Path, [System.Text.Encoding]::UTF8, $true)
    try { return $sr.ReadToEnd() } finally { $sr.Dispose() }
}

function Patch-Gate {
    param(
        [string]$FilePath,
        [string]$MethodPattern,
        [string]$Marker,
        [string]$OldBlock,
        [string]$NewBlock
    )
    if (-not (Test-Path -LiteralPath $FilePath)) {
        Write-Error "Required smali file not found: $FilePath"
        exit 1
    }
    $text = Read-Text $FilePath
    if ($text.Contains($Marker)) { return 'already' }

    $nl = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
    $norm = $text.Replace("`r`n", "`n")
    $old = $OldBlock.Replace("`r`n", "`n")
    $new = $NewBlock.Replace("`r`n", "`n")

    # Ensure the method still exists in this APK build.
    if ($norm -notmatch $MethodPattern) {
        Write-Error "$([IO.Path]::GetFileName($FilePath)): method matching /$MethodPattern/ not found"
        exit 1
    }
    $count = ([regex]::Matches($norm, [regex]::Escape($old))).Count
    if ($count -ne 1) {
        Write-Error "$([IO.Path]::GetFileName($FilePath)): expected exactly 1 gate block for '$Marker', found $count"
        exit 1
    }
    $norm = $norm.Replace($old, $new)
    if ($nl -eq "`r`n") { $norm = $norm.Replace("`n", "`r`n") }
    [System.IO.File]::WriteAllText($FilePath, $norm, (New-Object System.Text.UTF8Encoding($false)))
    return 'patched'
}

$zwmPath = Join-Path $smali2 'zwm.smali'
$r4aPath = Join-Path $smali2 'r4a.smali'
$rs2Path = Join-Path $smali2 'rs2.smali'

$results = New-Object System.Collections.Generic.List[string]
$changed = 0

# --------------------------------------------------------------------------- zwm.e (first path, exm.I != null)
$oldZwm1 = @'
    .line 89
    invoke-virtual {v5, v12}, Lvvz;->a(I)Z

    .line 90
    .line 91
    .line 92
    move-result v7

    .line 93
    if-nez v7, :cond_1

    .line 94
    .line 95
    goto/16 :goto_4

    .line 96
    .line 97
    :cond_1
'@
$newZwm1 = @'
    .line 89
    # island: skip LIBRARY_GET_LIBRARY_ROOT session-command gate for vivo legacy browse
    .line 97
    :cond_1
'@
$res = Patch-Gate -FilePath $zwmPath -MethodPattern '(?m)^\.method public final e\(Landroid/os/Bundle;\)Lehl;$' `
    -Marker 'island: skip LIBRARY_GET_LIBRARY_ROOT session-command gate' -OldBlock $oldZwm1 -NewBlock $newZwm1
if ($res -eq 'patched') { $changed++ }
$results.Add("zwm.e root gate (path 1): $res")

# --------------------------------------------------------------------------- zwm.e (active path, exm.I == null)
$oldZwm2 = @'
    :cond_7
    invoke-virtual {v7, v3, v12}, Lr45;->H(Lu0n;I)Z

    .line 228
    .line 229
    .line 230
    move-result v0

    .line 231
    if-nez v0, :cond_8

    .line 232
    .line 233
    :goto_4
    return-object v13

    .line 234
    :cond_8
'@
$newZwm2 = @'
    :cond_7
    # island: skip LIBRARY_GET_LIBRARY_ROOT gate on the active legacy onGetRoot path
    goto :cond_8

    :goto_4
    return-object v13

    .line 234
    :cond_8
'@
$res = Patch-Gate -FilePath $zwmPath -MethodPattern '(?m)^\.method public final e\(Landroid/os/Bundle;\)Lehl;$' `
    -Marker 'island: skip LIBRARY_GET_LIBRARY_ROOT gate on the active legacy onGetRoot path' -OldBlock $oldZwm2 -NewBlock $newZwm2
if ($res -eq 'patched') { $changed++ }
$results.Add("zwm.e root gate (active path): $res")

# --------------------------------------------------------------------------- r4a.run (onLoadItem -> qwm.e)
$oldR4aItem = @'
    :cond_2b
    const v8, 0xc354

    .line 1393
    .line 1394
    .line 1395
    invoke-virtual {v7, v5, v8}, Lr45;->H(Lu0n;I)Z

    .line 1396
    .line 1397
    .line 1398
    move-result v7

    .line 1399
    if-nez v7, :cond_2c

    .line 1400
    .line 1401
    invoke-virtual {v6, v3}, Lkqm;->f(Ljava/lang/Object;)V

    .line 1402
    .line 1403
    .line 1404
    goto :goto_1e

    .line 1405
    :cond_2c
'@
$newR4aItem = @'
    :cond_2b
    # island: skip LIBRARY_GET_ITEM session-command gate for vivo
    .line 1405
    :cond_2c
'@
$res = Patch-Gate -FilePath $r4aPath -MethodPattern '(?m)^\.method public final run\(\)V$' `
    -Marker 'island: skip LIBRARY_GET_ITEM session-command gate for vivo' -OldBlock $oldR4aItem -NewBlock $newR4aItem
if ($res -eq 'patched') { $changed++ }
$results.Add("r4a.run GET_ITEM gate: $res")

# --------------------------------------------------------------------------- r4a.run (onSubscribe gate)
$oldR4aSub = @'
    :cond_2d
    const v5, 0xc351

    .line 1480
    .line 1481
    .line 1482
    invoke-virtual {v1, v2, v5}, Lr45;->H(Lu0n;I)Z

    .line 1483
    .line 1484
    .line 1485
    move-result v1

    .line 1486
    if-nez v1, :cond_2e

    .line 1487
    .line 1488
    goto :goto_1f

    .line 1489
    :cond_2e
'@
$newR4aSub = @'
    :cond_2d
    # island: skip LIBRARY_SUBSCRIBE session-command gate for vivo
    .line 1489
    :cond_2e
'@
$res = Patch-Gate -FilePath $r4aPath -MethodPattern '(?m)^\.method public final run\(\)V$' `
    -Marker 'island: skip LIBRARY_SUBSCRIBE session-command gate for vivo' -OldBlock $oldR4aSub -NewBlock $newR4aSub
if ($res -eq 'patched') { $changed++ }
$results.Add("r4a.run SUBSCRIBE gate: $res")

# --------------------------------------------------------------------------- rs2.run (onLoadChildren -> exm.H)
$oldRs2 = @'
    :cond_3
    const v10, 0xc353

    .line 169
    .line 170
    .line 171
    invoke-virtual {v9, v5, v10}, Lr45;->H(Lu0n;I)Z

    .line 172
    .line 173
    .line 174
    move-result v9

    .line 175
    if-nez v9, :cond_4

    .line 176
    .line 177
    invoke-virtual {v6, v2}, Lkqm;->f(Ljava/lang/Object;)V

    .line 178
    .line 179
    .line 180
    goto :goto_1

    .line 181
    :cond_4
'@
$newRs2 = @'
    :cond_3
    # island: skip LIBRARY_GET_CHILDREN session-command gate for vivo
    .line 181
    :cond_4
'@
$res = Patch-Gate -FilePath $rs2Path -MethodPattern '(?m)^\.method public final run\(\)V$' `
    -Marker 'island: skip LIBRARY_GET_CHILDREN session-command gate for vivo' -OldBlock $oldRs2 -NewBlock $newRs2
if ($res -eq 'patched') { $changed++ }
$results.Add("rs2.run GET_CHILDREN gate: $res")

foreach ($r in $results) { Write-Output $r }
Write-Output "Done. Changed gates: $changed (root: $rootPath)"
exit 0
