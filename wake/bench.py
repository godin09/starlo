import os, sys, subprocess as sp, runpy
from pathlib import Path
os.environ['LC_ALL']='C'
def run(*args):
    return sp.check_output(args,text=True,timeout=4).strip()
def pid():
    return run('systemctl','--user','show','visteon-cluster-ui','-p','MainPID','--value')
initial=pid()
root=Path('/proc',initial,'exe').resolve(strict=True).parent.parent
if root.parent!=Path.home()/'.local/lib/visteon' or not root.name.startswith('starlo.'):
    sys.exit('Starlo dashboard required')
os.chdir(root)
def guard():check_idle(pid,initial)
guard()
sources=[r.split()[1] for r in run('pactl','list','short','sources').splitlines()
         if 'brio' in r.lower() and 'monitor' not in r.lower()]
if len(sources)!=1 or run('pactl','get-source-mute',sources[0])!='Mute: no':
    sys.exit('Need one unmuted BRIO')
model=runpy.run_path(str(root/'standby/wake.py'))['Wake']()
correct=false=0
for prompt in ['', 'Starlo','Start','Starlo','Good morning','Carlo','Starlo']:
    for _ in range(26):model.feed(bytes(2560))
    guard()
    with sp.Popen(['parec','--raw','--device='+sources[0],'--rate=16000','--channels=1','--format=s16le',
                   '--latency-msec=60'],stdout=sp.PIPE,stdin=sp.DEVNULL) as mic:
        try:
            if len(mic.stdout.read(5120))!=5120:sys.exit('BRIO did not start')
            print('SAY '+prompt if prompt else 'Stay quiet',flush=True)
            raw=mic.stdout.read(36*2560)
            if len(raw)!=36*2560:sys.exit('Short microphone capture')
        finally:mic.terminate()
    guard()
    peak=0
    hit=False
    raw+=bytes(8*2560)
    for i in range(0,len(raw),2560):
        peak=max(peak,model.feed(raw[i:i+2560]))
        hit |= model.hits>=2
    del raw
    print('Detected',hit,'peak',round(peak,5))
    if prompt=='Starlo': correct+=hit
    else:false+=hit
print('Starlo',correct,'of 3, false triggers',false,'of 4')
print('STARLO_BRIO_PASS' if correct==3 and not false else 'Keep wake off and use tap for now')
