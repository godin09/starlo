param([switch]$Check)
$ErrorActionPreference='Stop'
$probe=@'
import json,os,pathlib,subprocess,time,websocket
def run(*args):
    return subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True,timeout=6).stdout.strip()
pid=run('systemctl','--user','show','visteon-native-qwen.service','-p','MainPID','--value')
root=pathlib.Path('/proc',pid,'exe').resolve().parent
runtime=pathlib.Path(os.environ['XDG_RUNTIME_DIR'])
print('Secure worker',root.parent.name=='nova-secure','link file present',(root/'link.key').is_file(),'relay registered',(runtime/('nova-hybrid-'+pid+'.ready')).is_file())
children=run('pgrep','-P',pid,'-x','relay').splitlines() if pid.isdecimal() and int(pid)>1 else []
connections=run('ss','-ntpH')
print('Relay running',bool(children),'relay backend socket',any(':8765 ' in line and any('pid='+p+',' in line for p in children) for line in connections.splitlines()))
w=websocket.create_connection('ws://127.0.0.1:8765',timeout=4,suppress_origin=True,http_no_proxy=['127.0.0.1'])
states=set()
until=time.monotonic()+3
while True:
    d=json.loads(w.recv())
    b=d.get('bluetooth') or {}
    ble=d.get('ble') or {}
    addr=(b.get('selected') or '').upper()
    rows=b.get('devices') or []
    row=next((x for x in rows if addr and x.get('address','').upper()==addr),{})
    fresh=-500<=time.time()*1000-d.get('timestamp_ms',0)<2000
    summary=(fresh,b.get('available'),bool(addr),bool(row),row.get('connected'),row.get('selected'),row.get('eligible'),ble.get('connected'))
    if summary not in states:
        print('Fresh / inventory / assigned / found / connected / selected / eligible / app:',*summary)
        states.add(summary)
    if time.monotonic()>=until:break
w.close()
import re
if re.fullmatch('([0-9A-F]{2}:){5}[0-9A-F]{2}',addr):
    path='/org/bluez/hci0/dev_'+addr.replace(':','_')
    for prop in ('Connected','Paired','ServicesResolved'):
        value=run('busctl','--system','get-property','org.bluez',path,'org.bluez.Device1',prop)
        print('BlueZ selected phone',prop,value if value in ('b true','b false') else 'unavailable')
print('NOVA_LINK_REPORT_COMPLETE')
'@
if($Check){$probe;return}
$data=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($probe.Replace("`r","")))
ssh.exe -n -o StrictHostKeyChecking=yes -o ConnectTimeout=8 visteon@192.168.50.2 "echo $data | base64 -d | python3 -I -B -u -"
if($LASTEXITCODE){Write-Warning 'Report incomplete.'}
