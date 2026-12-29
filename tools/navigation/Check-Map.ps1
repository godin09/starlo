param([switch]$Check)
$ErrorActionPreference='Stop'
$code=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'map_status.py') -Raw
if($Check){$code;return}
Write-Host 'Read only. Stay parked with a route active and Maps open on the cluster. No locations printed.'
$code | ssh.exe -T -o StrictHostKeyChecking=yes -o ConnectTimeout=8 visteon@192.168.50.2 "timeout 40 python3 -IBu -"
if($LASTEXITCODE){throw 'Map check incomplete'}
