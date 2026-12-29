#requires -Version 5.1
param([switch]$Rollback,[switch]$Check,[switch]$Status,[switch]$HideLogin,[switch]$RestoreLogin)
if(@(@($Rollback,$Status,$HideLogin,$RestoreLogin) | Where-Object { $_.IsPresent }).Count -gt 1){throw 'Choose one mode.'}
$ErrorActionPreference='Stop'
$source=[IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'quiet_boot.py'))
$data=[Convert]::ToBase64String($source)
$mode=if($HideLogin){'hide'}elseif($RestoreLogin){'restore-login'}elseif($Status){'status'}elseif($Rollback){'rollback'}else{'apply'}
$cmd=@'
set -eu
if [ @MODE@ = apply ] || [ @MODE@ = hide ]; then
    unit=visteon-cluster-ui.service
    pid=$(systemctl --user show "$unit" -p MainPID --value)
    root=$(dirname "$(dirname "$(readlink -f "/proc/$pid/exe")")")
    cd "$root"
    if [ -e ui-pending ] || ! grep -q 'id: v22Startup' ui/qml/main.qml || ! grep -q "^$pid " first-frame; then
        echo "Install and verify V22 intro first. No boot changes."
        exit 1
    fi
    if [ @MODE@ = hide ]; then
        test "$(loginctl show-user "$(id -u)" -p Linger --value)" = yes
        systemctl --user is-enabled --quiet "$unit"
        systemctl --user is-active --quiet "$unit"
        systemctl is-enabled --quiet ssh.service
        grep -Fzxq 'QT_QPA_PLATFORM=eglfs' "/proc/$pid/environ"
    else
        sha256sum --quiet -c ready.sha256
    fi
    systemctl is-active --quiet ssh.service
fi
sudo -v
printf '%s' '@DATA@' | base64 -d | sudo -n /usr/bin/python3 -IB - @MODE@
'@
$cmd=$cmd.Replace('@MODE@',$mode).Replace('@DATA@',$data).Replace("`r",'')
if($Check){$cmd;return}
Write-Host "Quiet boot $mode. Keep Pi power stable. Enter SSH and sudo passwords locally. No automatic reboot."
$encoded=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($cmd))
ssh.exe -t -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $encoded | base64 -d | bash -s"
if($LASTEXITCODE){throw 'Boot update unconfirmed. Keep Pi powered and check output.'}
