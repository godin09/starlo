"""Shared preflight for Starlo mic scripts streamed over SSH."""
import json, os, sys, subprocess as sp
from pathlib import Path

def ofono_rows(path, interface, method):
    reply=sp.check_output(['busctl','--system','--json=short','call','org.ofono',path,
                           'org.ofono.'+interface,method],timeout=4,stderr=sp.DEVNULL)
    doc=json.loads(reply)
    if doc['type']!='a(oa{sv})' or len(doc['data'])!=1 or not isinstance(doc['data'][0],list):
        raise ValueError()
    return doc['data'][0]

def call_states():
    states=[]
    for path,props in ofono_rows('/','Manager','GetModems'):
        interfaces=props['Interfaces']['data']
        if not isinstance(interfaces,list):raise ValueError()
        if 'org.ofono.VoiceCallManager' not in interfaces:continue
        for _,call in ofono_rows(path,'VoiceCallManager','GetCalls'):
            state=call['State']['data']
            states.append(state if state in ('active','held','dialing','alerting','incoming','waiting','disconnected') else 'unknown')
    return states

def check_idle(pid,initial):
    if Path('standby/enabled').exists():sys.exit('Turn Starlo wake OFF first.')
    if pid()!=initial:sys.exit('DASHBOARD_CHANGED. Let the dashboard finish restarting and retry.')
    try:
        states=call_states()
    except (ValueError,KeyError,TypeError,IndexError,sp.SubprocessError,OSError):
        sys.exit('OFONO_UNAVAILABLE. Cannot confirm call state. Keep wake off.')
    busy=[s for s in states if s!='disconnected']
    if busy:sys.exit('CALL_BUSY '+','.join(busy)+'. Finish calls on the connected phone and retry.')
    # Existing dashboard guard verifies fresh call, dial, navigation and search state.
    try:
        result=sp.run([sys.executable,'-IB','guard.py'],timeout=8)
    except sp.TimeoutExpired:
        sys.exit('COCKPIT_IDLE_TIMEOUT. Wait for the cluster connection.')
    if result.returncode:sys.exit('COCKPIT_NOT_IDLE. Check the preceding message.')
    chat=sp.run(['pgrep','-u',str(os.getuid()),'-f','/speech/voice --panel'],stdout=sp.DEVNULL)
    if chat.returncode==0:sys.exit('Stop chat first.')
    if chat.returncode!=1:sys.exit('Cannot check chat status.')
    if pid()!=initial:sys.exit('DASHBOARD_CHANGED. Wait for a stable dashboard.')
