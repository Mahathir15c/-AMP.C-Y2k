import numpy as np, struct, sys
fs=2822400; secs=0.6; n=int(fs*secs); n-=n%(8*4096*1)  # whole blocks
t=np.arange(n)/fs
def sdm(x):
    # 2nd-order delta-sigma, error feedback form (stable for |x|<=0.7)
    out=np.empty(len(x),dtype=np.uint8); i1=0.0;i2=0.0;y=0.0
    for k in range(len(x)):
        i1+= x[k]-y
        i2+= i1-y
        y=1.0 if i2>=0 else -1.0
        out[k]=1 if y>0 else 0
    return out
L=sdm(0.5*np.sin(2*np.pi*1000*t)); R=sdm(0.3*np.sin(2*np.pi*3000*t))
def pack(bits,lsb):
    b=bits.reshape(-1,8)
    w=(1<<np.arange(8)) if lsb else (1<<np.arange(7,-1,-1))
    return (b*w).sum(axis=1).astype(np.uint8)
# DSF (LSB first)
Lb=pack(L,True);Rb=pack(R,True);bs=4096
nb=len(Lb)//bs
data=b''.join(Lb[i*bs:(i+1)*bs].tobytes()+Rb[i*bs:(i+1)*bs].tobytes() for i in range(nb))
def id3(title,artist):
    def fr(i,t):
        body=b'\x03'+t.encode(); return i.encode()+struct.pack('>I',len(body))+b'\0\0'+body
    f=fr('TIT2',title)+fr('TPE1',artist); sz=len(f)
    ss=bytes([(sz>>21)&0x7f,(sz>>14)&0x7f,(sz>>7)&0x7f,sz&0x7f])
    return b'ID3\x03\x00\x00'+ss+f
tag=id3('Test Tone','Aura')
fmt=b'fmt '+struct.pack('<Q',52)+struct.pack('<IIIIIIQII',1,0,2,2,fs,1,n,bs,0)
datac=b'data'+struct.pack('<Q',len(data)+12)+data
meta=28+len(fmt)+len(datac)
hdr=b'DSD '+struct.pack('<QQQ',28,meta+len(tag),meta)
open('t.dsf','wb').write(hdr+fmt+datac+tag)
# DFF (MSB first, byte interleaved)
Lm=pack(L,False);Rm=pack(R,False)
inter=np.empty(len(Lm)*2,dtype=np.uint8);inter[0::2]=Lm;inter[1::2]=Rm
def ck(i,b): 
    c=i+struct.pack('>Q',len(b))+b
    return c+(b'\0' if len(b)&1 else b'')
prop=b'SND '+ck(b'FS  ',struct.pack('>I',fs))+ck(b'CHNL',struct.pack('>H',2)+b'SLFTSRGT')+ck(b'CMPR',b'DSD '+b'\x0enot compressed\x00')
body=b'DSD '+ck(b'FVER',struct.pack('>I',0x01050000))+ck(b'PROP',prop)+ck(b'DSD ',inter.tobytes())
open('t.dff','wb').write(b'FRM8'+struct.pack('>Q',len(body))+body)
np.save('L.npy',L)
print(n, len(data))
