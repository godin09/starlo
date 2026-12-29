"""Fit an additional local Starlo detector, leaving the original speech model intact."""
import os,sys,runpy,subprocess as sp,hashlib,tempfile,io
from pathlib import Path
os.environ['OPENBLAS_NUM_THREADS']='1'
os.environ['LC_ALL']='C'
original='eb4e446f39d1d1e6f3bc8adea115e835004ea2f4140521427b7707c18edc520a'
def digest(b):return hashlib.sha256(b).hexdigest()

def windows(det,raw):
    # Match the streaming detector including its rolling feature history.
    rows=[]
    for _ in range(26):det.feed(bytes(2560))
    for j in range(0,len(raw)-2559,2560):
        det.feed(raw[j:j+2560])
        rows.append(det.features[-10:].copy())
    w=det.weights
    return ((np.array(rows)-w['mu'])/w['sd']).reshape(-1,960).astype('f')

def fit(positives,negatives,background,w):
    # Linear discriminant learned from local examples and synthetic distractors.
    # Use the joint span of the entire word, allowing for different end times.
    pos=np.concatenate(positives)
    neg=np.vstack([background,*negatives])
    X=np.vstack((pos,neg)).astype('f')
    y=np.r_[np.ones(len(pos)),np.zeros(len(neg))].astype('f')
    mass=np.where(y>0,.4/len(pos),.6/len(neg)).astype('f')
    mass[-sum(map(len,negatives)):]*=3
    coef=np.zeros(960,'f')
    bias=-2.
    for _ in range(180):
        logits=X@coef+bias
        err=(1/(1+np.exp(-np.clip(logits,-40,40)))-y)*mass
        coef-=.013*(err@X+.018*coef)
        bias-=.15*float(err.sum())
    # Require evidence in two nearby frames above every training distractor.
    floor=max(0.,float(np.max(neg@coef+bias))+.25)
    if not np.isfinite(coef).all() or not np.isfinite(floor) or np.max(pos@coef+bias)<=floor:
        sys.exit('Training examples overlap. Repeat in a quiet cabin. No settings changed.')
    # The factory score can be strongly negative even on a real wake word.
    # Fit the extra unit against that score. Its output is zero on training negatives.
    for gain in (37.,55.,80.,110.):
        candidate=dict(w,a=np.vstack((w['a'],coef)),b=np.append(w['b'],np.float32(bias-floor)),
                       c=np.hstack((w['c'],np.array([[gain]],'f'))))
        covered=sum(classify(x,candidate) for x in positives)
        if covered>=.9*len(positives):break
    print('Training windows detected',covered,'of',len(positives),'local weight',gain)
    return candidate

def classify(rows,w):
    z=(np.maximum(rows@w['a'].T+w['b'],0)@w['c'].T+w['e']).ravel()
    return any(max(v)>=np.log(99) and sorted(v)[-2]>=np.log(.97/.03) for v in
               (z[j:j+3] for j in range(len(z)-2)))

def inspect_clip(raw,quiet):
    signal=np.frombuffer(raw,'<i2').astype('f')/32768
    rms=np.sqrt(np.mean(signal.reshape(-1,320)**2,axis=1))
    db=lambda n:20*np.log10(max(1e-6,float(n)))
    noise=np.percentile(rms,20)
    # Work in 20 ms blocks. Isolated knocks at either edge must not move
    # the training window away from the spoken word.
    loud=rms>max(.003,noise*3.5,np.percentile(rms,95)*.10)
    active=np.flatnonzero(loud & (np.convolve(loud.astype(int),np.ones(5),'same')>=3))
    clipped=np.mean(abs(signal)>.999)
    print('Peak %.1f dBFS, noise %.1f dBFS, clipped %.2f%%'%(db(abs(signal).max()),db(noise),100*clipped))
    if quiet:
        # Use the whole ambient recording as a negative, including transient noises.
        # Count activity locally so unrelated sounds cannot add up across the clip.
        strongest=int(np.convolve(loud.astype(int),np.ones(25,dtype=int),'valid').max())
        print('Ambient activity',20*strongest,'ms in busiest 500 ms, total',20*int(loud.sum()),'ms')
        if noise>.035:
            print('High continuous noise floor. Check nearby fans or audio sources.')
            return None
        if clipped>.005:
            print('BRIO input overloaded during ambient capture.')
            return None
        if strongest>=20 or np.mean(loud)>.35:
            print('Persistent background activity. Wait for nearby voices or music to stop.')
            return None
        return 0
    # Ignore small detached clusters of activity when locating the spoken phrase.
    groups=np.split(active,np.flatnonzero(np.diff(active)>8)+1)
    active=np.concatenate([g for g in groups if len(g)>=6] or [active[:0]])
    if len(active)<8:
        print('Too little clear speech. Speak normally once after SAY.')
        return None
    if active[0]<2 or active[-1]>len(rms)-6:
        print('Sound at the recording boundary. Wait half a second after SAY, then speak once.')
        return None
    if clipped>.005:
        print('Microphone overload. Move slightly farther from the BRIO or speak more softly.')
        return None
    if np.max(np.diff(active))>18:
        print('Separated sounds. Say the phrase once without other speech.')
        return None
    print('Speech span',20*(active[-1]-active[0]+1),'ms')
    return (active[-1]+1)//4

