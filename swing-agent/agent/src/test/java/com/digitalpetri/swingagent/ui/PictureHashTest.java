package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The picture's hash, held to a stated value, and its arithmetic to the JDK's. */
class PictureHashTest {

  // Clients compare pictures by this hash: the agent's must give the value stated for this picture.
  @Test
  void aPictureOfTwoByOneRedThenBlueHashesToItsStatedValue() {
    BufferedImage image = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
    image.setRGB(0, 0, 0xff0000);
    image.setRGB(1, 0, 0x0000ff);

    assertEquals(
        "d398231b075f702953c1676ae38693b3de3b257ad049c29a050543d35924d467", PictureHash.of(image));
  }

  // The hash is defined by the pixels and the size: the same pixels with another transparency hash
  // the same, and the same bytes in another shape do not.
  @Test
  void theHashIsOfThePixelsAndTheSizeAndOfNothingElseAnImageHolds() {
    // The same pixels with a transparency that is no part of what is compared.
    BufferedImage opaque = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
    BufferedImage withAlpha = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);

    opaque.setRGB(0, 0, 0xff0000);
    opaque.setRGB(1, 0, 0x0000ff);
    withAlpha.setRGB(0, 0, 0x80ff0000);
    withAlpha.setRGB(1, 0, 0x800000ff);

    assertEquals(PictureHash.of(opaque), PictureHash.of(withAlpha));

    // One by two holds the same bytes in the same order, and is another picture.
    BufferedImage upright = new BufferedImage(1, 2, BufferedImage.TYPE_INT_RGB);
    upright.setRGB(0, 0, 0xff0000);
    upright.setRGB(0, 1, 0x0000ff);

    assertFalse(PictureHash.of(opaque).equals(PictureHash.of(upright)));
  }

  // The agent hashes with code of its own; lengths around SHA-256's block are where padding goes
  // wrong.
  @Test
  void theArithmeticIsTheJdksForEveryLengthAroundABlock() throws Exception {
    assertEquals(
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        PictureHash.sha256("abc".getBytes(StandardCharsets.US_ASCII)));

    Random random = new Random(7);

    for (int length : new int[] {0, 1, 55, 56, 57, 63, 64, 65, 119, 120, 128, 1000, 196_700}) {
      byte[] bytes = new byte[length];
      random.nextBytes(bytes);

      String jdks = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));

      assertEquals(jdks, PictureHash.sha256(bytes), "of " + length + " bytes");
    }
  }
}
