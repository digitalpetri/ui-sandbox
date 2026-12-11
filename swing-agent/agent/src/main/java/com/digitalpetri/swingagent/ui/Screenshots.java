package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Button;
import java.awt.Canvas;
import java.awt.Checkbox;
import java.awt.Choice;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Label;
import java.awt.Panel;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.ScrollPane;
import java.awt.Scrollbar;
import java.awt.TextComponent;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.jspecify.annotations.Nullable;

/**
 * Carries out the {@code screenshot} tool.
 *
 * <p>A component can be captured two ways. Asking it to paint itself into an image works on a
 * covered or off-screen window and needs no OS permission, but shows only what Swing paints: no
 * window decorations, and nothing a native peer draws. Capturing the screen through Robot shows
 * what a user sees, and is the only way to capture the whole display.
 *
 * <p><b>What one call holds in memory is a fixed amount, whatever the picture</b>: one band of
 * pixels and the picture's own bytes. A component can be far larger than any screen, and pixels
 * that don't compress make a PNG as large as the pixels themselves. So:
 *
 * <ul>
 *   <li>The picture is never held whole. It is made a band of rows at a time, each band painted or
 *       captured and then encoded before the next: at most {@link #BAND_PIXELS} pixels at once,
 *       which is 16 MB, and as many again for the strip of screen when the screen is captured.
 *   <li>The encoded image is at most {@link Bounds#IMAGE_MAX_BYTES}, held in the blocks it is
 *       written in and never copied. A picture that would pass that is refused, with a scale that
 *       fits.
 *   <li>A picture of more than {@link Bounds#IMAGE_MAX_PIXELS} pixels, or too wide for one row to
 *       fit a band, is refused before anything is allocated.
 * </ul>
 *
 * <p>How much memory the application has free is not asked. The answer counts garbage as used, so
 * it refused pictures a collection later would have had room for.
 *
 * <p><b>A picture a component paints is of one moment.</b> People look at it, and one stitched from
 * two moments shows a state the application never had. So all of it is painted in one turn of the
 * event thread, with the size the component has in that turn. A picture of up to {@link
 * #BAND_PIXELS} pixels, which covers any one window on an ordinary screen, is painted there and
 * encoded off the event thread. A larger one can't be held whole to be encoded afterwards, so each
 * of its bands is encoded before the next is painted, and the event thread is held meanwhile. It is
 * encoded with the least effort there is, which is several times quicker and leaves the picture
 * larger. The call's time limit bounds that, and the answer says how long it was.
 */
final class Screenshots {

  /**
   * The most pixels held at once while a picture is made. As the integers an image keeps them in,
   * 16 MB.
   */
  static final int BAND_PIXELS = 4_000_000;

  private Screenshots() {}

  /** Where the rows of a picture come from. */
  @FunctionalInterface
  interface Source {

    /**
     * Fills the top rows of a band with rows of the picture.
     *
     * @param band the image to fill, as wide as the picture.
     * @param top which row of the picture the band's first row is.
     * @param rows how many rows to fill.
     */
    void fill(BufferedImage band, int top, int rows) throws ToolException;
  }

  /**
   * A picture to be made.
   *
   * @param screenArea what it shows, on screen and before scaling.
   * @param size its size in pixels, after scaling.
   * @param scale the scale asked for.
   * @param method {@code component} or {@code robot}.
   * @param via the call that produces the pixels, for reporting.
   */
  record Picture(
      Rectangle screenArea,
      Dimension size,
      double scale,
      String method,
      String via,
      @Nullable Rectangle region) {

    Picture(Rectangle screenArea, Dimension size, double scale, String method, String via) {
      this(screenArea, size, scale, method, via, null);
    }

    /**
     * Where in the component the picture's first pixel is: its corner, unless the picture is of a
     * region.
     */
    Point origin() {
      return region != null ? region.getLocation() : new Point(0, 0);
    }
  }