def rehearsal():
    import wave
    def clip(i):
        with wave.open(str(next(Path('samples').glob('*-'+str(i)+'.wav')))) as f:
            a=f.readframes(f.getnframes())
        return (bytes(16000)+a+bytes(36*2560))[:36*2560]
    pos=[];neg=[]
    for i in [0,1,51,100,102,5,9,17]:
        raw=clip(i);end=inspect_clip(raw,False);x=windows(model,raw+bytes(8*2560))
        if i in (5,9,17):neg.append(x)
        else:pos.append(x[end+1:end+6])
    w=fit(pos,neg,bank,model.weights)
    d=np.load('features.npz')
    g=d['g'];x=((d['x']-w['mu'])/w['sd']).reshape(-1,960)
    hits=[i for i in np.unique(g[g>=0]) if classify(x[g==i],w)]
    print('Synthetic hits',hits)
    assert all(i%200<154 for i in hits) and len(hits)==8
    assert not any(classify(x,w) for x in neg)
    print('MODEL_PASS')
if __name__=='__main__' and sys.argv[1:]==['rehearse']:
    sys.path.insert(0,str(Path('../Nova-Cabin32/build/win').resolve()))
    import numpy as np
    exec(Path('wake.py').read_text().split("if __name__")[0].replace("base/(file+'.onnx')","Path('../Nova-Cabin32/build')/(file+'.onnx')"))
    model=Wake()
    bank=np.load('background.npz')['x'].astype('f')/12
    rehearsal()
    sys.exit()
def store(path,data):
    with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())
    os.replace(out.name,path)

def commit(data):
    guard()
    if weights.read_bytes()!=before or manifest.read_bytes()!=listing:sys.exit('Release changed, stopped')
    entry=digest(before).encode()+b'  standby/starlo.npz\n'
    if listing.count(entry)!=1:sys.exit('Unexpected manifest')
    revised=listing.replace(entry,digest(data).encode()+b'  standby/starlo.npz\n')
    try:
        store(weights,data)
        store(manifest,revised)
        sp.run(['sha256sum','--quiet','-c',str(manifest)],check=True,timeout=25)
        sp.run([sys.executable,'-IB','standby/wake.py','test'],check=True,timeout=40)
        guard()
    except BaseException:
        store(weights,before)
        store(manifest,listing)
        print('Restored previous weights')
        raise

def capture(prompt):
    for attempt in range(3):
        guard()
        with sp.Popen(['parec','--raw','--device='+sources[0],'--rate=16000','--channels=1',
                       '--format=s16le','--latency-msec=60'],stdout=sp.PIPE,stdin=sp.DEVNULL) as mic:
            try:
                if len(mic.stdout.read(25600))!=25600:sys.exit('BRIO did not start')
                print('SAY '+prompt if prompt else 'Ambient check. Stay quiet for 3 seconds.',flush=True)
                raw=mic.stdout.read(40*2560)
                if len(raw)!=40*2560:sys.exit('Short microphone capture')
            finally:mic.terminate()
        guard()
        end=inspect_clip(raw,not prompt)
        if end is not None:return raw,end
    sys.exit('Capture incomplete. No model change.')

