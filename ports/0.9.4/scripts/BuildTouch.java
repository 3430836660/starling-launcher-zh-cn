import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * Build-time equivalent of Starling 0.9.3 bedrock_touch::{blank,stamp}.
 * Copyright The Sunrise contributors (https://github.com/sunrise-org/sunrise).
 * See licenses/SUNRISE.txt. Only the JDK runs this, never the phone.
 */
public final class BuildTouch {
  public static void main(String[] args) throws Exception {
    Path dir = Path.of(args[0]);
    var glyphs = Files.readAllLines(dir.resolve("glyphs.tsv"));
    for (boolean pressed : new boolean[] {false, true}) {
      String suffix = pressed ? "_pressed.png" : ".png";
      BufferedImage plate = ImageIO.read(dir.resolve("plate" + suffix).toFile());
      if (plate.getWidth() != 22 || plate.getHeight() != 22)
        throw new IllegalArgumentException("Unexpected plate size");
      int ink = pressed ? 0xffe6e6e6 : 0xff000000;
      for (int y = 2; y < 20; y++)
        for (int x = 3; x < 19; x++)
          if (plate.getRGB(x, y) == ink)
            plate.setRGB(x, y, 0xff808080);
      for (String glyph : glyphs) {
        String[] parts = glyph.split("\t", -1);
        String[] rows = parts[1].split("/", -1);
        int width = 0;
        for (String row : rows) width = Math.max(width, row.length());
        int left = 11 - (width + 1) / 2;
        int top = 10 - (rows.length + 1) / 2 + (pressed ? 1 : 0);
        BufferedImage out = new BufferedImage(22, 22, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, 22, 22, plate.getRGB(0, 0, 22, 22, null, 0, 22), 0, 22);
        for (int y = 0; y < rows.length; y++)
          for (int x = 0; x < rows[y].length(); x++)
            if (rows[y].charAt(x) == '#')
              out.setRGB(left + x, top + y, ink);
        if (!ImageIO.write(out, "png", dir.resolve(parts[0] + suffix).toFile()))
          throw new IllegalStateException("PNG encoder unavailable");
      }
    }
  }
}
