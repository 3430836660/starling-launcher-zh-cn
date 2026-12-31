package io.github.juanluci.starling;

import android.content.Context;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Restore only the two upstream default atlases. Player resource packs live elsewhere. */
public final class ControlTextures {
  static final String TAG = "StarlingControls";
  static final String STAGE = ".local/sunrise-client/26.3/";
  private static final String OVERLAY = "assets/minecraft/textures/gui/bedrock/";
  private static final String TOUCH = "assets/starling/textures/gui/sprites/touch/";
  private static final String MARKER = TOUCH + ".bedrock";
  private static final Pattern NAME =
      Pattern.compile(OVERLAY + "((ui/|controls/)?[a-z0-9_-]+\\.png|LICENSE\\.md)|" + TOUCH
          + "[a-z0-9_]+\\.png|assets/starling/bedrock-touch-LICENSE\\.md");

  private ControlTextures() {}

  public static void restore(Context context) {
    try {
      restoreAt(context, new File(context.getFilesDir(), "resources"));
    } catch (Exception e) {
      Log.w(TAG, "Original downloader remains available", e);
    }
  }

  static void restoreAt(Context context, File resources) throws IOException {
    if (!new File(resources, "sunrise-resources.json").isFile())
      return;
    try (InputStream kit = context.getAssets().open("prepare-kit.zip")) {
      int repaired = repair(resources, kit);
      Log.i(TAG, "Verified both control sets, repaired " + repaired + " files");
    }
  }

  static int repair(File resources, InputStream kit) throws IOException {
    File base = resources.getCanonicalFile();
    if (!resources.getAbsoluteFile().equals(base))
      throw new IOException("Unexpected resource link");
    Set<String> seen = new HashSet<>();
    int repaired = 0;
    byte[] buffer = new byte[8192];
    try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(kit))) {
      ZipEntry entry;
      while ((entry = zip.getNextEntry()) != null && entry.getName().startsWith(STAGE)) {
        String name = entry.getName().substring(STAGE.length());
        boolean marker = MARKER.equals(name);
        if ((marker ? seen.size() != 131 : !NAME.matcher(name).matches()) || !seen.add(name))
          throw new IOException("Unexpected control entry: " + name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int n;
        while ((n = zip.read(buffer)) != -1) {
          if (out.size() + n > 1024 * 1024)
            throw new IOException("Oversized control file");
          out.write(buffer, 0, n);
        }
        zip.closeEntry();
        if (install(base, name, out.toByteArray()))
          repaired++;
        if (marker)
          return repaired;
      }
    }
    throw new IOException("Incomplete control kit");
  }

  private static boolean install(File base, String name, byte[] data) throws IOException {
    File file = new File(base, name);
    if (!file.getAbsoluteFile().equals(file.getCanonicalFile()) || !base.isDirectory())
      throw new IOException("Invalid control path: " + name);
    Path target = file.toPath();
    if (file.isFile() && file.length() == data.length
        && Arrays.equals(Files.readAllBytes(target), data))
      return false;
    Files.createDirectories(target.getParent());
    Path tmp = Files.createTempFile(target.getParent(), ".control-", ".tmp");
    try {
      Files.write(tmp, data);
      Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      return true;
    } finally {
      Files.deleteIfExists(tmp);
    }
  }
}
