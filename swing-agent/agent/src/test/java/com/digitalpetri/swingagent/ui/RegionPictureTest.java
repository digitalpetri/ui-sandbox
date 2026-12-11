package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Canvas;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A picture of a part of a component, painted by the component itself: what a caller keeps to hold
 * a later action to what the component showed. Its pixels are the whole picture's, and it is
 * refused where it could not be kept.
 */
class RegionPictureTest {

  /**
   * A component that paints a different colour at every point, so that a part of it is known by its
   * pixels.
   */
  private static final class Gradient extends JComponent {

    private static final long serialVersionUID = 1L;

    Gradient() {
      setPreferredSize(new Dimension(200, 120));
    }

    @Override
    protected void paintComponent(Graphics g) {
      for (int y = 0; y < getHeight(); y++) {
        for (int x = 0; x < getWidth(); x++) {
          g.setColor(new Color(x % 256, y % 256, (x * 7 + y * 13) % 256));
          g.fillRect(x, y, 1, 1);
        }
      }
    }
  }

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Editor",
        content -> {
          Gradient painted = new Gradient();
          painted.setName("canvas");

          JPasswordField password = new JPasswordField("hunter2", 8);
          password.setName("password");

          // A component the operating system draws, beside one that paints, in one panel.
          Canvas drawnElsewhere = new Canvas();
          drawnElsewhere.setName("native");
          drawnElsewhere.setPreferredSize(new Dimension(60, 40));

          JPanel plain = new JPanel();
          plain.setName("plain");
          plain.setPreferredSize(new Dimension(60, 40));

          JPanel mixed = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
          mixed.setName("mixed");
          mixed.add(plain);
          mixed.add(drawnElsewhere);

          JPanel secrets = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
          secrets.setName("secrets");

          JPanel beside = new JPanel();
          beside.setPreferredSize(new Dimension(60, 20));

          secrets.add(beside);
          secrets.add(password);

          content.setLayout(new FlowLayout());
          content.add(painted);
          content.add(mixed);
          content.add(secrets);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A caller compares a region painted later with one it kept: both must be the same pixels.
  @Test
  void aRegionsPixelsAreThoseOfTheSameRegionCutFromThePictureOfTheWholeComponent()
      throws Exception {
    Map<String, Object> canvas = map("name", "canvas");

    BufferedImage whole = decode(driver.screenshot(arguments("query", canvas)));

    Screenshot part =
        driver.screenshot(arguments("query", canvas, "region", List.of(30, 20, 64, 48)));
    BufferedImage region = decode(part);

    assertEquals(64, region.getWidth());
    assertEquals(48, region.getHeight());
    assertEquals(List.of(30, 20, 64, 48), part.description().get("region"));
    assertEquals("component", part.description().get("method"));

    for (int y = 0; y < 48; y++) {
      for (int x = 0; x < 64; x++) {
        assertEquals(whole.getRGB(30 + x, 20 + y), region.getRGB(x, y), "at " + x + "," + y);
      }
    }
  }

  // What lies outside the component is not painted and not made up, so two pictures compare only
  // what is there.
  @Test
  void aRegionIsCutToTheComponentAndTheAnswerSaysWhatWasPainted() throws Exception {
    Map<String, Object> canvas = map("name", "canvas");

    // Around a point near the corner: what lies outside the component is not painted, and not made
    // up.
    Screenshot part =
        driver.screenshot(arguments("query", canvas, "region", List.of(170, 100, 64, 48)));

    assertEquals(List.of(170, 100, 30, 20), part.description().get("region"));
    assertEquals(30, decode(part).getWidth());
    assertEquals(20, decode(part).getHeight());

    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.screenshot(arguments("query", canvas, "region", List.of(200, 0, 10, 10))));
  }

