param([switch]$Check)
$ErrorActionPreference='Stop'
$code=(Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'music_level.py')).Split([string[]]@('def snap()'),[StringSplitOptions]::None)[0]
$code+=@'
import websocket
def rows(kind):
    return json.loads(run('pactl','-f','json','list',kind))
def state():
    ws=websocket.create_connection('ws://127.0.0.1:8765',timeout=4,suppress_origin=True,http_no_proxy=['127.0.0.1'])
    try:
        d=json.loads(ws.recv())
        b=d['bluetooth']
        t=d['telephony']
        require(-500<time.time()*1000-d['timestamp_ms']<2000 and b.get('available'),'Inventory unavailable')
        require(t.get('has_active_call') is False and t.get('dial_pending') is False and not (t.get('active_call') or {}).get('path') and not (b.get('pairing') or {}).get('active') and not d['ble'].get('route_ready') and not (d['ble'].get('navigation') or {}).get('active') and not d['destination'].get('busy'),'Finish calls, pairing and navigation first')
        return b,ws
    except BaseException:
        ws.close()
        raise
def main():
    aux=[x for x in rows('sinks') if 'mailbox' in x['name'] and x['name'].startswith('alsa_output.')]
    require(len(aux)==1,'Cannot identify a unique Pi AUX output')
    a=aux[0]
    b,w=state()
    try:
        print('Mode',b.get('output_mode'),'AUX',pct(a),'percent, muted',a['mute'])
        if b.get('output_mode')=='bluetooth':
            w.send(json.dumps(dict(action='SET_AUDIO_OUTPUT',mode='aux')))
            print('Requested AUX through cluster')
            time.sleep(3)
    finally:w.close()
    b,w=state()
    w.close()
    require(b.get('output_mode')=='aux','Cluster did not confirm AUX')
    if run('pactl','get-default-sink')!=a['name']:run('pactl','set-default-sink',a['name'])
    print('Play a song now. Checking for 15 seconds.')
    for i in range(15):
        time.sleep(1)
        b,w=state()
        w.close()
        require(b.get('output_mode')=='aux','Output changed')
        addr=b.get('music')
        m=b.get('media') or {}
        streams=rows('sink-inputs')
        if not addr or m.get('address')!=addr or m.get('playback')!='playing':continue
        phone=next((p for p in b['devices'] if p.get('address')==addr and p.get('connected')),None)
        if not phone:continue
        name=phone.get('name') or ''
        if sum((p.get('name') or '').casefold()==name.casefold() for p in b['devices'])!=1:name=''
        hits=[s for s in streams if match(dict(s,mute=False),addr,name)]
        if len(hits)!=1:continue
        s=hits[0]
        idx=str(s['index'])
        if str(s['sink'])!=str(a['index']):run('pactl','move-sink-input',idx,a['name'])
        if a['mute'] or pct(a)==0:
            run('pactl','set-sink-volume',a['name'],'20%')
            run('pactl','set-sink-mute',a['name'],'0')
        if s['mute'] or pct(s)==0:
            run('pactl','set-sink-input-volume',idx,'30%')
            run('pactl','set-sink-input-mute',idx,'0')
        time.sleep(1)
        out=next(x for x in rows('sinks') if x['name']==a['name'])
        live=[x for x in rows('sink-inputs') if str(x['sink'])==str(out['index']) and match(x,addr,name)]
        require(len(live)==1 and out['state']=='RUNNING' and not out['mute'] and pct(out)>0 and pct(live[0])>0,'AUX playback not confirmed')
        print('AUX_STREAM_RUNNING speaker',pct(out),'music',pct(live[0]))
        return
    print('Phone playback',m.get('playback'),'streams',len(streams),'No unique active phone music identified. Check phone Media output.')
main()
'@
if($Check){$code;return}
Write-Host 'Park, finish calls and guidance, leave Starlo idle. Set physical AUX speaker low. May resume audible music.'
$data=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($code -replace '\r','')))
ssh.exe -n -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $data | base64 -d | python3 -I -B -u -"
exit $LASTEXITCODE