  /**
   * The size of an image of something {@code width} by {@code height} at a scale.
   *
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the image would hold more pixels than a
   *     screenshot may, or be wider than a band holds. The message names a scale that would fit.
   *     Nothing is allocated.
   */
  static Dimension sizeAt(int width, int height, double scale) throws ToolException {
    int scaledWidth = scaled(width, scale);
    int scaledHeight = scaled(height, scale);

    long pixels = (long) scaledWidth * scaledHeight;

    if (pixels > Bounds.IMAGE_MAX_PIXELS) {
      throw new ToolException(
              Code.INVALID_ARGUMENT,
              "the image would be "
                  + scaledWidth
                  + " by "
                  + scaledHeight
                  + ", "
                  + pixels
                  + " pixels, and a screenshot holds at most "
                  + Bounds.IMAGE_MAX_PIXELS
                  + ". "
                  + fittingScale(width, height))
          .with("pixels", pixels)
          .with("maxPixels", Bounds.IMAGE_MAX_PIXELS);
    }

    if (scaledWidth > BAND_PIXELS) {
      throw new ToolException(
              Code.INVALID_ARGUMENT,
              "the image would be "
                  + scaledWidth
                  + " pixels wide, and a screenshot is at most "
                  + BAND_PIXELS
                  + " wide. "
                  + fittingScale(width, height))
          .with("width", scaledWidth)
          .with("maxWidth", BAND_PIXELS);
    }

    return new Dimension(scaledWidth, scaledHeight);
  }

  /** One side of a picture at a scale, in whole pixels. This is the one place a side is rounded. */
  private static int scaled(int side, double scale) {
    return Math.max(1, (int) Math.round(side * scale));
  }

  /**
   * Whether a picture of something {@code width} by {@code height} at a scale is one {@link
   * #sizeAt} takes.
   */
  private static boolean isAccepted(int width, int height, double scale) {
    int scaledWidth = scaled(width, scale);

    return (long) scaledWidth * scaled(height, scale) <= Bounds.IMAGE_MAX_PIXELS
        && scaledWidth <= BAND_PIXELS;
  }

  /**
   * The largest scale, to two decimals, at which a picture of something {@code width} by {@code
   * height} is within the limits on its pixels and its width. 0 if there is none from the least
   * scale up.
   *
   * <p>A scale the agent names is one it accepts. So the scale is not worked out and rounded: each
   * candidate is put to the very check a request is put to, sides rounded as a request's are.
   * Worked out, 11313 by 11313 was told 0.50, at which it is 5657 by 5657 and one side too many.
   *
   * <p>And it is the largest because every scale is tried, from the whole size down. A side never
   * grows as the scale shrinks, so the first scale that is accepted is the largest that is.
   * Starting near where arithmetic put it missed larger ones for a strip a few pixels wide, whose
   * short side rounds to one pixel over many hundredths: 283 such were found in 155,410.
   */
  static double largestScaleAccepted(int width, int height) {
    long least = Math.round(Bounds.SCALE.minimum() * 100);

    for (long hundredths = 100; hundredths >= least; hundredths--) {
      double candidate = hundredths / 100.0;

      if (isAccepted(width, height, candidate)) {
        return candidate;
      }
    }

    return 0;
  }

  /** Says which scale to ask for. */
  private static String fittingScale(int width, int height) {
    double fitting = largestScaleAccepted(width, height);

    if (fitting == 0) {
      return "No scale from "
          + Bounds.SCALE.minimum()
          + " up would fit; capture a part of it instead.";
    }

    return "A scale of " + twoDecimals(fitting) + " or less would fit.";
  }

  /** How many rows a band holds for a picture that a component paints. */
  static int bandRows(Dimension size) {
    return Math.max(1, Math.min(size.height, BAND_PIXELS / size.width));
  }

  /**
   * How many rows a band holds for a picture that is captured from the screen and shrunk. The strip
   * of screen a band is shrunk from is held too, so it is kept to a band's size as well.
   */
  static int bandRows(Dimension size, Rectangle screenArea) {
    long screenRows = Math.max(1, BAND_PIXELS / screenArea.width);
    long shrunk = screenRows * size.height / screenArea.height;

    return (int) Math.max(1, Math.min(bandRows(size), shrunk));
  }