  // A native peer paints nothing into an image: its blank patch would match itself whatever the
  // screen shows.
  @Test
  void aComponentThatDoesNotPaintItselfIntoAnImageIsRefusedAndNeverAnsweredWithABlankPicture()
      throws Exception {
    List<Integer> all = List.of(0, 0, 60, 40);

    Map<?, ?> itself =
        assertFails(
            Code.UNSUPPORTED,
            () -> driver.screenshot(arguments("query", map("name", "native"), "region", all)));

    assertEquals("region", itself.get("about"));
    assertEquals("native_peer", itself.get("why"));

    // Inside the region of something that does paint, it is a blank patch all the same.
    Map<?, ?> inside =
        assertFails(
            Code.UNSUPPORTED,
            () ->
                driver.screenshot(
                    arguments("query", map("name", "mixed"), "region", List.of(40, 0, 60, 40))));

    assertEquals("native_peer", inside.get("why"));

    // Beside it, the part that paints is painted.
    Screenshot beside =
        driver.screenshot(
            arguments("query", map("name", "mixed"), "region", List.of(0, 0, 60, 40)));

    assertEquals(List.of(0, 0, 60, 40), beside.description().get("region"));
  }

  // A picture a caller keeps never holds a secret: one over a masked component would hold what the
  // mask keeps back.
  @Test
  void aMaskedComponentOrOneInsideTheRegionIsRefused() throws Exception {
    Map<?, ?> itself =
        assertFails(
            Code.UNSUPPORTED,
            () ->
                driver.screenshot(
                    arguments("query", map("name", "password"), "region", List.of(0, 0, 20, 10))));

    assertEquals("region", itself.get("about"));
    assertEquals("masked", itself.get("why"));

    // A picture of what holds it, over the part where it is, would hold what the mask keeps back as
    // well.
    Map<?, ?> inside =
        assertFails(
            Code.UNSUPPORTED,
            () ->
                driver.screenshot(
                    arguments("query", map("name", "secrets"), "region", List.of(50, 0, 40, 20))));

    assertEquals("masked", inside.get("why"));

    // The part of it that holds nothing masked is a picture like any other.
    Screenshot beside =
        driver.screenshot(
            arguments("query", map("name", "secrets"), "region", List.of(0, 0, 60, 20)));

    assertEquals(List.of(0, 0, 60, 20), beside.description().get("region"));
  }

  // A caller holds a later drop to this hash, and needs to know the picture is of the component it
  // counted.
  @Test
  void aPictureIsHeldToTheNumberOfComponentsItsCallerCountedAndARegionSaysItsHash()
      throws Exception {
    Map<String, Object> canvas = map("name", "canvas");

    Screenshot part =
        driver.screenshot(
            arguments("query", canvas, "matches", 1, "region", List.of(30, 20, 16, 8)));

    assertEquals(1, part.description().get("matchCount"));

    // The hash is of the picture's size and its pixels: worked out here by the JDK.
    BufferedImage region = decode(part);
    MessageDigest sha256 = MessageDigest.getInstance("SHA-256");

    sha256.update("16x8:".getBytes(StandardCharsets.US_ASCII));

    for (int y = 0; y < 8; y++) {
      for (int x = 0; x < 16; x++) {
        int rgb = region.getRGB(x, y);

        sha256.update(new byte[] {(byte) (rgb >> 16), (byte) (rgb >> 8), (byte) rgb});
      }
    }

    assertEquals(HexFormat.of().formatHex(sha256.digest()), part.description().get("hash"));

    // With another number the picture may be of another component, and none is taken.
    Map<?, ?> another =
        assertFails(
            Code.AMBIGUOUS, () -> driver.screenshot(arguments("query", canvas, "matches", 2)));

    assertEquals(1, another.get("matchCount"));
    assertEquals(2, another.get("expected"));
    assertEquals("target", another.get("part"));

    // A count goes with a query: the whole display is no component to count.
    assertFails(Code.INVALID_ARGUMENT, () -> driver.screenshot(arguments("matches", 1)));
  }

  private static BufferedImage decode(Screenshot screenshot) throws IOException {
    return ImageIO.read(new ByteArrayInputStream(screenshot.png().toByteArray()));
  }
}
