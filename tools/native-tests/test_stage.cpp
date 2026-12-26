#include "aura_stage.h"
#include <cstdio>
#include <cstdlib>
using namespace aura;
static double rms(const std::vector<float>& v,int ch){double s=0;int n=v.size()/2;for(int i=0;i<n;i++){float x=v[2*i+ch];s+=x*x;}return std::sqrt(s/n);}
int main(){
  const int R=48000,N=R*2; int fails=0;
  StageDsp st; st.prepare(R);
  StageParams p; p.on=true; p.room=0.3f;
  float a[StageParams::FLOATS]; // build via struct directly
  st.set(p); st.refresh();
  // test 1: finite + bounded for noise
  std::vector<float> buf(N*2); srand(1);
  for(int i=0;i<N*2;i++) buf[i]=((rand()/(float)RAND_MAX)-0.5f)*0.6f;
  for(int b=0;b<N;b+=480) st.process(&buf[b*2],480);
  bool fin=true; float mx=0; for(float v:buf){ if(!(v==v)||std::fabs(v)>10) fin=false; mx=std::max(mx,std::fabs(v)); }
  printf("finite=%d peak=%.3f\n",fin,mx); if(!fin||mx>1.5f) fails++;
  // test 2: mono centre signal stays centred (L ~ R)
  st.resetState(); std::vector<float> m(N*2);
  for(int i=0;i<N;i++){float x=0.3f*std::sin(2*M_PI*1000.0*i/R); m[2*i]=x; m[2*i+1]=x;}
  p.room=0.f; st.set(p); st.refresh();
  for(int b=0;b<N;b+=480) st.process(&m[b*2],480);
  std::vector<float> tail(m.begin()+N,m.end());
  double rl=rms(tail,0), rr=rms(tail,1); printf("centre L=%.4f R=%.4f\n",rl,rr);
  if(std::fabs(rl-rr)>0.01*rl+1e-4) fails++;
  // test 3: moving the Vocal source hard right makes the right ear louder
  StageParams q=p; q.s[3].x=3.5f; q.s[3].z=0.5f;
  st.resetState(); st.set(q); st.refresh();
  for(int i=0;i<N;i++){float x=0.3f*std::sin(2*M_PI*1000.0*i/R); m[2*i]=x; m[2*i+1]=x;}
  for(int b=0;b<N;b+=480) st.process(&m[b*2],480);
  std::vector<float> t2(m.begin()+N,m.end()); rl=rms(t2,0); rr=rms(t2,1);
  printf("vocal right: L=%.4f R=%.4f\n",rl,rr); if(!(rr>rl*1.05)) fails++;
  // test 4: off = untouched
  StageParams off=p; off.on=false; st.set(off); st.refresh();
  std::vector<float> z(960,0.5f); auto z0=z; st.process(z.data(),480); if(z!=z0) fails++;
  // test 5: extreme params + rate 96k no NaN
  StageDsp s2; s2.prepare(96000); StageParams e=p; e.room=1;e.size=1;e.damp=0;e.s[0].gain=2;e.s[0].x=-4;e.s[0].z=-4; s2.set(e); s2.refresh();
  std::vector<float> w(96000*2); for(int i=0;i<96000*2;i++) w[i]=((rand()/(float)RAND_MAX)-0.5f);
  for(int b=0;b<96000;b+=512){int n=std::min(512,96000-b); s2.process(&w[b*2],n);} for(float v:w) if(!(v==v)||std::fabs(v)>20) {fails++;break;}
  printf(fails?"FAIL %d\n":"ALL OK\n",fails); return fails;
}
