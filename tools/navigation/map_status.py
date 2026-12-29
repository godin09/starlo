import json,math,time,subprocess
from pathlib import Path
import websocket

def dashboard():
    pid=subprocess.check_output(['systemctl','--user','show','visteon-cluster-ui','-p','MainPID','--value'],text=True,timeout=4).strip()
    if not pid.isdigit() or pid=='0':
        print('Dashboard inactive')
        return
    root=Path('/proc',pid,'exe').resolve().parent.parent
    for file in ('map-ready','backend-ready'):
        p=root/file
        print(file,'current process',p.exists() and p.read_text().split()[:1]==[pid])
    for file in ('style.json','night.json'):
        try:
            style=json.loads((root/file).read_bytes())
            print(file,'layers',len(style['layers']),'sources',len(style['sources']))
        except (OSError,ValueError,KeyError,TypeError):print(file,'unavailable')

def tile(pos):
    try:
        lat,lon=float(pos['latitude']),float(pos['longitude'])
        if not (-85<lat<85 and -180<=lon<180):return 'invalid fix'
        x=int((lon+180)/360*16384)
        y=int((1-math.asinh(math.tan(math.radians(lat)))/math.pi)*8192)
        p=tiles/str(x)/(str(y)+'.pbf')
        return p.is_file() and p.stat().st_size>0
    except (KeyError,ValueError,TypeError,OSError):return 'unknown'

tiles=Path('/opt/visteon/maps/visteon-map-release.4RpqBb/tiles/14')
def diagnosis(s):
    if s.get("route_ready") and s["routeMatches"] and s["points"] >= 2:
        if not s.get("position_valid"):
            return "Route received. Waiting for fresh phone GPS. Check precise location."
        return "Route and GPS reached the backend. Check Maps view, recenter and dashboard rendering."
    if not s["R5"]:
        return "No R5 navigation support reported. Verify installed backend version."
    if not s["classic"] or not s["sync"]:
        return "Classic sync inactive. Check the selected phone and Connect app session."
    mask=s["received"] or 0
    if s["rejected"] and not mask:
        return "Navigation packets rejected. Check phone Live Traffic for the rejected type."
    if not mask:
        return "No accepted Classic navigation packets. Check R5 app version and Stream to cluster."
    if not s.get("navigation_ready"):
        return "Waiting for active guidance. Start a trip inside Visteon Connect and check GPS."
    if not mask & 4:
        return "No accepted Classic route geometry. Check phone route transfer progress."
    return "Route was sent during this session but current guidance has no matching geometry."

def main():
    pid=subprocess.check_output(['systemctl','--user','show','visteon-backend','-p','MainPID','--value'],text=True,timeout=4).strip()
    if pid.isdigit() and pid!='0':
        print('Running backend',Path('/proc',pid,'exe').resolve().parent.parent.name)
    dashboard()
    print('Known offline tiles at zoom 14',sum(p.stat().st_size>0 for p in tiles.glob('*/*.pbf')))
    ws=websocket.create_connection('ws://127.0.0.1:8765',timeout=5,suppress_origin=True,http_no_proxy=['127.0.0.1'])
    start=time.monotonic()
    prev=None
    route={}
    try:
        while time.monotonic()-start<15:
            d=json.loads(ws.recv())
            if 'route_update' in d:route=d['route_update'] or {}
            nav=d.get('ble') or {}
            bt=d.get('bluetooth') or {}
            dest=d.get('destination') or {}
            state={k:nav.get(k) for k in ('connected','position_valid','navigation_valid','navigation_ready','route_ready')}
            state.update(classic=bt.get('classic_link'),R5=bt.get('classic_navigation',False),received=bt.get('nav_received'),rejected=bt.get('nav_rejected'),appPoll=dest.get('available'),sync=dest.get('syncReady'),
                         points=len(route.get('points') or []),routeMatches=bool(route.get('route_id') and route.get('route_id')==nav.get('route_id')),
                         localTile=tile(nav.get('position') or {}) if nav.get('position_valid') else 'no GPS')
            if state!=prev:
                print(round(time.monotonic()-start,1),'s',*(f'{k}={v}' for k,v in state.items()))
                prev=state
    finally:ws.close()
    if prev:
        print('Latest state -',diagnosis(prev))
    print('MAP_CHECK_COMPLETE')
if __name__=='__main__':main()
