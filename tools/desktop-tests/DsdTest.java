import com.aura.player.Dsd;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
public class DsdTest {
  public static void main(String[] a) throws Exception {
    for (String f : a) {
      try (FileChannel fc = FileChannel.open(Paths.get(f), StandardOpenOption.READ)) {
        Dsd d = Dsd.parse(fc);
        System.out.println(f + " -> " + d.describe() + " bytes/ch=" + d.bytes + " ms=" + d.durationMs() + " title=" + d.title + " artist=" + d.artist + " supported=" + d.supported());
        Dsd.Reader r = new Dsd.Reader(fc, d);
        Dsd.Dec dec = new Dsd.Dec(d.rate, 2);
        int fr = 7056, n = fr * 2;
        byte[][] in = new byte[2][n];
        float[] out = new float[fr * 2];
        int[] dop = new int[fr * 2];
        int phase = 0; int got;
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f + ".raw")));
             DataOutputStream dp = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f + ".dop")));
             DataOutputStream bb = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f + ".bits")))) {
          while ((got = r.read(in, n)) > 0) {
            int even = got - (got % 2);
            for (int i = 0; i < even; i++) { bb.writeByte(in[0][i]); bb.writeByte(in[1][i]); }
            int k = dec.process(in, even, out);
            for (int i = 0; i < k * 2; i++) o.writeFloat(out[i]);
            phase = Dsd.dop(in, even, 2, dop, phase);
            for (int i = 0; i < (even / 2) * 2; i++) dp.writeInt(dop[i]);
          }
        }
        r.seek(1000); byte[][] t = new byte[2][8]; r.read(t, 8);
        System.out.println("after seek(1000) pos=" + r.position() + " first byte L=" + (t[0][0] & 0xff));
      }
    }
  }
}
