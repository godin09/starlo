$ErrorActionPreference='Stop'
Write-Host 'Park, end calls and guidance, pause music, turn wake OFF and leave Starlo idle. Seven short BRIO samples in memory only. No assistant actions. Follow SAY prompts.'
$preflight=Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'idle_guard.py')
$bench=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'bench.py') -Raw
($preflight+[Environment]::NewLine+$bench) | ssh.exe -T -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "timeout 80 /usr/bin/python3 -IBu -"
if($LASTEXITCODE){throw 'Starlo test incomplete.'}
