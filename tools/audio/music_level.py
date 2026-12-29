import sys,subprocess as sp,json,re,time
def run(*args):
    return sp.check_output(args,timeout=4,text=True,stderr=sp.DEVNULL).strip()
def require(ok,msg):
    if not ok:raise SystemExit(msg)
def reason(s,addr,name):
    p=s.get('properties',{})
    if s.get('corked') or s.get('mute') or len(s.get('volume',{}))!=2:return 'inactive or non-stereo'
    role=str(p.get('media.role') or '').lower()
    if role not in ('','music','multimedia','media','unknown'):return 'non-music role'
    label=str(p.get('media.name') or '')
    if re.search('sco|headset|handsfree|hfp|hsp|msbc',label,re.I):return 'possible call audio'
    reported=str(p.get('api.bluez5.address') or '').upper()
    node=str(p.get('node.name') or '').upper()
    bt=node.startswith('BLUEZ_INPUT.')
    if reported and reported!=addr:return 'phone address mismatch'
    if bt and not (node+'.').startswith('BLUEZ_INPUT.'+addr.replace(':','_')+'.'):return 'Bluetooth node mismatch'
    if bt or (reported and ' (codec ' in label):return ''
    if name and label.casefold().startswith(name.casefold()+' (codec ') and label.endswith(')'):return ''
    return 'phone label or Bluetooth identity missing'
def match(s,addr,name):
    return not reason(s,addr,name)
def pct(row):
    v=[float(x['value'])*100/65536 for x in row['volume'].values()]
    require(len(v)==2 and abs(v[0]-v[1])<0.5,'Unequal stereo levels. Stopped.')
    return round(v[0])
def snap():
    import websocket
    w=websocket.create_connection('ws://127.0.0.1:8765',timeout=3,suppress_origin=True,http_no_proxy=['127.0.0.1'])
    try:d=json.loads(w.recv())
    finally:w.close()
    b=d.get('bluetooth') or {}
    t=d.get('telephony') or {}
    mode=sys.argv[2] if len(sys.argv)>2 else 'bluetooth'
    require(-500<time.time()*1000-d.get('timestamp_ms',0)<2000 and b.get('available') and b.get('output_mode')==mode,'Selected output not ready.')
    require(not(t.get('has_active_call') or t.get('dial_pending') or (b.get('pairing') or {}).get('active')),'Finish calls and pairing first.')
    a=(b.get('music') or '').upper()
    r=next((x for x in b.get('devices',[]) if x.get('address')==a and x.get('connected')),None)
    require(a and r,'Select the connected music phone first.')
    out=run('pactl','get-default-sink')
    if mode=='aux':
        m=b.get('media') or {}
        require(out.startswith('alsa_output.') and 'mailbox' in out,'AUX is not the default output.')
        require(m.get('address')==a and m.get('playback')=='playing','Play music on the selected phone.')
        require(t.get('has_active_call') is False and t.get('dial_pending') is False and not (t.get('active_call') or {}).get('path') and not d['ble'].get('route_ready') and not (d['ble'].get('navigation') or {}).get('active') and not d['destination'].get('busy'),'Finish calls and guidance first.')
    else:
        require(mode=='bluetooth' and b.get('speaker') and out.startswith('bluez_output.') and b['speaker'].replace(':','_').upper() in out.upper(),'Saved speaker is not the active Bluetooth output.')
    sink=next(x for x in json.loads(run('pactl','-f','json','list','sinks')) if x['name']==out)
    if mode=='aux':
        require(sink.get('state')=='RUNNING' and sink.get('mute') is False and pct(sink)<=25,'Set AUX to 20% and keep music playing.')
    rows=[x for x in json.loads(run('pactl','-f','json','list','sink-inputs')) if str(x['sink'])==str(sink['index']) and not x.get('corked') and not x.get('mute')]
    require(len(rows)==1,'Expected one open stream, found '+str(len(rows)))
    why=reason(rows[0],a,r.get('name'))
    require(not why,'Music identification stopped: '+why)
    s=rows[0]
    serial=s['properties'].get('object.serial')
    require(serial and str(s['index']).isdigit(),'Stream identity unavailable.')
    return (a,out,serial,str(s['index'])),pct(s),pct(sink)
def main(target):
    ident,current,master=snap()
    print('Speaker',master,'percent | phone music',current,'percent')
    if current>=target:return
    require(0<current and 0<master<=50,'Set cluster speaker volume to 30-40 percent first, with music playing.')
    time.sleep(1)
    while current<target:
        tree=run('busctl','--system','--list','tree','org.ofono')
        require(tree and '/voicecall' not in tree,'Call state not idle.')
        require(snap()==(ident,current,master),'Route or levels changed. Stopped.')
        current=min(target,current+5)
        run('pactl','set-sink-input-volume',ident[-1],str(current)+'%')
        time.sleep(.55)
        require(snap()==(ident,current,master),'Level or route changed. Check audio.')
        print('Verified music',current,'percent')
    print('MUSIC_LEVEL_OK')
if __name__=='__main__':
    try:main(int(sys.argv[1]))
    except Exception as e:sys.exit('Stopped: '+type(e).__name__)
