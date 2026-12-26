#include <cassert>
#include <cstdio>
#include "aura_usb_core.h"
int main(){ aura::uac::PcmRing r(8,24000); std::vector<uint8_t> in(4096*9),out(4096);
 for(int k=0;k<200;k++){for(size_t i=0;i<in.size();i++)in[i]=(uint8_t)(i*7+k); size_t n=r.write(in.data(),1000+k*13%3000);assert(n); while(r.bufferedFrames()>=64){r.read(out.data(),64);} if(k==100)r.flush();}
 uint8_t a[16]={1,2,3,4,5,6,7,8},b[32];r.flush();r.write(a,8);assert(r.read(b,4)==1&&b[0]==1&&b[7]==8&&b[8]==0&&b[31]==0);
 assert(r.checks()>10&&r.fails()==0);printf("ring OK %llu blocks\n",(unsigned long long)r.checks());}