  /**
   * What a turn of the event thread made of a picture that a component paints.
   *
   * @param band the picture's pixels, if it is of one band: still to be encoded, off the event
   *     thread.
   * @param png the encoded picture, if it is of more than one band: each was encoded before the
   *     next was painted.
   * @param heldNanos how long the event thread was held for it.
   */
  record Painted(
      Picture picture, @Nullable BufferedImage band, @Nullable Blocks png, long heldNanos) {}

  /**
   * Has a component paint the whole of a picture, in the one turn of the event thread this is
   * called in. Call on the event dispatch thread.
   *
   * <p>A picture of one band is painted and handed back to be encoded elsewhere. A larger one is
   * painted and encoded here, a band at a time: the event thread is held until it is done or the
   * deadline has passed.
   *
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the encoded picture would be larger than
   *     it may be, with a scale that fits; {@link Code#EDT_TIMEOUT} if the deadline passes between
   *     two bands.
   */
  static Painted paint(Component component, Picture picture, Deadline deadline)
      throws ToolException {
    long start = System.nanoTime();

    Dimension size = picture.size();
    int bandRows = bandRows(size);

    BufferedImage band =
        new BufferedImage(size.width, Math.min(bandRows, size.height), BufferedImage.TYPE_INT_RGB);

    Point origin = picture.origin();

    if (size.height <= bandRows) {
      paint(component, band, 0, size.height, picture.scale(), origin);

      return new Painted(picture, band, null, System.nanoTime() - start);
    }

    Source painted =
        (into, top, rows) -> paint(component, into, top, rows, picture.scale(), origin);

    // Encoded here, with the event thread held, so with the least effort there is: the
    // application's time
    // is worth more than the picture's size.
    Blocks png = encode(picture, band, bandRows, painted, deadline, Png.Effort.FAST);

    return new Painted(picture, null, png, System.nanoTime() - start);
  }

  /**
   * Finishes a picture that a component painted: encodes it, if that is still to be done. Call off
   * the event dispatch thread.
   *
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the encoded picture would be larger than
   *     it may be, with a scale that fits.
   */
  static Screenshot finish(Painted painted, Deadline deadline) throws ToolException {
    Picture picture = painted.picture();
    BufferedImage band = painted.band();
    Blocks png = painted.png();

    if (band != null) {
      refuseOnTheEventThread();

      // The one band, painted already. There is nothing more to ask of the component.
      png =
          encode(
              picture,
              band,
              band.getHeight(),
              (into, top, rows) -> {},
              deadline,
              Png.Effort.BETTER);
    }

    if (png == null) {
      throw new IllegalStateException("a painted picture is its pixels or its bytes");
    }

    Map<String, Object> description = describe(picture);

    // How long the application's event thread was held for this picture: to paint it, and for a
    // picture of
    // more than one band to encode it as well.
    description.put("eventThreadMs", painted.heldNanos() / 1_000_000);

    return new Screenshot(description, png);
  }

  /**
   * Captures a picture a band at a time and encodes it. Call off the event dispatch thread: this is
   * for a source that needs none of it, the screen.
   *
   * @param bandRows how many rows are made at once.
   * @throws ToolException {@link Code#INVALID_ARGUMENT} if the encoded picture would be larger than
   *     it may be, with a scale that fits; {@link Code#EDT_TIMEOUT} if the deadline passes between
   *     two bands.
   */
  static Screenshot encode(Picture picture, int bandRows, Source source, Deadline deadline)
      throws ToolException {
    refuseOnTheEventThread();

    Dimension size = picture.size();
    BufferedImage band =
        new BufferedImage(size.width, Math.min(bandRows, size.height), BufferedImage.TYPE_INT_RGB);

    return new Screenshot(
        describe(picture), encode(picture, band, bandRows, source, deadline, Png.Effort.BETTER));
  }

  private static void refuseOnTheEventThread() {
    if (Thread.currentThread() == Edt.running()) {
      throw new IllegalStateException("an image is encoded off the event dispatch thread");
    }
  }

