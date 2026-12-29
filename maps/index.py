"""Read named point features from local OpenMapTiles zoom 14 display tiles."""
import gzip,json,math,sys
from pathlib import Path

def varint(data,i):
    n=0
    for shift in range(0,70,7):
        b=data[i]
        i+=1
        n|=(b&127)<<shift
        if b<128:return n,i
    raise ValueError('Bad integer')

def fields(data):
    i=0
    while i<len(data):
        key,i=varint(data,i)
        typ=key&7
        if typ==0:value,i=varint(data,i)
        else:
            if typ==2:n,i=varint(data,i)
            else:n={1:8,5:4}[typ]
            value=data[i:i+n]
            if len(value)!=n:raise ValueError('Truncated tile')
            i+=n
        yield key>>3,value

def numbers(b):
    i=0
    while i<len(b):
        n,i=varint(b,i)
        yield n

def points(path):
    x,y=int(path.parent.name),int(path.stem)
    blob=path.read_bytes()
    if blob.startswith(b'\x1f\x8b'):blob=gzip.decompress(blob)
    for key,layer in fields(blob):
        if key!=3:continue
        parts=list(fields(layer))
        meta=dict(parts)
        if meta[1] not in (b'poi',b'place'):continue
        extent=meta.get(5,4096)
        keys=[v.decode() for k,v in parts if k==3]
        values=[dict(fields(v)).get(1,b'').decode() for k,v in parts if k==4]
        for k,v in parts:
            if k!=2:continue
            f=dict(fields(v))
            if f.get(3)!=1 or 2 not in f:continue
            tags=iter(numbers(f[2]))
            attr={keys[a]:values[b] for a,b in zip(tags,tags)}
            name=attr.get('name:en') or attr.get('name:latin') or attr.get('name')
            if not name:continue
            g=iter(numbers(f[4]))
            if next(g)!=9:continue
            dx,dy=[(a>>1)^-(a&1) for a in (next(g),next(g))]
            if not (0<=dx<extent and 0<=dy<extent):continue
            lon=(x+dx/extent)*360/16384-180
            lat=math.degrees(math.atan(math.sinh(math.pi*(1-2*(y+dy/extent)/16384))))
            kind=attr.get('subclass') or attr.get('class') or 'place'
            yield (' '.join(name.split()),kind.replace('_',' '),round(lat,6),round(lon,6))

def build(folder,out):
    rows=set()
    files=sorted(folder.glob('*/*.pbf'))
    for path in files:rows.update(points(path))
    if not rows:raise SystemExit('No named locations found. No UI changes.')
    out.write_text(json.dumps(sorted(rows),ensure_ascii=False,separators=(',',':')),encoding='utf-8')
    print('OFFLINE_INDEX',len(rows),'places from',len(files),'tiles')

if __name__=='__main__':build(Path(sys.argv[1]),Path(sys.argv[2]))
