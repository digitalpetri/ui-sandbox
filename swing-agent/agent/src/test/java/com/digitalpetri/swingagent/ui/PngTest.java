package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** The agent's own PNG encoder, checked against the JDK's decoder. Only the tests use ImageIO. */
class PngTest {

  // PNG image data over one chunk's size must be split across several IDAT chunks that a decoder
  // joins.
  @Test
  void imageDataLargerThanOneChunkIsSplitAcrossSeveral() throws IOException {
    // Noise does not compress, so this is ~360 kilobytes of image data in chunks of 64 kilobytes.
    BufferedImage image = noise(400, 300, 2);

    byte[] png = Png.encode(image);

    assertTrue(
        count(png, "IDAT") >= 5, "expected several IDAT chunks, found " + count(png, "IDAT"));
    assertSamePixels(image, ImageIO.read(new ByteArrayInputStream(png)));
  }

  // A picture is painted a band at a time to bound memory; the bands must make the same image as
  // one would.
  @Test
  void anImageGivenABandAtATimeIsTheSameImage() throws Exception {
    BufferedImage image = noise(211, 97, 4);

    byte[] whole = Png.encode(image);

    // Bands of thirteen rows, the last one shorter, each copied into one small image that is used
    // again.
    BufferedImage band = new BufferedImage(211, 13, BufferedImage.TYPE_INT_RGB);

    try (Png.Encoder encoder = new Png.Encoder(211, 97, Integer.MAX_VALUE, Png.Effort.BETTER)) {
      for (int top = 0; top < 97; top += 13) {
        int rows = Math.min(13, 97 - top);

        band.setRGB(0, 0, 211, rows, image.getRGB(0, top, 211, rows, null, 0, 211), 0, 211);
        encoder.write(band, rows);
      }

      assertArrayEquals(whole, encoder.finish().toByteArray());
    }
  }

  // Encoding with the event thread held took up to a second; with the least effort the image must
  // still be the same.
  @Test
  void withTheLeastEffortTheImageIsTheSameAndItsBytesAreMore() throws Exception {
    // Pixels that compress, but not for nothing: each is one of two colours at random.
    BufferedImage image = new BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(11);

    for (int y = 0; y < 400; y++) {
      for (int x = 0; x < 600; x++) {
        image.setRGB(x, y, random.nextBoolean() ? 0x2B2B2B : 0);
      }
    }

    byte[] better = Png.encode(image, Png.Effort.BETTER);
    byte[] fast = Png.encode(image, Png.Effort.FAST);

    assertArrayEquals(
        better,
        Png.encode(image),
        "the usual effort is the one that is used unless another is asked for");

    assertSamePixels(image, ImageIO.read(new ByteArrayInputStream(better)));
    assertSamePixels(image, ImageIO.read(new ByteArrayInputStream(fast)));

    // Less work, more bytes, and never more than the image is when nothing of it compresses.
    assertTrue(
        fast.length > better.length * 12 / 10,
        "fast: " + fast.length + ", better: " + better.length);
    assertTrue(fast.length <= Png.largestSize(600, 400));
  }

  // A picture's bytes are bounded as well as its pixels: the encoder stops at the bound and says
  // how far it got.
  @Test
  void itRefusesToBecomeLargerThanItMay() throws Exception {
    BufferedImage image = noise(400, 300, 5);
    int size = Png.encode(image).length;

    // Just enough, and one byte too few.
    try (Png.Encoder fits = new Png.Encoder(400, 300, size, Png.Effort.BETTER)) {
      fits.write(image, 300);

      assertEquals(size, fits.finish().length());
    }

    try (Png.Encoder tooSmall = new Png.Encoder(400, 300, size - 1, Png.Effort.BETTER)) {
      assertThrows(
          Png.TooLarge.class,
          () -> {
            tooSmall.write(image, 300);
            tooSmall.finish();
          });
    }

    // Far too few: it stops partway, and says how far it got.
    try (Png.Encoder stopped = new Png.Encoder(400, 300, size / 3, Png.Effort.BETTER)) {
      assertThrows(Png.TooLarge.class, () -> stopped.write(image, 300));

      assertTrue(
          stopped.rowsWritten() > 50 && stopped.rowsWritten() < 150,
          "rows: " + stopped.rowsWritten());
    }
  }

  // A picture is refused by the size worked out ahead for noise, which must never come out below
  // the real one.
  @Test
  void noImageIsLargerThanTheSizeWorkedOutForPixelsThatDoNotCompress() {
    // Noise is the worst there is, and the arithmetic must not come out below it for any size.
    int largeActual = 0;

    for (int[] size :
        new int[][] {{1, 1}, {1, 700}, {700, 1}, {37, 23}, {400, 300}, {21845, 3}, {3, 21846}}) {
      int actual = Png.encode(noise(size[0], size[1], 6)).length;

      if (size[0] == 400 && size[1] == 300) {
        largeActual = actual;
      }

      assertTrue(
          actual <= Png.largestSize(size[0], size[1]),
          size[0]
              + " by "
              + size[1]
              + " is "
              + actual
              + " bytes, and the most was said to be "
              + Png.largestSize(size[0], size[1]));
    }

    // And it is close: the arithmetic is no wild overestimate that would refuse what fits.
    assertTrue(Png.largestSize(400, 300) < largeActual * 101L / 100);
  }

  private static BufferedImage noise(int width, int height, long seed) {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Random random = new Random(seed);

    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        image.setRGB(x, y, random.nextInt(0x1000000));
      }
    }

    return image;
  }

  private static void assertSamePixels(BufferedImage expected, BufferedImage actual) {
    assertEquals(expected.getWidth(), actual.getWidth());
    assertEquals(expected.getHeight(), actual.getHeight());

    for (int y = 0; y < expected.getHeight(); y++) {
      for (int x = 0; x < expected.getWidth(); x++) {
        assertEquals(expected.getRGB(x, y), actual.getRGB(x, y), "pixel " + x + "," + y);
      }
    }
  }

  private static int count(byte[] png, String chunkType) {
    byte[] type = chunkType.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    int count = 0;

    for (int i = 0; i + 4 <= png.length; i++) {
      if (png[i] == type[0]
          && png[i + 1] == type[1]
          && png[i + 2] == type[2]
          && png[i + 3] == type[3]) {
        count++;
      }
    }

    return count;
  }
}
