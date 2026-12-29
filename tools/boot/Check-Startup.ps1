#requires -Version 5.1
param([switch]$Check)
$ErrorActionPreference='Stop'
$code=Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'inspect.py')
if($Check){$code;return}
Write-Host 'Read-only Pi startup report. No service, file, login or reboot changes.'
$code | ssh.exe -T -o StrictHostKeyChecking=yes -o ConnectTimeout=8 visteon@192.168.50.2 "timeout 40 python3 -IBu -"
if($LASTEXITCODE){throw 'Startup report incomplete. Keep the output above.'}
