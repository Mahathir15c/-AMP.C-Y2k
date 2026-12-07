import com.aura.player.Wav;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
public class WavTest {
  public static void main(String[] a) throws Exception {
    for (String f : a) {
      try (FileChannel fc = FileChannel.open(Paths.get(f), StandardOpenOption.READ)) {
        Wav w = Wav.parse(fc);
        System.out.println(f + " -> " + w.containerName() + " " + w.sampleFormat() + " " + w.rate + "Hz ch" + w.ch + " frames=" + w.frames + " info=" + w.info + " supported=" + w.supported() + " trunc=" + w.truncated);
        Wav.Reader r = new Wav.Reader(fc, w);
        float[] buf = new float[8192 * 2];
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f + ".raw")))) {
          int n; while ((n = r.read(buf, 8192, 2)) > 0) for (int i = 0; i < n * 2; i++) o.writeFloat(buf[i]);
        }
      }
    }
  }
}
