param([switch]$Check)
$ErrorActionPreference='Stop'
$probe=@"
import json,time,subprocess as sp,re
def run(*args):
    return sp.check_output(args,stderr=sp.DEVNULL,text=True,timeout=5).strip()
def levels(d):
    return ' '.join([str(c.get('value_percent','?')) for c in (d.get('volume') or {}).values() if isinstance(c,dict)])+' mute='+str(d.get('mute','?'))
def check():
    b={}
    try:
        import websocket
        w=websocket.create_connection('ws://127.0.0.1:8765',timeout=4,suppress_origin=True,http_no_proxy=['127.0.0.1'])
        try:d=json.loads(w.recv())
        finally:w.close()
        if -500<time.time()*1000-d.get('timestamp_ms',0)<2000:b=d.get('bluetooth') or {}
        print('Inventory',b.get('available'),'output',b.get('output_mode'),'media available',(b.get('media') or {}).get('available'))
        for role in ('speaker','music'):
            row=next((r for r in b.get('devices',[]) if b.get(role) and r.get('address')==b[role]),None)
            print(role,'unassigned' if not b.get(role) else 'missing' if not row else 'connected' if row.get('connected') else 'offline')
        for key in ('speaker_connection','music_connection','routing_status'):
            msg=str(b.get(key,'unknown'))
            for r in b.get('devices',[]):
                if r.get('name'):msg=msg.replace(r['name'],'device')
            print(key,re.sub(r'(?:[0-9a-fA-F]{2}[:_]){5}[0-9a-fA-F]{2}','device',msg)[:130])
    except Exception as e:print('Cluster snapshot unavailable',type(e).__name__)
    default=run('pactl','get-default-sink')
    def rows(k):return json.loads(run('pactl','-f','json','list',k))
    sinks={}
    for s in rows('sinks'):
        n=s['name']
        label='wired/other'
        if n.startswith('bluez_output'):
            label='selected BT' if b.get('speaker') and b['speaker'].replace(':','_').upper() in n.upper() else 'other BT'
        sinks[str(s['index'])]=label
        print('DEFAULT' if n==default else 'output',label,s['state'],levels(s))
    streams=rows('sink-inputs')
    print('Playback streams',len(streams))
    for s in streams:
        p=s.get('properties') or {}
        bt=' (codec ' in str(p.get('media.name')) or str(p.get('node.name')).startswith('bluez_input')
        print('BT input' if bt else 'Other stream','paused' if s.get('corked') else 'open','to',sinks.get(str(s['sink']),'unknown'),levels(s))
    print('SOUND_CHECK_COMPLETE')
try:check()
except Exception as e:print('Sound check incomplete',type(e).__name__)
"@
if($Check){$probe;return}
Write-Host 'Read only. Keep one song playing at low volume while parked.'
$data=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($probe -replace '\r','')))
ssh.exe -n -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $data | base64 -d | python3 -I -B -u -"
if($LASTEXITCODE){exit 1}
