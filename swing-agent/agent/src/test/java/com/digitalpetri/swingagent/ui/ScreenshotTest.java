package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Timer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What {@code screenshot} returns, and what it refuses so that one call can't exhaust the
 * application.
 */
class ScreenshotTest {

  private Stage stage;
  private SwingDriver driver;

  @BeforeEach
  void openStage() {
    stage = Stage.open();
    driver = stage.driver();

    stage.window(
        "Sample",
        content -> {
          JPanel swatches = new JPanel(null);
          swatches.setName("swatches");
          swatches.setBounds(10, 10, 300, 80);

          swatches.add(swatch(Color.RED, 0, 0, 70, 64));
          swatches.add(swatch(Color.BLUE, 100, 0, 90, 70));

          // What a long table is to its scroll pane: far more pixels than any screen has.
          JPanel tall = new JPanel();
          tall.setName("tall");
          tall.setPreferredSize(new Dimension(882, 1_600_000));

          JScrollPane scrolled = new JScrollPane(tall);
          scrolled.setBounds(10, 100, 400, 300);

          content.setLayout(null);
          content.add(swatches);
          content.add(scrolled);
        });
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A screenshot is bounded at 32 million pixels, so that one call can't exhaust the application's
  // heap.
  @Test
  void anImageOfMoreThan32MillionPixelsIsRefusedAndTheMessageNamesAScaleThatFits()
      throws Exception {
    Map<String, Object> tall = map("name", "tall");

    Map<?, ?> error =
        assertFails(Code.INVALID_ARGUMENT, () -> driver.screenshot(arguments("query", tall)));

    String message = String.valueOf(error.get("message"));

    assertTrue(message.contains("882 by 1600000"), message);
    assertEquals(882L * 1_600_000, error.get("pixels"));

    Matcher fitting = Pattern.compile("A scale of (0\\.\\d+) or less would fit").matcher(message);

    assertTrue(fitting.find(), message);

    // The scale it names does fit, and a little more does not.
    double scale = Double.parseDouble(fitting.group(1));

    Screenshot fits = driver.screenshot(arguments("query", tall, "scale", scale));

    assertTrue(
        (int) fits.description().get("width") * (long) (int) fits.description().get("height")
            <= Bounds.IMAGE_MAX_PIXELS);

    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.screenshot(arguments("query", tall, "scale", scale + 0.02)));
  }

  // A refusal named a scale that drew the same refusal again: it had been rounded down, then each
  // side up.
  @Test
  void aScaleARefusalNamesIsOneThatIsAcceptedAndTheLargestThatIs() throws ToolException {
    List<int[]> sizes = new ArrayList<>();

    // Two that were told 0.50 and 0.87, and each drew the same refusal again: the scale had been
    // worked out and rounded down, and then each side was rounded up.
    sizes.add(new int[] {11313, 11313});
    sizes.add(new int[] {264, 160_000});

    // Few enough pixels, and too wide for even one row of it to be held at once.
    sizes.add(new int[] {6_000_000, 2});

    // Squares, whose sides tip over together, and sizes of every shape.
    for (int side = 5657; side < 120_000; side += 1_140) {
      sizes.add(new int[] {side, side});
    }

    SplittableRandom random = new SplittableRandom(3);

    for (int i = 0; i < 200; i++) {
      sizes.add(new int[] {random.nextInt(1, 200_000), random.nextInt(1, 200_000)});
    }

    // Strips a few pixels across and millions long, either way up. Their short side is one pixel
    // over many
    // hundredths of scale, which is where a scale worked out by arithmetic was not the largest.
    for (int i = 0; i < 150; i++) {
      int across = random.nextInt(1, 40);
      int along = random.nextInt(1_000_000, 400_000_000);

      sizes.add(i % 2 == 0 ? new int[] {across, along} : new int[] {along, across});
    }

    Pattern named = Pattern.compile("A scale of (\\d\\.\\d\\d) or less would fit");

    int refused = 0;
    int withNoScale = 0;

    for (int[] size : sizes) {
      int width = size[0];
      int height = size[1];

      String refusal;

      try {
        Screenshots.sizeAt(width, height, 1.0);

        continue;
      } catch (ToolException e) {
        refusal = e.getMessage();
      }

      refused++;

      Matcher scale = named.matcher(refusal);

      if (!scale.find()) {
        // None is named only where none there is: the least scale is refused too.
        assertTrue(refusal.contains("No scale from 0.05 up would fit"), refusal);
        assertThrows(ToolException.class, () -> Screenshots.sizeAt(width, height, 0.05), refusal);

        withNoScale++;

        continue;
      }

      // The scale as a caller would send it back: the two decimals of the message.
      double fitting = Double.parseDouble(scale.group(1));

      Screenshots.sizeAt(width, height, fitting);

      if (fitting < 1.0) {
        double next = (Math.round(fitting * 100) + 1) / 100.0;

        assertThrows(
            ToolException.class,
            () -> Screenshots.sizeAt(width, height, next),
            width + " by " + height + " was told " + fitting + " and " + next + " fits too");
      }
    }

    // The sweep has to have been through refusals of both kinds, or it says nothing.
    assertTrue(refused > 200, "only " + refused + " sizes were refused");
    assertTrue(withNoScale > 5, "only " + withNoScale + " sizes had no scale that fits");
  }

