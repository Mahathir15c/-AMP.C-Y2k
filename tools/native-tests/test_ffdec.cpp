#include "ff_decoder.h"
#include <fcntl.h>
#include <unistd.h>
#include <cmath>
#include <cstdlib>
static int fails=0;
int main(int argc,char**argv){
  const double want[6]={300,400,500,60,700,800};
  for(int a=1;a<argc;a++){
    ampcff::Decoder d; int fd=open(argv[a],O_RDONLY);
    if(!d.open(nullptr,fd)){printf("FAIL %s %s\n",argv[a],d.error.c_str());fails++;continue;}
    std::vector<float> all,b(1000*d.channels); int n; while((n=d.read(b.data(),1000))>0) all.insert(all.end(),b.begin(),b.begin()+n*d.channels);
    int frames=all.size()/d.channels;
    printf("%s: %s %d Hz %d ch mask 0x%x frames %d dur %ld atmos %d | Hz:",argv[a],d.codec.c_str(),d.rate,d.channels,d.mask,frames,(long)d.durationMs,d.atmos);
    for(int c=0;c<d.channels;c++){int z=0;for(int i=d.rate/2+1;i<d.rate*5/2;i++) if(all[(i-1)*d.channels+c]<0 && all[i*d.channels+c]>=0) z++; double hz=z/2.0; printf(" %.0f",hz); if(d.channels==6&&std::fabs(hz-want[c])>3) fails++;}
    bool s=d.seek(2000); int m=0; while((n=d.read(b.data(),1000))>0) m+=n;
    printf(" | after seek(2s): %d ok=%d\n",m,s);
    if(d.channels!=6||frames<140000||!s||m<30000||m>70000) fails++;
    close(fd);
  }
  printf(fails?"%d FFDEC TESTS FAILED\n":"ALL FFDEC TESTS PASSED\n",fails); return fails!=0;
}