  /**
   * Makes a picture a band at a time, on the calling thread, and encodes each band before the next
   * is made.
   *
   * @param band the image each band is made in, as wide as the picture and {@code bandRows} high at
   *     most.
   * @param effort how hard to work at making the picture small: the least, if the event thread is
   *     held.
   */
  private static Blocks encode(
      Picture picture,
      BufferedImage band,
      int bandRows,
      Source source,
      Deadline deadline,
      Png.Effort effort)
      throws ToolException {

    Dimension size = picture.size();

    try (Png.Encoder png =
        new Png.Encoder(size.width, size.height, Bounds.IMAGE_MAX_BYTES, effort)) {
      try {
        for (int top = 0; top < size.height; top += bandRows) {
          if (deadline.hasPassed()) {
            throw outOfTime(deadline, png.rowsWritten(), size.height);
          }

          int rows = Math.min(bandRows, size.height - top);

          source.fill(band, top, rows);
          png.write(band, rows);
        }

        return png.finish();
      } catch (Png.TooLarge e) {
        throw tooLarge(picture, png.rowsWritten());
      }
    }
  }

  private static Map<String, Object> describe(Picture picture) {
    Rectangle area = picture.screenArea();

    Map<String, Object> description = new LinkedHashMap<>();
    description.put(Fields.METHOD, picture.method());
    description.put("via", picture.via());
    description.put(Fields.BOUNDS, List.of(area.x, area.y, area.width, area.height));
    description.put("width", picture.size().width);
    description.put("height", picture.size().height);

    Rectangle region = picture.region();

    if (region != null) {
      // What was painted, in the component's own units: the region asked for, cut to the component.
      description.put(Fields.REGION, List.of(region.x, region.y, region.width, region.height));
    }

    return description;
  }

  /**
   * A part of a component as it paints itself, at its own scale, held whole: for a picture small
   * enough to be. Painted as a picture of that region is, so the two have the same pixels. Call on
   * the event thread.
   */
  static BufferedImage patch(Component component, Rectangle region) {
    BufferedImage image =
        new BufferedImage(region.width, region.height, BufferedImage.TYPE_INT_RGB);

    paint(component, image, 0, region.height, 1.0, region.getLocation());

    return image;
  }

  /**
   * Refuses a picture of a region of a component that could not be what a caller keeps it for: a
   * picture to hold a later action to.
   *
   * <ul>
   *   <li>A component with a native peer does not paint into an image. Its picture from here is
   *       blank, and a blank picture matches whatever is there: a guard that always passes.
   *   <li>A component that masks what it shows is painted as it is, mask or no mask. A picture that
   *       is kept must not hold what a mask keeps back.
   * </ul>
   *
   * <p>Both are looked for in the component and in whatever of it lies in the region. Call on the
   * event thread.
   *
   * @throws ToolException {@link Code#UNSUPPORTED}, which says which of the two it was.
   */
  static void requireAPictureThatCanBeKept(Snapshot snapshot, UiNode target, Rectangle region)
      throws ToolException {

    Deque<Component> left = new ArrayDeque<>();
    left.push(target.component);

    while (!left.isEmpty()) {
      Component component = left.pop();
      UiNode node = snapshot.nodeOf(component);
      String named = node != null ? node.toString() : component.getClass().getName();

      if (hasANativePeer(component)) {
        throw new ToolException(
                Code.UNSUPPORTED,
                named
                    + " has a native peer and does not paint itself into an image: a picture of"
                    + " it taken this way would be blank, and a blank picture matches whatever"
                    + " is there")
            .with(Fields.ABOUT, Fields.REGION)
            .with(Fields.WHY, "native_peer");
      }

      if (node != null && (node.maskedLength >= 0 || node.maskedByPlugin || node.contentWithheld)) {
        throw new ToolException(
                Code.UNSUPPORTED,
                named
                    + " masks what it shows, and a picture of it would hold what the mask keeps"
                    + " back")
            .with(Fields.ABOUT, Fields.REGION)
            .with(Fields.WHY, "masked");
      }

      if (component instanceof Container container) {
        for (Component child : container.getComponents()) {
          Rectangle place =
              SwingUtilities.convertRectangle(container, child.getBounds(), target.component);

          if (child.isVisible() && place.intersects(region)) {
            left.push(child);
          }
        }
      }
    }
  }

