#requires -Version 5.1
param([switch]$Remove,[switch]$Status,[switch]$Check)
$ErrorActionPreference='Stop'
$mode=if($Remove){'remove'}elseif($Status){'status'}else{'install'}
$script=@'
set -euo pipefail
umask 077
name=visteon-music-restore.service
dir="$HOME/.local/lib/visteon/music-restore-v1"
unit="$HOME/.config/systemd/user/$name"
sc(){ systemctl --user "$@"; }
report(){
    sc is-enabled "$name" || true
    sc is-active "$name" || true
    journalctl --user -u "$name" -b -n 6 -o cat --no-pager
}
if [[ $1 == status ]];then report;exit;fi
if [[ -e "$unit" || -L "$unit" ]];then
    [[ ! -L "$unit" && -f "$dir/unit" ]] && cmp -s "$unit" "$dir/unit" || { echo 'Existing service differs. Stopped.';exit 1; }
    if [[ $1 == remove ]];then
        sc disable --now "$name"
        rm -- "$unit"
        sc daemon-reload
        echo MUSIC_RESTORE_REMOVED
        exit
    fi
    sc enable --now "$name"
    report
    exit
fi
if [[ $1 == remove ]];then echo 'Already removed.';exit;fi
command -v pactl busctl python3 >/dev/null
python3 -I -B -c 'import websocket'
sc is-active --quiet visteon-backend.service
mkdir -p "$dir" "$(dirname "$unit")"
cd "$dir"
echo '@BASE@' | base64 -d >music_level.py
echo '@RESTORE@' | base64 -d >music_restore.py
python3 -B -c 'import music_restore as m; print("Preflight", "music found" if m.snapshot() else "waiting for eligible music")'
cat >unit <<'UNIT'
[Unit]
Description=Visteon Bluetooth music stream level
After=pipewire-pulse.service wireplumber.service visteon-backend.service
[Service]
ExecStart=/usr/bin/python3 -B -u %h/.local/lib/visteon/music-restore-v1/music_restore.py
Restart=on-failure
RestartSec=15
NoNewPrivileges=true
Nice=10
[Install]
WantedBy=default.target
UNIT
[[ -z $(sc show "$name" -p FragmentPath --value) ]] || { echo 'Service name occupied';exit 1; }
cp -n unit "$unit"
cleanup(){
    sc disable --now "$name" || true
    if cmp -s "$unit" unit;then rm -- "$unit";fi
    sc daemon-reload
}
trap cleanup EXIT
sc daemon-reload
sc enable --now "$name"
sleep 3
sc is-enabled --quiet "$name"
sc is-active --quiet "$name"
trap - EXIT
echo MUSIC_RESTORE_INSTALLED
report
'@
foreach($entry in @{'@BASE@'='music_level.py';'@RESTORE@'='music_restore.py'}.GetEnumerator()){
    $script=$script.Replace($entry.Key,[Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $PSScriptRoot $entry.Value))))
}
$script=$script.Replace("`r","")
if($Check){$script;return}
if($mode -eq 'install'){Write-Host 'Park, finish calls and guidance, set speaker to 20-30%, then play one song. Music may increase gradually.'}
$data=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($script))
ssh.exe -n -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $data | base64 -d | bash -s -- $mode"
if($LASTEXITCODE){throw 'Music service operation not confirmed.'}