  // 25 million pixels pass the pixel bound and are 75 MB as a PNG: the bytes are bounded too.
  @Test
  void aPictureInsideThePixelLimitWhoseBytesWouldBeTooManyIsRefusedWithAScaleThatFits()
      throws Exception {
    stage.window("Noisy", content -> content.add(new JScrollPane(new Noise(5000, 5000))));
    Map<String, Object> noise = map("name", "noise");

    // 25 million pixels: within the 32 million a screenshot may hold. As a PNG they would be 75 MB.
    Map<?, ?> error =
        assertFails(Code.INVALID_ARGUMENT, () -> driver.screenshot(arguments("query", noise)));

    String message = String.valueOf(error.get("message"));

    assertEquals(Bounds.IMAGE_MAX_BYTES, error.get("maxBytes"));
    assertTrue(message.contains("5000 by 5000"), message);
    assertTrue(message.contains("is certain to fit"), message);

    double fitting = (double) error.get("scaleThatFits");

    assertTrue(message.contains(String.format(java.util.Locale.ROOT, "%.2f", fitting)), message);

    // The scale it names does fit, with pixels that do not compress at all, and a little more does
    // not.
    Screenshot fits = driver.screenshot(arguments("query", noise, "scale", fitting));

    assertTrue(
        fits.png().length() <= Bounds.IMAGE_MAX_BYTES,
        "the PNG is " + fits.png().length() + " bytes");
    assertTrue(
        fits.png().length() > Bounds.IMAGE_MAX_BYTES * 8 / 10,
        "this noise compressed: " + fits.png().length());

    BufferedImage image = decode(fits);

    assertEquals(fits.description().get("width"), image.getWidth());
    assertEquals((int) Math.round(5000 * fitting), image.getWidth());

    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.screenshot(arguments("query", noise, "scale", fitting + 0.03)));
  }

  // A picture is painted a band at a time to bound memory, and must show no seam where two bands
  // meet.
  @Test
  void aPictureLargerThanOneBandIsPaintedInSeveralAndShowsNoSeam() throws Exception {
    stage.window("Charted", content -> content.add(new JScrollPane(new Chart(2500, 2400))));

    // 6 million pixels: more than are held at once, so it is painted in two bands.
    assertTrue(2500 * 2400 > Screenshots.BAND_PIXELS);
    assertEquals(1600, Screenshots.bandRows(new Dimension(2500, 2400)));

    BufferedImage image = decode(driver.screenshot(arguments("query", map("name", "chart"))));

    assertEquals(List.of(2500, 2400), List.of(image.getWidth(), image.getHeight()));

    // Every pixel is the one the component paints there, across the row where one band ends and the
    // next
    // begins as anywhere else.
    for (int y : new int[] {0, 1, 799, 1598, 1599, 1600, 1601, 2399}) {
      for (int x : new int[] {0, 1, 1249, 2499}) {
        assertEquals(
            Integer.toHexString(Chart.colorAt(x, y)),
            Integer.toHexString(image.getRGB(x, y) & 0xFFFFFF),
            "at " + x + "," + y);
      }
    }
  }

  // Painted a band a turn, a picture of a changing component was of two moments, split at row 1818.
  @Test
  void aPictureOfMoreThanOneBandIsOfOneMomentThoughTheComponentKeepsChanging() throws Exception {
    // A component of 2200 by 2200, one colour all over, and another colour every 5 ms. Its picture
    // is two bands, the second from row 1818. Painted a band a turn, the two were of two moments:
    // one colour down to row 1817 and another from there, in every picture taken.
    Blinker blinker = new Blinker(2200);

    assertEquals(1818, Screenshots.bandRows(new Dimension(2200, 2200)));

    stage.window("Blinking", content -> content.add(new JScrollPane(blinker)));

    Timer change =
        stage.get(() -> {
          Timer timer = new Timer(5, event -> blinker.next());
          timer.start();

          return timer;
        });

    try {
      for (int picture = 0; picture < 2; picture++) {
        int turnsBefore = blinker.turns();

        Screenshot screenshot = driver.screenshot(arguments("query", map("name", "blinker")));
        BufferedImage image = decode(screenshot);

        assertEquals(List.of(2200, 2200), List.of(image.getWidth(), image.getHeight()));

        // One colour, from the first row to the last, on either side of where the bands meet.
        int colour = image.getRGB(0, 0);

        for (int y : new int[] {1, 900, 1816, 1817, 1818, 1819, 2000, 2199}) {
          for (int x : new int[] {0, 1100, 2199}) {
            assertEquals(
                Integer.toHexString(colour),
                Integer.toHexString(image.getRGB(x, y)),
                "picture " + picture + " at " + x + "," + y + " is of another moment than its top");
          }
        }

        // The component did go on changing while pictures were taken, or this would say nothing.
        stage.drain();
        pause(15);

        assertTrue(blinker.turns() > turnsBefore, "the component did not change between pictures");

        // And the answer says how long the event thread was held for the picture.
        assertTrue((long) screenshot.description().get("eventThreadMs") >= 0);
      }
    } finally {
      stage.run(change::stop);
    }
  }

  // The event thread is held only to paint; encoding takes far longer and is done off it.
  @Test
  void aPictureOfOneBandIsPaintedOnTheEventThreadAndEncodedOffIt() throws Exception {
    // 800 by 600 at most: one band. The event thread is held to paint it, and is free again before
    // the
    // picture has been encoded, which for noise takes far longer than painting it.
    Screenshot small = driver.screenshot(arguments("query", map("name", "swatches")));

    assertEquals(300, small.description().get("width"));
    assertTrue(
        (long) small.description().get("eventThreadMs") < 1000, small.description().toString());

    IllegalStateException refused =
        stage.get(() ->
            assertThrows(
                IllegalStateException.class,
                () -> {
                  Screenshots.Picture picture =
                      new Screenshots.Picture(
                          new Rectangle(4, 4),
                          new Dimension(4, 4),
                          1.0,
                          "component",
                          "Component.paint()");

                  // Painted here, on the event thread, as it must be. To finish it here as well is
                  // refused.
                  Screenshots.finish(
                      Screenshots.paint(new JPanel(), picture, Deadline.in(1000)),
                      Deadline.in(1000));
                }));

    assertTrue(refused.getMessage().contains("off the event dispatch thread"));
  }

  // A picture that runs out of time gives the event thread back at the next band, not at its end.
  @Test
  void aLargePictureThatRunsOutOfTimeLetsGoOfTheEventThreadAtTheNextBand() throws Exception {
    // Three bands, each of which takes 80 ms to paint, and a call that has 120 ms.
    Slow slow = new Slow(2000, 5000, 80);

    stage.window("Slow", content -> content.add(new JScrollPane(slow)));

    long start = System.nanoTime();

    Map<?, ?> error =
        assertFails(
            Code.EDT_TIMEOUT,
            () -> driver.screenshot(arguments("query", map("name", "slow"), "timeout_ms", 120)));

    long answeredMs = (System.nanoTime() - start) / 1_000_000;

    assertTrue(answeredMs < 2000, "the call was held for " + answeredMs + " ms");
    assertFalse(
        error.containsKey("started"),
        "a tool that changes nothing does not say whether it started");

    // The event thread is the application's again within the time of one more band: the picture was
    // given
    // up where the time ran out, not painted to its end.
    long asked = System.nanoTime();

    stage.run(() -> {});

    long freeAfterMs = (System.nanoTime() - asked) / 1_000_000;

    assertTrue(freeAfterMs < 1500, "the event thread was held for another " + freeAfterMs + " ms");
    assertTrue(slow.paints() < 3, "all three bands were painted: " + slow.paints());
  }

  // The screen is captured in strips to bound memory, with no row lost between two strips.
  @Test
  void theScreenIsCapturedAStripAtATimeAndEachStripShrunkIntoThePicture() throws Exception {
    Stage.Recorder screen = stage.input();

    Rectangle area = new Rectangle(160, 80, 3200, 2000);
    Dimension size = Screenshots.sizeAt(area.width, area.height, 0.5);

    Screenshot screenshot =
        Screenshots.encode(
            new Screenshots.Picture(area, size, 0.5, "robot", "Robot.createScreenCapture()"),
            Screenshots.bandRows(size, area),
            Screenshots.captured(screen, area, size),
            Deadline.in(30_000));

    // The screen's own pixels are 6.4 million, more than are held at once, so they came in strips.
    assertTrue(screen.captured.size() > 1, screen.captured.toString());

    int next = area.y;

    for (Rectangle strip : screen.captured) {
      assertEquals(area.x, strip.x);
      assertEquals(area.width, strip.width);
      assertTrue((long) strip.width * strip.height <= Screenshots.BAND_PIXELS, strip.toString());

      // No row of the screen is left out between two strips.
      assertTrue(strip.y <= next, "rows " + next + " to " + strip.y + " were never captured");

      next = strip.y + strip.height;
    }

    assertEquals(area.y + area.height, next);

    BufferedImage image = decode(screenshot);

    assertEquals(List.of(1600, 1000), List.of(image.getWidth(), image.getHeight()));

    // Each pixel of the picture is the screen's colour at the point it was shrunk from. The pretend
    // screen
    // is one colour for eight pixels at a time, so a point in the middle of such a block survives
    // shrinking.
    for (int y : new int[] {1, 321, 622, 626, 998}) {
      for (int x : new int[] {2, 802, 1598}) {
        int expected = Stage.Recorder.screenColor(area.x + 2 * x, area.y + 2 * y);

        assertEquals(
            Integer.toHexString(expected),
            Integer.toHexString(image.getRGB(x, y) & 0xFFFFFF),
            "at " + x + "," + y);
      }
    }
  }

  // Eight callers that never took their pictures held 32 MB, and an application told to exit when
  // out of memory did.
  @Test
  void onePictureIsInHandAtATimeAndTheNextIsNotMadeUntilTheLastHasBeenTaken() throws Exception {
    Pictures pictures = new Pictures();
    Map<String, Object> swatches = map("name", "swatches");

    // Made, and not yet taken: its caller is still reading it, or never will.
    Screenshot first = driver.screenshot(arguments("query", swatches), pictures);

    long asked = System.nanoTime();

    Map<?, ?> waited =
        assertFails(
            Code.EDT_TIMEOUT,
            () -> driver.screenshot(arguments("query", swatches, "timeout_ms", 120), pictures));

    long waitedMs = (System.nanoTime() - asked) / 1_000_000;

    // It waited as long as it said it would and no longer, and says what it waited for.
    assertTrue(waitedMs >= 100 && waitedMs < 3000, "it waited " + waitedMs + " ms");
    assertTrue(
        String.valueOf(waited.get("message")).contains("one picture is in hand at a time"),
        waited.toString());
    assertFalse(waited.containsKey("started"), waited.toString());

    // Every other tool goes on beside it: it is pictures that wait, not calls.
    assertEquals(1, driver.locate(arguments("query", swatches)).get("matchCount"));

    // Taken, the next is made. Said twice, it is said once: the picture after next still waits its
    // turn.
    first.taken().run();
    first.taken().run();

    Screenshot second =
        driver.screenshot(arguments("query", swatches, "timeout_ms", 120), pictures);

    assertFails(
        Code.EDT_TIMEOUT,
        () -> driver.screenshot(arguments("query", swatches, "timeout_ms", 100), pictures));

    second.taken().run();
  }

  // A call that made no picture must leave nothing in hand for the next to wait behind.
  @Test
  void aPictureThatWasNeverMadeIsNotWaitedBehind() throws Exception {
    Pictures pictures = new Pictures();

    // No such component, a picture too large to make, and arguments that say nothing.
    assertFails(
        Code.NOT_FOUND,
        () -> driver.screenshot(arguments("query", map("name", "nowhere")), pictures));
    assertFails(
        Code.INVALID_ARGUMENT,
        () -> driver.screenshot(arguments("query", map("name", "tall")), pictures));
    assertFails(
        Code.INVALID_ARGUMENT,
        () ->
            driver.screenshot(arguments("query", map("name", "swatches"), "ref", "c1"), pictures));

    // None of them left anything in hand.
    driver
        .screenshot(arguments("query", map("name", "swatches"), "timeout_ms", 300), pictures)
        .taken()
        .run();
  }

  /** A canvas none of whose pixels compress, at whatever scale it is painted. */
  private static final class Noise extends JComponent {

    private static final long serialVersionUID = 1L;

    Noise(int width, int height) {
      setName("noise");
      setPreferredSize(new Dimension(width, height));
    }

    @Override
    protected void paintComponent(Graphics g) {
      Graphics2D graphics = (Graphics2D) g.create();

      try {
        // Noise for each pixel of the image being painted into, not of the canvas: shrunk noise is
        // still noise, and this way only the part being painted is ever made.
        Rectangle device =
            graphics.getTransform().createTransformedShape(graphics.getClipBounds()).getBounds();

        graphics.setTransform(new AffineTransform());

        BufferedImage noise =
            new BufferedImage(device.width, device.height, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) noise.getRaster().getDataBuffer()).getData();

        new java.util.SplittableRandom(device.y * 31L + device.x)
            .ints(pixels.length)
            .forEach(
                new java.util.function.IntConsumer() {
                  private int next;

                  @Override
                  public void accept(int value) {
                    pixels[next++] = value;
                  }
                });

        graphics.drawImage(noise, device.x, device.y, null);
      } finally {
        graphics.dispose();
      }
    }
  }

  /** A canvas whose colour at every point says which point it is. */
  private static final class Chart extends JComponent {

    private static final long serialVersionUID = 1L;

    Chart(int width, int height) {
      setName("chart");
      setPreferredSize(new Dimension(width, height));
    }

    /**
     * Red counts the columns, round and round, and green and blue together count the rows. So every
     * row has a colour of its own, which is what shows a seam, and a row repeats itself often
     * enough to compress.
     */
    static int colorAt(int x, int y) {
      return ((x & 0xFF) << 16) | (((y >> 8) & 0xFF) << 8) | (y & 0xFF);
    }

    @Override
    protected void paintComponent(Graphics g) {
      Rectangle clip = g.getClipBounds().intersection(new Rectangle(getSize()));

      if (clip.isEmpty()) {
        return;
      }

      BufferedImage part = new BufferedImage(clip.width, clip.height, BufferedImage.TYPE_INT_RGB);
      int[] pixels = ((DataBufferInt) part.getRaster().getDataBuffer()).getData();

      for (int y = 0; y < clip.height; y++) {
        for (int x = 0; x < clip.width; x++) {
          pixels[y * clip.width + x] = colorAt(clip.x + x, clip.y + y);
        }
      }

      g.drawImage(part, clip.x, clip.y, null);
    }
  }

  /** A component that is one colour all over, and another each time it is told. */
  private static final class Blinker extends JComponent {

    private static final long serialVersionUID = 1L;

    private static final Color[] COLOURS = {
      Color.RED, Color.GREEN, Color.BLUE, Color.ORANGE, Color.MAGENTA
    };

    private int turns;

    Blinker(int side) {
      setName("blinker");
      setPreferredSize(new Dimension(side, side));
    }

    /** Changes its colour. On the event thread, as a component is changed. */
    void next() {
      turns++;
      repaint();
    }

    int turns() {
      return turns;
    }

    @Override
    protected void paintComponent(Graphics g) {
      g.setColor(COLOURS[turns % COLOURS.length]);
      g.fillRect(0, 0, getWidth(), getHeight());
    }
  }

  /** A component that takes its time over each paint. */
  private static final class Slow extends JComponent {

    private static final long serialVersionUID = 1L;

    private final long paintMs;
    private final java.util.concurrent.atomic.AtomicInteger paints =
        new java.util.concurrent.atomic.AtomicInteger();

    Slow(int width, int height, long paintMs) {
      this.paintMs = paintMs;

      setName("slow");
      setPreferredSize(new Dimension(width, height));
    }

    int paints() {
      return paints.get();
    }

    @Override
    protected void paintComponent(Graphics g) {
      paints.incrementAndGet();
      pause(paintMs);

      g.setColor(Color.GRAY);
      g.fillRect(0, 0, getWidth(), getHeight());
    }
  }

  private static JComponent swatch(Color color, int x, int y, int width, int height) {
    JComponent swatch =
        new JComponent() {
          @Override
          protected void paintComponent(Graphics g) {
            g.setColor(color);
            g.fillRect(0, 0, getWidth(), getHeight());
          }
        };

    swatch.setBounds(x, y, width, height);

    return swatch;
  }

  private static void pause(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static BufferedImage decode(Screenshot screenshot) throws IOException {
    return ImageIO.read(new ByteArrayInputStream(screenshot.png().toByteArray()));
  }

  private static Map<String, Object> with(Map<String, Object> map, String name, Object value) {
    Map<String, Object> copy = new java.util.LinkedHashMap<>(map);
    copy.put(name, value);

    return copy;
  }
}
