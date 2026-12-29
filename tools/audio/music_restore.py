"""Restore the selected phone's stereo stream once per PipeWire playback object."""
import json
import re
import sys
import time
from music_level import run, match, pct


def target(d, out, sinks, inputs):
    b = d['bluetooth']
    t = d['telephony']
    if not (-500 <= time.time()*1000-d['timestamp_ms'] < 2000):
        return None
    if (t.get('has_active_call') is not False or t.get('dial_pending') is not False
            or (t.get('active_call') or {}).get('path') or (b.get('pairing') or {}).get('active')
            or d['ble'].get('route_ready') or (d['ble'].get('navigation') or {}).get('active')
            or d['destination'].get('busy') or not b.get('available') or b.get('output_mode') != 'bluetooth'):
        return None
    a, speaker = b['music'], b['speaker']
    m = b['media']
    if a == speaker or not m.get('available') or m.get('address') != a or m.get('playback') != 'playing':
        return None
    for addr in (a, speaker):
        if not re.fullmatch('([A-F0-9]{2}:){5}[A-F0-9]{2}', addr):
            return None
        if sum(x.get('address') == addr and bool(x.get('connected')) for x in b['devices']) != 1:
            return None
    phone = next(x for x in b['devices'] if x.get('address') == a)
    name = phone.get('name') or ''
    if sum((x.get('name') or '').casefold() == name.casefold() for x in b['devices']) != 1:
        name = ''
    if not out.startswith('bluez_output.'+speaker.replace(':','_')+'.'):
        return None
    sink = next(x for x in sinks if x['name'] == out)
    if sink.get('mute') is not False or sink.get('state') != 'RUNNING':
        return None
    live = [x for x in inputs if str(x['sink']) == str(sink['index']) and not x.get('corked')]
    if len(live) != 1 or not match(live[0], a, name):
        return None
    stream = live[0]
    serial = str(stream['properties']['object.serial'])
    index = str(stream['index'])
    if not serial.isdigit() or not index.isdigit():
        return None
    return (a, out, serial, index), pct(stream), pct(sink)


def snapshot():
    import websocket
    w = websocket.create_connection('ws://127.0.0.1:8765', timeout=3,
                                    suppress_origin=True, http_no_proxy=['127.0.0.1'])
    try:
        d = json.loads(w.recv())
    finally:
        w.close()
    if (d.get('bluetooth',{}).get('media') or {}).get('playback') != 'playing':
        return None
    def rows(kind):
        return json.loads(run('pactl','-f','json','list',kind))
    return target(d, run('pactl','get-default-sink'), rows('sinks'), rows('sink-inputs'))


def restore(done):
    current = snapshot()
    if not current:
        return 'WAIT_MUSIC'
    ident, level, master = current
    if ident in done:
        return 'ALREADY_HANDLED'
    if level >= 100:
        done.add(ident)
        return 'ALREADY_FULL'
    if level <= 0 or not 0 < master <= 40:
        return 'WAIT_LOW_SPEAKER'
    time.sleep(1.5)
    while level < 100:
        tree = run('busctl','--system','--list','tree','org.ofono')
        if not tree or '/voicecall' in tree:
            return 'WAIT_CALL'
        if snapshot() != (ident, level, master):
            return 'INTERRUPTED'
        # Never fight a manual adjustment or keep trying on a failed write.
        done.add(ident)
        level = min(100, level+5)
        run('pactl','set-sink-input-volume',ident[-1],str(level)+'%')
        time.sleep(.65)
        if snapshot() != (ident, level, master):
            return 'INTERRUPTED'
    return 'MUSIC_LEVEL_OK'


if __name__ == '__main__':
    done = set()
    previous = ''
    while True:
        try:
            status = restore(done)
        except (Exception, SystemExit) as error:
            status = 'WAIT_BACKEND_OR_AUDIO_' + type(error).__name__
        if previous != status:
            print(status, flush=True)
            previous = status
        time.sleep(8)
