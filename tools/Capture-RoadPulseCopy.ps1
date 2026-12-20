# Run in Windows PowerShell with the test build open. Ctrl+C ends capture.
param([string]$Serial)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (!(Test-Path $adb)) { $adb = (Get-Command adb.exe).Source }
$target = @()
if ($Serial) { $target = @('-s', $Serial) }
$userId = (& $adb @target shell am get-current-user | Out-String).Trim()
if ($userId -notmatch '^\d+$') { throw 'Connect one authorized phone or specify -Serial.' }
$package = & $adb @target shell pm list packages --user $userId -U com.roadpulse.app
$match = [regex]::Match(($package -join ' '), 'package:com\.roadpulse\.app uid:(\d+)\b')
if (!$match.Success) { throw 'RoadPulse is unavailable for the current Android user.' }
$uid = $match.Groups[1].Value
$path = Join-Path $env:USERPROFILE ('Downloads\RoadPulseCopy-' + (Get-Date -Format yyyyMMdd-HHmmss-fff) + '.log')
Write-Host "Monitoring RoadPulse conversion events. Reproduce once and press Ctrl+C. Log file is $path"
& $adb @target logcat "--uid=$uid" -T 1 -v threadtime 'RoadPulseCopy:I' '*:S' |
    Tee-Object -FilePath $path
