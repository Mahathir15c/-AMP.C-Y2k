import numpy as np
fs=2822400
L=np.load('L.npy')
def pk(bits): 
    b=bits.reshape(-1,8); return (b*(1<<np.arange(7,-1,-1))).sum(axis=1).astype(np.uint8)
Lm=pk(L)
for f in ['t.dsf','t.dff']:
    bits=np.fromfile(f+'.bits',dtype=np.uint8).reshape(-1,2)
    print(f,'bits identical L:',np.array_equal(bits[:,0],Lm),' len',len(bits),len(Lm))
    x=np.fromfile(f+'.raw',dtype='>f4').reshape(-1,2)
    fo=fs/16
    print(' pcm frames',len(x),'rate',fo)
    seg=x[2000:-2000,0].astype(np.float64)
    N=len(seg); w=np.blackman(N)
    X=np.abs(np.fft.rfft(seg*w))**2
    fr=np.fft.rfftfreq(N,1/fo)
    k=np.argmax(X[(fr>900)&(fr<1100)])+np.argmax(fr>900)
    amp=np.sqrt(2*np.sum(X[k-6:k+7])/np.sum(w**2)/N**0)  # rough
    sig=np.sum(X[k-6:k+7])
    noise=np.sum(X[(fr<20000)])-sig
    print(' tone Hz %.1f  SNR(0-20k) %.1f dB'%(fr[k],10*np.log10(sig/noise)))
    # amplitude via least squares
    t=np.arange(N)/fo
    A=np.vstack([np.sin(2*np.pi*fr[k]*t),np.cos(2*np.pi*fr[k]*t)]).T
    c=np.linalg.lstsq(A,seg,rcond=None)[0]
    print(' tone amplitude %.4f (expect %.4f)'%(np.hypot(*c),0.5*0.8912509))
    # ultrasonic: level near 60-88k vs
    print(' max |sample| %.3f'%np.abs(seg).max())
# DoP check: markers alternate and payload equals bits
d=np.fromfile('t.dsf.dop',dtype='>i4').reshape(-1,2)
u=(d[:,0]&0xffffff)
mk=(u>>16)&0xff
print('DoP markers alternate:',np.all(mk[0::2]==0x05) and np.all(mk[1::2]==0xFA))
pay=np.stack([(u>>8)&0xff,u&0xff],1).reshape(-1).astype(np.uint8)
print('DoP payload equals DSD bytes:',np.array_equal(pay,Lm[:len(pay)]))
print('signed ints in 24-bit range:',d.min()>=-8388608,d.max()<=8388607)
