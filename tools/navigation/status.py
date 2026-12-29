import json, time, subprocess
from pathlib import Path
import websocket

def state(d):
    bt=d.get('bluetooth') or {}
    ble=d.get('ble') or {}
    dest=d.get('destination') or {}
    return dict(selected=bool(bt.get('selected')),connected=bool(ble.get('connected')),
                classic=bool(bt.get('classic_link')),R6=bool(bt.get('classic_search_supported')),
                classicSearch=bool(bt.get('classic_search')),searchReady=bool(dest.get('available')),
                busy=bool(dest.get('busy')),results=len(dest.get('rows') or []),
                gps=bool(ble.get('position_valid')),guidance=bool(ble.get('navigation_ready')),
                route=bool(ble.get('route_ready')))

if __name__=='__main__':
    pid=int(subprocess.check_output(['systemctl','--user','show','visteon-cluster-ui','-p','MainPID','--value']))
    root=Path('/proc/%s/exe'%pid).resolve(strict=True).parents[1]
    print('Dashboard',root.name,'VoiceNav installed',(root/'speech/nav.h').is_file())
    sock=websocket.create_connection('ws://127.0.0.1:8765',timeout=5,suppress_origin=True,http_no_proxy=['127.0.0.1'])
    sock.settimeout(1)
    print('READY - Tap once and say Navigate to Coimbatore Junction. Watch for results. Monitoring for 40 seconds.')
    start=time.monotonic()
    prev=None
    last=None
    try:
        while time.monotonic()-start<40:
            try:raw=sock.recv()
            except websocket.WebSocketTimeoutException:continue
            if not raw:break
            d=json.loads(raw)
            if 'destination' not in d:continue
            s=state(d)
            current=d['destination'].get('id')
            if s!=prev or current!=last:
                print(round(time.monotonic()-start,1),'s',*(f'{k}={v}' for k,v in s.items()),'newRequest=',prev is not None and current!=last)
                prev,last=s,current
    finally:sock.close()
    if not prev:raise SystemExit('No destination telemetry.')
    print('VOICE_NAV_CHECK_COMPLETE')
