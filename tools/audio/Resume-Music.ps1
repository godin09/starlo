param([switch]$Check,[switch]$ResetIdle)
$ErrorActionPreference='Stop'
$code=@'
import json,subprocess as sp,time,re,websocket,sys
def require(ok,msg):
    if not ok:raise SystemExit(msg)
def run(*args):
    return sp.check_output(args,text=True,timeout=6,stderr=sp.DEVNULL).strip()
def rows(kind):
    return json.loads(run('pactl','-f','json','list',kind))
def socket():
    return websocket.create_connection('ws://127.0.0.1:8765',timeout=5,suppress_origin=True,http_no_proxy=['127.0.0.1'])
def snapshot(expected=None,play=False):
    w=socket()
    try:
        d=json.loads(w.recv())
        b=d.get('bluetooth') or {}
        t=d.get('telephony') or {}
        ble=d.get('ble') or {}
        require(-500<=time.time()*1000-d['timestamp_ms']<2000 and b.get('available'),'No fresh Bluetooth data.')
        require(t.get('has_active_call') is False and t.get('dial_pending') is False and not (t.get('active_call') or {}).get('path') and not (b.get('pairing') or {}).get('active'),'Finish calls or pairing first.')
        require(not (ble.get('navigation') or {}).get('active'),'End guidance first.')
        pair=(b.get('music'),b.get('speaker'))
        require(b.get('output_mode')=='bluetooth' and pair[0]!=pair[1] and (not expected or expected==pair),'Check selected phone and Bluetooth speaker.')
        for a in pair:
            require(re.fullmatch('([A-F0-9]{2}:){5}[A-F0-9]{2}',a or '') and sum(x.get('address')==a and bool(x.get('connected')) for x in b['devices'])==1,'Connect the saved phone and speaker first.')
        sink=run('pactl','get-default-sink')
        require(sink.startswith('bluez_output.'+pair[1].replace(':','_')+'.'),'Saved speaker is not default.')
        out=next(s for s in rows('sinks') if s['name']==sink)
        levels=[int(c['value_percent'].strip('%')) for c in out['volume'].values()]
        require(not out['mute'] and 0<max(levels)<=40,'Set cluster speaker to 20-30 percent and unmute first.')
        m=b.get('media') or {}
        state=m.get('playback','unknown')
        if play and state in ('paused','stopped') and m.get('available') and m.get('address')==pair[0] and not m.get('busy'):
            w.send(json.dumps(dict(action='MEDIA_CONTROL',address=pair[0],method='Play')))
            print('Requested Play from selected phone.')
            time.sleep(.5)
        return pair,state,out
    finally:w.close()
def transport(path):
    tree=run('busctl','--system','--list','tree','org.bluez')
    states=[]
    for line in tree.splitlines():
        if line.startswith(path+'/') and '/fd' in line:
            try:
                state=run('busctl','--system','get-property','org.bluez',line,'org.bluez.MediaTransport1','State')
                states.append(state.split('"')[1])
            except (sp.SubprocessError,IndexError):pass
    return states
def profile(path,method):
    result=sp.run(['busctl','--system','--timeout=15s','call','org.bluez',path,'org.bluez.Device1',method,'s','0000110a-0000-1000-8000-00805f9b34fb'],capture_output=True,text=True,timeout=18)
    print(method,'accepted' if not result.returncode else 'not confirmed')
    return result.returncode==0
def reset_idle(pair,path):
    for _ in range(3):
        time.sleep(1)
        _,state,_=snapshot(pair)
        if rows('sink-inputs') or transport(path)!=['idle']:return
        require(state=='playing','Start music on the phone and leave it playing. No reset attempted.')
    calls=run('busctl','--system','--list','tree','org.ofono')
    require(calls and '/voicecall' not in calls,'Finish calls first.')
    print('Refreshing selected phone stereo audio only.')
    profile(path,'DisconnectProfile')
    time.sleep(2)
    snapshot(pair)
    if not rows('sink-inputs') and not transport(path):
        if not profile(path,'ConnectProfile'):
            time.sleep(3)
            snapshot(pair)
            if not transport(path):profile(path,'ConnectProfile')
    time.sleep(3)
def main():
    pair,state,out=snapshot()
    path='/org/bluez/hci0/dev_'+pair[0].replace(':','_')
    require(run('busctl','--system','get-property','org.bluez',path,'org.bluez.Device1','Paired')=='b true','Cannot verify paired music phone.')
    states=transport(path)
    print('Phone playback',state,'phone transport',states or 'none')
    if rows('sink-inputs'):
        print('Playback stream already present. Leaving it alone.')
    else:
        if '--reset-idle' in sys.argv and states==['idle']:
            reset_idle(pair,path)
        elif not states:
            snapshot(pair)
            profile(path,'ConnectProfile')
            time.sleep(2)
        snapshot(pair,True)
        print('Select Visteon-Cluster in Media output. Only tap Play if paused. Checking for 20 seconds.')
        for i in range(20):
            time.sleep(1)
            if rows('sink-inputs'):break
    _,state,out=snapshot(pair)
    states=transport(path)
    streams=rows('sink-inputs')
    routed=[x for x in streams if str(x['sink'])==str(out['index']) and not x.get('corked') and not x.get('mute')]
    print('Phone playback',state,'phone transport',states or 'none','speaker',out['state'],'streams',len(streams),'open to speaker',len(routed))
    if not streams and 'active' not in states:
        print('No incoming music. On Android check Media audio for Visteon-Cluster and select it in Media output.')
    elif not streams:print('Active phone transport but no Pi playback stream.')
    elif routed and out['state']=='RUNNING':print('Speaker stream running. Check audible sound at low volume.')
    else:print('Stream present but playback to speaker is not confirmed.')
try:main()
except Exception as e:raise SystemExit('Check stopped: '+type(e).__name__)
'@
if($Check){$code;return}
Write-Host 'Park, finish calls and guidance, keep Nova idle. Speaker at 20-30%. May resume music.'
$data=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($code.Replace("`r","")))
$mode=if($ResetIdle){'--reset-idle'}else{'--normal'}
ssh.exe -n -o ConnectTimeout=8 -o StrictHostKeyChecking=yes visteon@192.168.50.2 "echo $data | base64 -d | python3 -I -B -u - $mode"
