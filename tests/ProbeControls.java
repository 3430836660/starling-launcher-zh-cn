package io.github.juanluci.starling;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.*;

/** Exercise the installed APK's repair path in a disposable directory on Android. */
public final class ProbeControls {
  static int run(ZipFile apk, File dir) throws Exception {
    try (InputStream input = apk.getInputStream(apk.getEntry("assets/prepare-kit.zip"))) {
      return ControlTextures.repair(dir, input);
    }
  }

  public static void main(String[] args) throws Exception {
    File dir = Files.createTempDirectory(new File(args[1]).toPath(), "controls-test-").toFile();
    try (ZipFile apk = new ZipFile(args[0])) {
      if (run(apk, dir) != 132)
        throw new IOException("Fresh installation incomplete");
      File sprites = new File(dir, "assets/starling/textures/gui/sprites/touch");
      File pressed = new File(sprites, "pause_pressed.png");
      File marker = new File(sprites, ".bedrock");
      byte[] original = Files.readAllBytes(pressed.toPath());
      byte[] stamp = Files.readAllBytes(marker.toPath());
      Files.delete(pressed.toPath());
      if (run(apk, dir) != 1 || !Arrays.equals(original, Files.readAllBytes(pressed.toPath())))
        throw new IOException("Missing sprite hidden behind existing marker");
      Files.write(marker.toPath(), new byte[] {1});
      Files.write(pressed.toPath(), new byte[original.length]);
      if (run(apk, dir) != 2 || !Arrays.equals(stamp, Files.readAllBytes(marker.toPath()))
          || !Arrays.equals(original, Files.readAllBytes(pressed.toPath())))
        throw new IOException("Sprite or marker not recovered");
      File root = new File(dir, "assets/minecraft/textures/gui/bedrock");
      File slider = new File(root, "ui/slider_button_default.png");
      byte[] data = Files.readAllBytes(slider.toPath());
      File other = new File(root, "controls/jump.png");
      long before = other.lastModified();
      File custom = new File(dir, "user-pack.png");
      Files.write(custom.toPath(), new byte[] {42});
      Files.delete(slider.toPath());
      if (run(apk, dir) != 1 || !Arrays.equals(data, Files.readAllBytes(slider.toPath())))
        throw new IOException("Missing slider not recovered");
      Files.write(slider.toPath(), new byte[data.length]);
      if (run(apk, dir) != 1 || !Arrays.equals(data, Files.readAllBytes(slider.toPath())))
        throw new IOException("Corrupt slider not recovered");
      if (run(apk, dir) != 0 || before != other.lastModified()
          || !Arrays.equals(Files.readAllBytes(custom.toPath()), new byte[] {42}))
        throw new IOException("Unexpected change");
      System.out.println("PASS: 132 files, sprite and marker recovery, missing slider, same-size corruption, no repeat writes, "
                         + "custom file unchanged");
    } finally {
      remove(dir);
    }
  }

  private static void remove(File file) throws IOException {
    File[] children = file.listFiles();
    if (children != null)
      for (File child : children) remove(child);
    Files.delete(file.toPath());
  }
}
