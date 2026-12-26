#include "aura_reverb.h"
#include "aura_eight.h"
#include <chrono>
#include <cstdio>
#include <cstdlib>
using namespace aura;
static double rmsRange(const std::vector<float>& v,int ch,int a,int b){double s=0;for(int i=a;i<b;i++){float x=v[2*i+ch];s+=x*x;}return std::sqrt(s/std::max(1,b-a));}
int main(){
  int fails=0;
  // ---- reverb: impulse response decay time follows the decay parameter ----
  for(int rate: {44100,96000,192000,352800}){
    ReverbDsp rv; rv.prepare(rate); ReverbParams p; p.on=true; p.mix=1.f; p.decay=2.0f; p.size=1.f; p.damp=0.3f; p.lowRt=1.f; p.early=0.3f; p.preMs=10; rv.set(p); rv.refresh();
    int N=rate*6; std::vector<float> b((size_t)N*2,0.f); b[0]=1.f; b[1]=1.f;
    for(int i=0;i<N;i+=512){int n=std::min(512,N-i); rv.process(&b[(size_t)i*2],n);}
    bool fin=true; for(float v:b) if(!(v==v)||std::fabs(v)>4) fin=false;
    // energy per 100ms block
    auto blk=[&](double t0){int a=(int)(t0*rate),c=(int)((t0+0.1)*rate); double e=0; for(int i=a;i<c;i++) e+=b[2*i]*b[2*i]+b[2*i+1]*b[2*i+1]; return 10*std::log10(e/(c-a)+1e-30);};
    double e0=blk(0.3), e1=blk(1.3), e2=blk(2.3);
    double rt=60.0/ ((e0-e2)/2.0);   // seconds for 60 dB from the slope between 0.3 s and 2.3 s
    printf("rate %d finite=%d slope RT60~%.2fs (e0=%.1f e1=%.1f e2=%.1f)\\n",rate,fin,rt,e0,e1,e2);
    if(!fin||rt<1.2||rt>3.2) fails++;
  }
  // ---- reverb: off = untouched, switching on/off does not blow up ----
  { ReverbDsp rv; rv.prepare(48000); ReverbParams p; p.on=false; rv.set(p); rv.refresh(); std::vector<float> z(960,0.5f), z0=z; rv.process(z.data(),480); if(z!=z0) {fails++; printf("reverb off modified audio\\n");} }
  // ---- reverb CPU at 192 kHz ----
  { ReverbDsp rv; rv.prepare(192000); ReverbParams p; p.on=true; rv.set(p); rv.refresh(); std::vector<float> b(192000*2); for(auto&v:b) v=((rand()/(float)RAND_MAX)-0.5f)*0.3f;
    auto t0=std::chrono::steady_clock::now(); for(int i=0;i<192000;i+=1024){int n=std::min(1024,192000-i); rv.process(&b[(size_t)i*2],n);} double s=std::chrono::duration<double>(std::chrono::steady_clock::now()-t0).count();
    printf("reverb 1 s of 192 kHz audio took %.1f ms\\n",s*1000); if(s>0.5) fails++; }
  // ---- 8D: circle orbit moves left/right over time, bass stays centred, amount 0 = dry ----
  for(int rate: {48000,192000}){
    EightDsp e; e.prepare(rate); EightParams p; p.on=true; p.mode=0; p.period=8.f; p.spread=0.f; p.bassKeep=0.f; e.set(p); e.refresh();
    int N=rate*8; std::vector<float> b((size_t)N*2); for(int i=0;i<N;i++){float x=0.3f*std::sin(2*M_PI*1000.0*i/rate); b[2*i]=x; b[2*i+1]=x;}
    for(int i=0;i<N;i+=480){int n=std::min(480,N-i); e.process(&b[(size_t)i*2],n);}
    int q=rate*2; // quarter turn = 2 s : source passes right at t~2s, left at ~6s
    double l1=rmsRange(b,0,q-rate/4,q+rate/4), r1=rmsRange(b,1,q-rate/4,q+rate/4), l3=rmsRange(b,0,3*q-rate/4,3*q+rate/4), r3=rmsRange(b,1,3*q-rate/4,3*q+rate/4);
    printf("8D rate %d  t=2s L=%.3f R=%.3f   t=6s L=%.3f R=%.3f\\n",rate,l1,r1,l3,r3);
    if(!(r1>l1*1.15 && l3>r3*1.15)) fails++;
    bool fin=true; for(float v:b) if(!(v==v)||std::fabs(v)>3) fin=false; if(!fin) fails++;
  }
  { EightDsp e; e.prepare(48000); EightParams p; p.on=true; p.amount=0.f; e.set(p); e.refresh(); std::vector<float> z(9600), z0; for(auto&v:z) v=((rand()/(float)RAND_MAX)-0.5f); z0=z; for(int i=0;i<4800;i+=480) e.process(&z[(size_t)i*2],480); for(size_t i=0;i<z.size();i++) if(std::fabs(z[i]-z0[i])>1e-6f){fails++;printf("amount 0 changed audio\\n");break;} }
  { EightDsp e; e.prepare(48000); EightParams p; p.on=true; p.bassKeep=1.f; p.spread=0.f; e.set(p); e.refresh(); int N=48000*4; std::vector<float> b((size_t)N*2); for(int i=0;i<N;i++){float x=0.3f*std::sin(2*M_PI*50.0*i/48000); b[2*i]=x; b[2*i+1]=x;}
    for(int i=0;i<N;i+=480) e.process(&b[(size_t)i*2],480); double l=rmsRange(b,0,48000,N), r=rmsRange(b,1,48000,N); printf("8D bass L=%.3f R=%.3f\\n",l,r); if(std::fabs(l-r)>0.05*l) fails++; }
  for(int mode=0;mode<5;mode++){ EightDsp e; e.prepare(96000); EightParams p; p.on=true; p.mode=mode; p.period=1.f; p.radius=0.5f; p.elev=60; e.set(p); e.refresh(); std::vector<float> b(96000*2*2); for(auto&v:b) v=((rand()/(float)RAND_MAX)-0.5f); for(int i=0;i<96000*2;i+=777){int n=std::min(777,96000*2-i); e.process(&b[(size_t)i*2],n);} for(float v:b) if(!(v==v)||std::fabs(v)>6){fails++;printf("mode %d bad\\n",mode);break;} }
  printf(fails?"FAIL %d\\n":"ALL OK\\n",fails); return fails;
}