  /**
   * Whether a component is drawn by the operating system and not by {@code paint}: every AWT
   * component that is not a container of lightweight ones, and whatever else has a peer of its own.
   * A window has one too, and what a window shows is its lightweight content, which does paint.
   */
  static boolean hasANativePeer(Component component) {
    if (component instanceof Window) {
      return false;
    }

    if (component instanceof Canvas
        || component instanceof Panel
        || component instanceof ScrollPane
        || component instanceof Button
        || component instanceof Label
        || component instanceof TextComponent
        || component instanceof java.awt.List
        || component instanceof Choice
        || component instanceof Checkbox
        || component instanceof Scrollbar) {
      return true;
    }

    return component.isDisplayable() && !component.isLightweight();
  }

  private static ToolException outOfTime(Deadline deadline, int rowsDone, int rows) {
    return new ToolException(
            Code.EDT_TIMEOUT,
            "the screenshot was not finished within "
                + deadline.budgetMs()
                + " ms: "
                + rowsDone
                + " of its "
                + rows
                + " rows were made. A smaller scale is quicker.")
        .with("started", true);
  }

  /**
   * The failure for a picture whose PNG would be larger than a screenshot may be.
   *
   * <p>It names a scale that is certain to fit: at it, the picture fits even if none of its pixels
   * compress. Where the rows encoded so far suggest that a larger scale would do, it names that
   * too, as a guess.
   *
   * @param rowsEncoded how many rows were encoded before the limit was reached.
   */
  private static ToolException tooLarge(Picture picture, int rowsEncoded) {
    Dimension size = picture.size();
    Rectangle area = picture.screenArea();

    double certain = scaleCertainToFit(area.width, area.height);

    String advice =
        certain >= Bounds.SCALE.minimum()
            ? "A scale of " + twoDecimals(certain) + " or less is certain to fit."
            : "No scale from "
                + Bounds.SCALE.minimum()
                + " up is certain to fit; capture a part of it instead.";

    ToolException refused =
        new ToolException(
                Code.INVALID_ARGUMENT,
                "the image, "
                    + size.width
                    + " by "
                    + size.height
                    + ", would be more than "
                    + Bounds.IMAGE_MAX_BYTES
                    + " bytes as a PNG, which is the most a screenshot may"
                    + " be: its pixels compress too little. "
                    + advice)
            .with("maxBytes", Bounds.IMAGE_MAX_BYTES);

    if (certain >= Bounds.SCALE.minimum()) {
      refused.with("scaleThatFits", certain);
    }

    // The rows so far took all the bytes there are. If the rest are like them, this much of the
    // picture fits.
    double likely =
        Math.floor(picture.scale() * Math.sqrt((double) rowsEncoded / size.height) * 0.9 * 100)
            / 100;

    if (likely > certain && likely >= Bounds.SCALE.minimum()) {
      refused.with("scaleThatMayFit", likely);
    }

    return refused;
  }

  /**
   * The largest scale, to two decimals, at which a picture of something {@code width} by {@code
   * height} fits a screenshot's bytes whatever its pixels are. Less than the least scale there is
   * if none does.
   */
  static double scaleCertainToFit(int width, int height) {
    double scale = Math.min(1.0, Math.sqrt(Bounds.IMAGE_MAX_BYTES / (3.0 * width * height)));

    // Down to two decimals, and then down by hundredths until the worst case really fits.
    for (long hundredths = (long) Math.floor(scale * 100); hundredths >= 1; hundredths--) {
      double candidate = hundredths / 100.0;

      long scaledWidth = Math.max(1, Math.round(width * candidate));
      long scaledHeight = Math.max(1, Math.round(height * candidate));

      if (Png.largestSize(scaledWidth, scaledHeight) <= Bounds.IMAGE_MAX_BYTES) {
        return candidate;
      }
    }

    return 0;
  }

  /** A scale to two decimals, written the same in every locale and with nothing asked of any. */
  private static String twoDecimals(double scale) {
    return BigDecimal.valueOf(scale).setScale(2, RoundingMode.HALF_UP).toPlainString();
  }

