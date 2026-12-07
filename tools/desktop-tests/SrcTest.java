import com.aura.player.Dxd;
public class SrcTest {
  static double amp(float[] y, int n, int ch, int c, double f, double fs) { // single-bin DFT amplitude (skip transient)
    int s = Math.min(n/4, 4000); double re=0, im=0; int cnt=0;
    for (int i=s;i<n;i++){ double ph=2*Math.PI*f*i/fs; double v=y[i*ch+c]; re+=v*Math.cos(ph); im-=v*Math.sin(ph); cnt++; }
    return 2*Math.hypot(re,im)/cnt;
  }
  static void run(int rate, int k, double fin, double expectOutHz, String label) {
    int ch=2; int N=rate; // 1 second
    float[] x=new float[N*ch];
    for(int i=0;i<N;i++){ double v=0.5*Math.sin(2*Math.PI*fin*i/rate); x[i*ch]=(float)v; x[i*ch+1]=(float)(v*0.5); }
    Dxd.Chain c=new Dxd.Chain(rate,ch,k);
    int block=rate/25; block-=block%(1<<k);
    int outRate=rate>>k; float[] y=new float[(N>>k)*ch+64]; int no=0;
    float[] blk=new float[block*ch];
    for(int p=0;p+block<=N;p+=block){ System.arraycopy(x,p*ch,blk,0,block*ch); int n=c.process(blk,block); System.arraycopy(c.result(),0,y,no*ch,n*ch); no+=n; }
    double a=amp(y,no,ch,0,expectOutHz,outRate);
    System.out.printf("%-34s in %.0f Hz @%d -> out %d, frames %d (expected %d)  tone@%.0f Hz amplitude %.5f (in 0.5) = %.2f dB%n", label, fin, rate, outRate, no, N>>k, expectOutHz, a, 20*Math.log10(a/0.5));
  }
  public static void main(String[] a){
    run(352800,1,1000,1000,"DXD 352.8k->176.4k passband 1k");
    run(352800,1,20000,20000,"DXD passband 20k");
    run(352800,1,40000,40000,"DXD passband edge 40k");
    run(352800,1,150000,176400-150000,"DXD alias: 150k folds to 26.4k");
    run(352800,1,140000,176400-140000,"DXD alias: 140k folds to 36.4k");
    run(384000,1,1000,1000,"384k->192k 1k");
    run(384000,1,170000,192000-170000,"384k alias: 170k folds to 22k");
    run(705600,2,1000,1000,"705.6k->176.4k (4:1) 1k");
    run(705600,2,330000,176400-(330000%176400>88200?176400-330000%176400:330000%176400)+0,"705.6k alias 330k (informative)");
    run(1536000,3,1000,1000,"1.536M->192k (8:1) 1k");
    run(1536000,3,30000,30000,"1.536M->192k 30k");
    run(1536000,3,500000,0,"1.536M alias 500k (expect none at 1k)");
  }
}
