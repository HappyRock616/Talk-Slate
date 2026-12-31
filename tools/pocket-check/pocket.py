"""Desktop check of the new model: same steps the phone engine will take."""
import json,struct,time,sys,math
import numpy as np, onnxruntime as ort
def varint(b,p):
    r=s=0
    while True:
        x=b[p];p+=1;r|=(x&127)<<s
        if x<128:return r,p
        s+=7
def fields(b,s=0,e=None):
    e=len(b) if e is None else e;p=s
    while p<e:
        k,p=varint(b,p);w=k&7
        if w==0:v,q=varint(b,p);yield k>>3,w,p,q,v;p=q
        elif w==1:yield k>>3,w,p,p+8,None;p+=8
        elif w==5:yield k>>3,w,p,p+4,None;p+=4
        else:n,q=varint(b,p);yield k>>3,w,q,q+n,None;p=q+n
def patch(b,frm,to,names=None):
    b=bytearray(b);n=[]
    for f,w,s,e,_ in fields(b):
        if f!=7 or w!=2:continue
        for gf,gw,gs,ge,_ in fields(b,s,e):
            if gf not in(11,12,13):continue
            nm=''
            for f1,_,a,c,_ in fields(b,gs,ge):
                if f1==1:nm=b[a:c].decode()
            for f1,_,a,c,_ in fields(b,gs,ge):
                if f1!=2:continue
                for f2,_,a2,c2,_ in fields(b,a,c):
                    if f2!=1:continue
                    for f3,_,a3,c3,_ in fields(b,a2,c2):
                        if f3!=2:continue
                        for f4,_,a4,c4,_ in fields(b,a3,c3):
                            if f4!=1:continue
                            for f5,w5,a5,c5,v in fields(b,a4,c4):
                                if f5==1 and w5==0 and v==frm and c5-a5==2:
                                    b[a5]=(to&127)|128;b[a5+1]=to>>7;n.append((gf,nm))
    return bytes(b),n
class Tok:
    def __init__(s,path):
        b=open(path,'rb').read();s.p={};i=0;s.unk=0;s.byte={}
        for f,w,a,e,_ in fields(b):
            if f!=1:continue
            t='';sc=0.;ty=1
            for g,_,x,y,v in fields(b,a,e):
                if g==1:t=b[x:y].decode()
                elif g==2:sc=struct.unpack('<f',b[x:y])[0]
                elif g==3:ty=v
            if ty==1 or ty==4:s.p[t]=(i,sc)
            if ty==6:s.byte[int(t[3:5],16)]=i
            i+=1
        s.m=max(map(len,s.p));s.min=min(v[1] for v in s.p.values())
    def encode(s,x):
        x='▁'+x.replace(' ','▁');n=len(x);best=[(0,None,None)]+[(-1e9,None,None)]*n
        for i in range(n):
            for l in range(1,min(s.m,n-i)+1):
                q=s.p.get(x[i:i+l])
                if q and best[i][0]+q[1]>best[i+l][0]:best[i+l]=(best[i][0]+q[1],i,[q[0]])
            u=best[i][0]+s.min-10
            if u>best[i+1][0]:best[i+1]=(u,i,[s.byte.get(c,0) for c in x[i].encode()])
        o=[];i=n
        while i:o=best[i][2]+o;i=best[i][1]
        return o
T={'tensor(float)':np.float32,'tensor(float16)':np.float16,'tensor(int64)':np.int64,'tensor(bool)':np.bool_}
def sess(m,th=8):
    o=ort.SessionOptions();o.intra_op_num_threads=th;return ort.InferenceSession(m,o,providers=['CPUExecutionProvider'])
def init(s):return {i.name:np.zeros([d if isinstance(d,int) else 0 for d in i.shape],T[i.type]) for i in s.get_inputs() if i.name.startswith('state_')}
def nxt(s,r):return {o.name[4:]:v for o,v in zip(s.get_outputs(),r) if o.name.startswith('out_state_')}
def safet(p):
    b=open(p,'rb').read();n=struct.unpack('<Q',b[:8])[0];h=json.loads(b[8:8+n]);o={}
    for k,v in h.items():
        if k=='__metadata__':continue
        a,e=v['data_offsets'];o[k]=np.frombuffer(b[8+n+a:8+n+e],{'F32':np.float32,'I64':np.int64,'F16':np.float16}[v['dtype']]).reshape(v['shape'])
    return o
def voice_state(s,p):
    st=init(s);v=safet(p)
    for l in range(6):
        c=v[f'transformer.layers.{l}.self_attn/cache'];n=int(v[f'transformer.layers.{l}.self_attn/offset'][0])
        st[f'state_{3*l}'][:,:n]=c[0,:,:n];st[f'state_{3*l+1}'][:,:n]=c[1,:,:n];st[f'state_{3*l+2}'][:]=n
    return st
def lm(s,st,seq,txt):
    r=s.run(None,dict(st,sequence=seq,text_embeddings=txt));n=[o.name for o in s.get_outputs()]
    return r[n.index('conditioning')],float(np.ravel(r[n.index('eos_logit')])[0]),nxt(s,r)
def gen(main,flow,text,tok,st,t,seed=1,temp=.3):
    rng=np.random.default_rng(seed);ids=tok.encode(t)
    e=text.run(None,{'token_ids':np.array([ids],np.int64)})[0]
    _,_,st=lm(main,st,np.zeros((1,0,32),np.float32),e)
    cur=np.full((1,1,32),np.nan,np.float32);out=[];eos=[];at=None
    for f in range(math.ceil((len(ids)/3+2)*12.5)):
        c,l,st=lm(main,st,cur,np.zeros((1,0,1024),np.float32));eos.append(round(l,1))
        if at is None and l>-4:at=f
        x=(rng.standard_normal((1,32))*temp**.5).astype(np.float32)
        x=x+flow.run(None,{'c':c.reshape(-1),'s':np.zeros((1,1),np.float32),'t':np.ones((1,1),np.float32),'x':x})[0]
        out.append(x.copy());cur=x.reshape(1,1,32)
        if at is not None and f-at+1>=3:break
    return np.concatenate(out),eos,ids
def dec(s,lat,sizes):
    st=init(s);o=[];p=0;i=0
    while p<len(lat):
        n=min(sizes[min(i,len(sizes)-1)],len(lat)-p);r=s.run(None,dict(st,latent=lat[None,p:p+n]));st=nxt(s,r)
        o.append(np.ravel(r[[x.name for x in s.get_outputs()].index('audio_frame')]));p+=n;i+=1
    return np.concatenate(o)
def wav(p,a):
    d=(np.clip(a,-1,1)*32767).astype('<i2').tobytes()
    open(p,'wb').write(b'RIFF'+struct.pack('<I',36+len(d))+b'WAVEfmt '+struct.pack('<IHHIIHH',16,1,1,24000,48000,2,16)+b'data'+struct.pack('<I',len(d))+d)
def snr(a,b):n=np.sum((a-b)**2);return 99. if n==0 else 10*np.log10(np.sum(a**2)/n)
