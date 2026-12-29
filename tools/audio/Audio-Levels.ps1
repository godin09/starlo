param([switch]$Check)
$ErrorActionPreference='Stop'
$probe=@"
import subprocess as sp,json
def run(*a):
    return sp.check_output(['pactl',*a],timeout=5,text=True,stderr=sp.DEVNULL).strip()
def report(label,d):
    levels=[x.get('value_percent','?') for x in (d.get('volume') or {}).values() if isinstance(x,dict)]
    print(label,','.join(levels) or 'unknown','mute',d.get('mute','?'),'state',d.get('state','paused' if d.get('corked') else 'open'))
def main():
    default=run('get-default-sink')
    sinks=json.loads(run('-f','json','list','sinks'))
    for s in sinks:
        if s['name']==default or s['name'].startswith('bluez_output'):
            report(('Default ' if s['name']==default else 'Other ')+('Bluetooth' if s['name'].startswith('bluez_output') else 'wired/other'),s)
    for s in json.loads(run('-f','json','list','sources')):
        if s['name'].startswith('bluez_input'):report('Bluetooth phone input',s)
    for d in json.loads(run('-f','json','list','sink-inputs')):
        if any(s['name']==default and str(s['index'])==str(d['sink']) for s in sinks):report('Playback stream',d)
try:main()
except Exception as e:print('Incomplete level report',type(e).__name__)
"@
if($Check){$probe;return}
$data=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($probe -replace '\r','')))
ssh.exe -n -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $data | base64 -d | python3 -I -B -u -"