  /**
   * Paints the rows of a component that a band stands for. Call on the event dispatch thread.
   *
   * @param top which row of the picture the band's first row is.
   * @param rows how many rows of the band to paint.
   * @param origin the point of the component that the picture's first pixel shows.
   */
  static void paint(
      Component component, BufferedImage band, int top, int rows, double scale, Point origin) {
    Graphics2D graphics = band.createGraphics();

    try {
      graphics.setClip(0, 0, band.getWidth(), rows);

      // A component that doesn't paint its own background would otherwise sit on black.
      graphics.setColor(
          component.getBackground() != null ? component.getBackground() : Color.WHITE);
      graphics.fillRect(0, 0, band.getWidth(), rows);

      graphics.translate(0, -top);
      graphics.scale(scale, scale);
      graphics.translate(-origin.x, -origin.y);

      component.paint(graphics);
    } finally {
      graphics.dispose();
    }
  }

  /**
   * A source that captures an area of the screen strip by strip and shrinks each strip into its
   * band, so that the screen's own pixels are never held whole either.
   */
  static Source captured(RealInput input, Rectangle screenArea, Dimension size) {
    return (band, top, rows) -> {
      // The rows of screen that these rows of the picture are shrunk from.
      int first = (int) ((long) top * screenArea.height / size.height);
      int end =
          (int)
              Math.min(
                  screenArea.height,
                  ((long) (top + rows) * screenArea.height + size.height - 1) / size.height);

      Rectangle strip =
          new Rectangle(
              screenArea.x, screenArea.y + first, screenArea.width, Math.max(1, end - first));

      BufferedImage captured = input.capture(strip);
      Graphics2D graphics = band.createGraphics();

      try {
        graphics.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(captured, 0, 0, size.width, rows, null);
      } finally {
        graphics.dispose();
      }
    };
  }

  /** The rectangle that covers every screen. */
  static Rectangle display() throws ToolException {
    Rectangle display = displayOrNull();

    if (display == null) {
      throw new ToolException(
          Code.ROBOT_UNAVAILABLE, "this JVM is headless; there is no display to capture");
    }

    return display;
  }

  /** The rectangle that covers every screen, or null in a JVM that has none. */
  static @Nullable Rectangle displayOrNull() {
    if (GraphicsEnvironment.isHeadless()) {
      return null;
    }

    Rectangle display = new Rectangle();

    for (GraphicsDevice screen :
        GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
      display = display.union(screen.getDefaultConfiguration().getBounds());
    }

    return display;
  }

  /**
   * Where a rectangle given in a component's own coordinates can be seen on screen: clipped to what
   * the component's scroll panes show of it, to its window, and to the display. Null if none of it
   * can be seen.
   *
   * @param display the rectangle that covers every screen, or null where there is none.
   */
  static @Nullable Rectangle visibleOnScreen(
      UiNode node, Rectangle within, @Nullable Rectangle display) {
    Rectangle visible = within.intersection(showingPart(node.component));

    if (visible.isEmpty()) {
      return null;
    }

    Rectangle onScreen = node.onScreen(visible);

    if (display != null) {
      onScreen = onScreen.intersection(display);
    }

    return onScreen.isEmpty() ? null : onScreen;
  }

  /**
   * The part of a component that its ancestors leave room for, in the component's own coordinates:
   * what is left of it after every container up to its window has cut off what lies outside itself.
   * A scroll pane cuts a tall table down to what its viewport shows, and a window cuts off whatever
   * hangs over its edge.
   *
   * <p>This is what {@code JComponent.getVisibleRect} works out, for any component.
   */
  private static Rectangle showingPart(Component component) {
    Rectangle showing = new Rectangle(component.getSize());

    // Where the component's own origin is in the coordinates of the ancestor reached so far.
    int x = 0;
    int y = 0;

    for (Component current = component;
        !(current instanceof Window) && current.getParent() != null;
        current = current.getParent()) {

      Container parent = current.getParent();

      x += current.getX();
      y += current.getY();

      // What the parent has room for, seen from the component.
      showing = showing.intersection(new Rectangle(-x, -y, parent.getWidth(), parent.getHeight()));
    }

    return showing;
  }
}
