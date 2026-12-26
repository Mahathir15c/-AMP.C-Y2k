#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>
#include "aura_render.h"
int main(){ aura::Core c; c.configure(44100,2,aura::F32,200); c.setEof(true); c.setRunning(true,false);
 std::vector<float> a(4096); for(int k=0;k<20;k++){ for(size_t i=0;i<a.size();i++)a[i]=0.25f*std::sin(i*0.05f); auto b=a;
 for(size_t at=0;at<2048;){size_t w=c.writeFrames((const uint8_t*)(b.data()+at*2),std::min<size_t>(1024,2048-at));assert(w);assert(c.render(b.data()+at*2,(int)w)==(int)w);at+=w;}
 if(k>1)for(size_t i=0;i<a.size();i++)assert(a[i]==b[i]); } puts("ALL OFFLINE RENDER TESTS PASSED");}