def enroll():
    pos=[];neg=[];tests=[]
    print('Starlo calibration 3. Wait half a second after SAY. Use a relaxed indoor voice.')
    for prompt in ['', 'Starlo','Start','Starlo','Carlo','Starlo','Good morning','Starlo','Carlo','Starlo']:
        raw,end=capture(prompt)
        frames=windows(model,raw+bytes(8*2560))
        if prompt=='Starlo':
            for shift in (0,480,960):
                # Include quieter examples. Never boost an already clipped input.
                if shift:
                    quieter=(np.frombuffer(raw,'<i2')*(.65 if shift==480 else .36)).astype('<i2').tobytes()
                    x=windows(model,bytes(shift*2)+quieter+bytes(8*2560))
                else:x=frames
                i=end+1+round(shift/1280)
                pos.append(x[i:i+5])
            neg.append(frames[:max(1,end-13)])
        else:
            neg.append(frames)
            if prompt:
                for shift in (480,960):
                    neg.append(windows(model,bytes(shift*2)+raw+bytes(8*2560)))
        del raw
    print('Learning the local pronunciation...')
    candidate=fit(pos,neg,bank,model.weights)
    if any(classify(x,candidate) for x in neg):sys.exit('Training false trigger. No change.')
    print('Checking fresh phrases. No assistant response expected.')
    for prompt in ['', 'Starlo','Star','Starlo','Hello','Start now','Starlo','Carlo']:
        raw,_=capture(prompt)
        frames=windows(model,raw+bytes(8*2560))
        del raw
        hit=classify(frames,candidate)
        print('Original',classify(frames,model.weights),'personalized',hit)
        tests.append(hit==(prompt=='Starlo'))
    print('Starlo',sum(tests[i] for i in (1,3,6)),'of 3, false triggers',
          sum(not tests[i] for i in (0,2,4,5,7)),'of 5')
    if not all(tests):sys.exit('Calibration missed a phrase or false triggered. Keeping previous weights. Leave wake off.')
    buf=io.BytesIO()
    np.savez(buf,**candidate)
    return buf.getvalue()

if __name__=='__main__' and sys.argv[1:] in (['train'],['restore']):
    import base64,fcntl
    os.umask(0o077)
    def run(*args):return sp.check_output(args,text=True,timeout=4).strip()
    def pid():return run('systemctl','--user','show','visteon-cluster-ui','-p','MainPID','--value')
    initial=pid()
    root=Path('/proc',initial,'exe').resolve(strict=True).parent.parent
    if root.parent!=Path.home()/'.local/lib/visteon' or not root.name.startswith('starlo.'):
        sys.exit('Starlo dashboard required')
    os.chdir(root)
    lock=open('.calibration.lock','a')
    fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
    def guard():check_idle(pid,initial)
    guard()
    weights=Path('standby/starlo.npz')
    manifest=Path('ready.sha256')
    backup=Path('starlo-factory.npz')
    if any(p.is_symlink() for p in (Path('standby'),weights,manifest,backup)):sys.exit('Unexpected link')
    before=weights.read_bytes()
    listing=manifest.read_bytes()
    if digest(Path('standby/wake.py').read_bytes())!='c3e64cbc7a578d98b838fc0e5f3b0820ee6e16e5493157840069d3260286354f':
        sys.exit('Different wake engine')
    sp.run(['sha256sum','--quiet','-c',str(manifest)],check=True,timeout=25)
    baseline=backup.read_bytes() if backup.exists() else before
    if digest(baseline)!=original:sys.exit('Factory weights missing or changed')
    if sys.argv[1]=='restore':
        if before!=baseline:commit(baseline)
        print('STARLO_FACTORY_WAKE_RESTORED')
        sys.exit()
    sources=[r.split()[1] for r in run('pactl','list','short','sources').splitlines()
             if 'brio' in r.lower() and 'monitor' not in r.lower()]
    if len(sources)!=1 or run('pactl','get-source-mute',sources[0])!='Mute: no':
        sys.exit('Need one unmuted BRIO')
    model=runpy.run_path(str(root/'standby/wake.py'))['Wake']()
    import numpy as np
    with np.load(io.BytesIO(baseline),allow_pickle=False) as params:model.weights=dict(params)
    payload=base64.b64decode('BANK_DATA')
    if digest(payload)!='32fe5d63b040ed67b921421ac78733d50a4410bcda85ab4ff9dc2c9947273b05':sys.exit('Background file mismatch')
    bank=np.load(io.BytesIO(payload),allow_pickle=False)['x'].astype('f')/12
    data=enroll()
    guard()
    if not backup.exists():store(backup,baseline)
    commit(data)
    print('STARLO_CALIBRATED. Wake remains off. Enable Starlo in Settings when parked.')
