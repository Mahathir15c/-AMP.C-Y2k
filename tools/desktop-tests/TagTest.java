import com.aura.player.Wav;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
public class TagTest {
  public static void main(String[] a) throws Exception {
    for (String f : a) {
      try (FileChannel r = FileChannel.open(Paths.get(f), StandardOpenOption.READ); FileChannel w = FileChannel.open(Paths.get(f), StandardOpenOption.WRITE)) {
        Map<String,String> m = new LinkedHashMap<>();
        m.put("INAM", "Ünïcode Títle – 日本語"); m.put("IPRD", "My Album"); m.put("IART", ""); m.put("ICRD", "2026"); m.put("ITRK","7");
        Wav.writeTags(r, w, m);
      }
      // second edit (shrinks), third edit (grows)
      for (String t : new String[]{"X", "A much longer title to grow the chunk past the previous size, odd len!"}) {
        try (FileChannel r = FileChannel.open(Paths.get(f), StandardOpenOption.READ); FileChannel w = FileChannel.open(Paths.get(f), StandardOpenOption.WRITE)) {
          Map<String,String> m = new LinkedHashMap<>(); m.put("INAM", t);
          Wav.writeTags(r, w, m);
        }
      }
      try (FileChannel r = FileChannel.open(Paths.get(f), StandardOpenOption.READ)) {
        Wav w = Wav.parse(r);
        System.out.println(f + " size=" + Files.size(Paths.get(f)) + " info=" + w.info + " frames=" + w.frames + " chunks=" + w.containerName());
      }
    }
  }
}
