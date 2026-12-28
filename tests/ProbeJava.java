package io.github.juanluci.starling;
import java.io.*;
import java.util.zip.*;
public final class ProbeJava {
  public static void main(String[] args) throws Exception {
    File dir = new File(args[1]);
    if (!dir.mkdir())
      throw new IOException("Expected a fresh test folder");
    try (ZipFile apk = new ZipFile(args[0])) {
      LocalJava.extract(apk.getInputStream(apk.getEntry("assets/jre25-arm64.zip")), dir);
      int count = 0;
      try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(
               apk.getInputStream(apk.getEntry("assets/jre25-arm64.zip"))))) {
        byte[] buf = new byte[65536];
        ZipEntry e;
        while ((e = zip.getNextEntry()) != null) {
          zip.closeEntry();
          CRC32 crc = new CRC32();
          try (InputStream in = new FileInputStream(new File(dir, e.getName()))) {
            int n;
            while ((n = in.read(buf)) != -1) crc.update(buf, 0, n);
          }
          if (crc.getValue() != e.getCrc())
            throw new IOException("CRC mismatch");
          count++;
        }
      }
      System.out.println("Verified runtime files: " + count);
      try (BufferedReader r =
               new BufferedReader(new FileReader(new File(dir, ".starling-runtime")))) {
        System.out.println("Runtime marker: " + r.readLine());
      }
    } finally {
      remove(dir);
    }
  }
  private static void remove(File f) throws IOException {
    File[] entries = f.listFiles();
    if (entries != null)
      for (File c : entries) remove(c);
    if (!f.delete())
      throw new IOException("Test cleanup failed");
  }
}
