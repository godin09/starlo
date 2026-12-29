#requires -Version 5.1
param([switch]$Restore,[switch]$Check)
$ErrorActionPreference='Stop'
$action='train'
if($Restore){$action='restore'}
$preflight=Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'idle_guard.py')
$code=Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'calibrate.py')
$bank=[Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'background.npz')))
$code=$preflight+[Environment]::NewLine+$code.Replace('BANK_DATA',$bank)
if($Check){Write-Output $code;return}
Write-Host 'Park, end calls and guidance, pause music, turn Starlo wake OFF and stop chat. Keep power connected.'
if(!$Restore){Write-Host 'Calibration v3. Stay quiet until SAY. BRIO audio in Pi memory only. Saves personalized weights on the Pi only after passing. No reboot.'}
$code | ssh.exe -T -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "timeout 480 /usr/bin/python3 -IBu - $action"
if($LASTEXITCODE){throw 'Calibration incomplete. Keep wake off and check the preceding message.'}

