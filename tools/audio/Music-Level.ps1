param([ValidateRange(55,100)][int]$Percent=75,[switch]$Check,[switch]$Aux)
$ErrorActionPreference='Stop'
$data=[Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'music_level.py')))
if($Check){$data;return}
$mode=if($Aux){'aux'}else{'bluetooth'}
Write-Host "Park, finish calls and guidance, keep Starlo idle, play one song. Output $mode. Keep speaker low."
ssh.exe -n -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $data | base64 -d | python3 -I -B -u - $Percent $mode"
if($LASTEXITCODE){exit 1}
