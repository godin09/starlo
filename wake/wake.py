"""One detector per standby session. PCM stays in memory. Exit 0 only on detection."""
import ctypes as c
import os, sys, time
from pathlib import Path
base=Path(__file__).resolve().parent
sys.path.insert(0,str(base/'runtime'))
os.environ['OPENBLAS_NUM_THREADS']='1'
import numpy as np
import onnxruntime as ort

def network(file):
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=opts.inter_op_num_threads=1
    opts.log_severity_level=3
    session=ort.InferenceSession(str(base/(file+'.onnx')),opts,providers=['CPUExecutionProvider'])
    key=session.get_inputs()[0].name
    return lambda x:session.run(None,{key:x})[0]

class Wake:
    def __init__(self):
        self.mel=network('melspectrogram')
        self.embed=network('embedding_model')
        with np.load(base/'starlo.npz',allow_pickle=False) as data:
            self.weights=dict(data)
        self.tail=np.zeros(480,np.float32)
        self.frames=np.ones((76,32),np.float32)
        self.features=np.zeros((16,96),np.float32)
        self.count=self.hits=0
        self.recent=[0.,0.]
    def feed(self,data):
        if len(data)!=2560: raise ValueError('Invalid BRIO frame')
        audio=np.concatenate((self.tail,np.frombuffer(data,'<i2')))
        self.tail=audio[-480:].copy()
        spec=self.mel(audio[None]).reshape(-1,32)/10+2
        self.frames=np.vstack((self.frames,spec))[-76:].copy()
        feat=self.embed(self.frames[None,:,:,None]).reshape(1,96)
        self.features=np.vstack((self.features[1:],feat))
        w=self.weights
        x=((self.features[-10:]-w['mu'])/w['sd']).reshape(-1)
        h=np.maximum(0,w['a']@x+w['b'])
        p=float(1/(1+np.exp(-np.clip((w['c']@h+w['e']).item(),-50,50))))
        self.count+=1
        # Keep the strong two-frame trigger. Accept a softer peak only with temporal support.
        self.recent=(self.recent+[p])[-3:]
        high,second=sorted(self.recent,reverse=True)[:2]
        self.hits=2 if self.count>=16 and high>=.99 and second>=.97 else 0
        return p

class Format(c.Structure):
    _fields_=[('format',c.c_int),('rate',c.c_uint32),('channels',c.c_uint8)]

def listen(model):
    lib=c.CDLL('libpulse-simple.so.0')
    ptr,st=c.c_void_p,c.c_char_p
    lib.pa_simple_new.argtypes=[st,st,c.c_int,st,st,c.POINTER(Format),ptr,ptr,ptr]
    lib.pa_simple_new.restype=ptr
    lib.pa_simple_read.argtypes=[ptr,ptr,c.c_size_t,ptr]
    lib.pa_simple_free.argtypes=[ptr]
    attrs=(c.c_uint32*5)(0xffffffff,0xffffffff,0xffffffff,0xffffffff,1280)
    mic=lib.pa_simple_new(None,b'Starlo',2,os.environ['NOVA_SOURCE'].encode(),b'Local wake',c.byref(Format(3,16000,1)),None,attrs,None)
    if not mic: raise RuntimeError('BRIO unavailable')
    buf=c.create_string_buffer(2560)
    try:
        while lib.pa_simple_read(mic,buf,2560,None)==0:
            model.feed(buf.raw)
            if model.count==16: print('READY',flush=True)
            if model.hits>=2: return 0
        return 2
    finally: lib.pa_simple_free(mic)

if __name__=='__main__':
    m=Wake()
    if sys.argv[1:]==['test']:
        start=time.monotonic()
        if max(m.feed(bytes(2560)) for _ in range(40))>=.16 or time.monotonic()-start>3.2:
            raise RuntimeError('Wake inference failed silence or speed test')
        print('WAKE_SILENCE_REALTIME_PASS')
        import wave
        with wave.open(str(base/'sample.wav')) as sample:
            data=sample.readframes(sample.getnframes())+bytes(64000)
        detected=False
        for i in range(0,len(data)-2559,2560):
            m.feed(data[i:i+2560])
            if m.hits>=2:
                detected=True
                break
        if not detected: raise RuntimeError('Known wake sample missed')
        print('WAKE_SAMPLE_PASS')
    elif sys.argv[1:]==['listen']:
        os._exit(listen(m))
    else: sys.exit(2)
