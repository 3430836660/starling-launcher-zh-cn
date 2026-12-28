package io.github.juanluci.starling;

import android.content.Context;
import android.util.Log;
import java.io.*;
import java.nio.channels.FileLock;
import java.util.zip.*;

/** Use the APK's verified, ARM64-only OpenJDK archive if this is a fresh install. */
public final class LocalJava implements Runnable {
  private static final String TAG = "StarlingLocalJava";
  private static final String HASH =
      "d3eb7afe2240c26728a1bb440502c5f18ac3883e932d202dd7f0c9bcbbce4c37";
  private final Context context;
  private LocalJava(Context c) {
    context = c;
  }
  public static void prepare(Context c) {
    new Thread(new LocalJava(c.getApplicationContext()), "StarlingLocalJava").start();
  }
  public void run() {
    try {
      File root = new File(context.getFilesDir(), "preparer");
      File target = new File(root, "jre25");
      File prepared = new File(root, ".bundled-java-installed");
      if (prepared.isFile() && !target.exists())
        return;
      if (target.exists()) {
        Log.i(TAG, "Keeping existing runtime");
        return;
      }
      if (!root.isDirectory() && !root.mkdirs())
        return;
      try (RandomAccessFile lock = new RandomAccessFile(new File(root, ".bundled-java.lock"), "rw");
          FileLock held = lock.getChannel().tryLock()) {
        if (held == null || target.exists())
          return;
        File tmp = new File(root, "bundled-jre25.tmp");
        clear(tmp);
        if (!tmp.mkdir())
          return;
        try {
          try (InputStream input = context.getAssets().open("jre25-arm64.zip")) {
            extract(input, tmp);
          }
          if (!target.exists() && tmp.renameTo(target)) {
            prepared.createNewFile();
            Log.i(TAG, "Installed verified bundled JRE25");
          }
        } finally {
          clear(tmp);
        }
      }
    } catch (Exception e) {
      Log.w(TAG, "Bundled Java unavailable, keeping the upstream download fallback", e);
    }
  }
  private static void clear(File dir) {
    if (!dir.exists())
      return;
    File[] files = dir.listFiles();
    if (files != null)
      for (File f : files) clear(f);
    dir.delete();
  }
  static void extract(InputStream input, File tmp) throws IOException {
    String base = tmp.getCanonicalPath() + File.separator;
    byte[] buffer = new byte[65536];
    int count = 0;
    try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(input, 65536))) {
      ZipEntry entry;
      while ((entry = zip.getNextEntry()) != null) {
        File f = new File(tmp, entry.getName());
        if (!f.getCanonicalPath().startsWith(base) || entry.isDirectory())
          throw new IOException("Invalid path");
        File parent = f.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs())
          throw new IOException("Cannot create Java directory");
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(f), 65536)) {
          int n;
          while ((n = zip.read(buffer)) != -1) out.write(buffer, 0, n);
        }
        zip.closeEntry();
        count++;
      }
    }
    if (count != 291 || !new File(tmp, "lib/modules").isFile()
        || !new File(tmp, "lib/server/libjvm.so").isFile())
      throw new IOException("Incomplete Java archive");
    try (FileOutputStream out = new FileOutputStream(new File(tmp, ".starling-runtime"))) {
      out.write(HASH.getBytes("US-ASCII"));
    }
  }
}
