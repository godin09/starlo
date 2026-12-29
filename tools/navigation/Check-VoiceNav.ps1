#requires -Version 5.1
param([switch]$Check)
$ErrorActionPreference='Stop'
$code=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'status.py') -Raw
if($Check){$code;return}
Write-Host 'Park and connect Visteon Connect. Read only. No address, destination, transcript or location printed.'
$code | ssh.exe -T -o StrictHostKeyChecking=yes -o ConnectTimeout=8 visteon@192.168.50.2 "timeout 55 python3 -IBu -"
if($LASTEXITCODE){throw 'Check incomplete. Review the output above.'}
