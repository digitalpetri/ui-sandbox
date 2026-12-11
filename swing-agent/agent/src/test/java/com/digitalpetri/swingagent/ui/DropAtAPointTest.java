package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A drag that ends at a point of a component the agent can't see into: a place that means something
 * only in a component of the size it had when the caller looked, and only if the component itself
 * is what is there.
 *
 * <p>A caller that gives the size holds the drop to what it saw before. One that gives none drops
 * as it always could.
 */
class DropAtAPointTest {

  /** A component that paints what it shows, with one component of Swing's own inside it. */
  private static final class Canvas extends JComponent {

    private static final long serialVersionUID = 1L;

    Canvas() {
      setLayout(null);
      setPreferredSize(new Dimension(200, 120));

      JLabel pin = new JLabel("pin");
      pin.setName("pin");
      pin.setBounds(100, 10, 40, 20);

      add(pin);
    }

    /** What it paints, which a test changes to stand for a component that repainted. */
    Color shade = Color.DARK_GRAY;

    @Override
    protected void paintComponent(Graphics g) {
      g.setColor(shade);
      g.fillRect(0, 0, getWidth(), getHeight());
    }
  }

  private Canvas painted;

  private Stage stage;
  private SwingDriver driver;

  private final Map<String, Object> handle = map("name", "handle");
  private final Map<String, Object> canvas = map("name", "canvas");

  @BeforeEach
  void openStage() {
    stage = Stage.open();

    stage.window(
        "Editor",
        content -> {
          JPanel grip = new JPanel();
          grip.setName("handle");
          grip.setPreferredSize(new Dimension(40, 40));
          grip.addMouseListener(new MouseAdapter() {});

          painted = new Canvas();
          painted.setName("canvas");

          content.setLayout(new FlowLayout());
          content.add(grip);
          content.add(painted);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  // A point from a component's corner is a place only in a component of the size it was taken in.
  @Test
  void aDropAtAPointSaysTheSizeOfWhatItWasDroppedOnAndIsHeldToTheSizeItsCallerGives()
      throws ToolException {
    Map<String, Object> dragged =
        drag(map("query", canvas, "at", List.of(50, 60), "size", List.of(200, 120)));

    Map<?, ?> dropped = (Map<?, ?>) dragged.get("dropped");

    // The component's own size, which the point is a place of: what a caller keeps and gives back.
    assertEquals(List.of(200, 120), dropped.get("size"));
    assertEquals(List.of(50, 60), dropped.get("at"));
    assertEquals(1, stage.input().sent.size(), stage.input().sent.toString());

    // In a component of another size the point is another place, and nothing is sent.
    Map<?, ?> another =
        assertFails(
            Code.AMBIGUOUS,
            () -> drag(map("query", canvas, "at", List.of(50, 60), "size", List.of(201, 120))));

    assertEquals(List.of(200, 120), another.get("size"));
    assertEquals(List.of(201, 120), another.get("expected"));
    assertEquals("to", another.get("part"));
    assertEquals(1, stage.input().sent.size(), "input was sent to a component of another size");
  }

  // A held drop goes only where the component itself is under the point.
  @Test
  void withTheSizeGivenSomethingInsideTheTargetUnderThePointIsInTheWay() throws ToolException {
    // Without the size a drop on a child is allowed, as it always was, and the answer says what
    // took it.
    Map<String, Object> allowed = drag(map("query", canvas, "at", List.of(110, 20)));

    assertEquals("pin", ((Map<?, ?>) ((Map<?, ?>) allowed.get("dropped")).get("on")).get("name"));
    assertEquals(1, stage.input().sent.size());

    // With it the drop is held to the component itself, and the answer names what is in the way.
    Map<?, ?> covered =
        assertFails(
            Code.OBSCURED,
            () -> drag(map("query", canvas, "at", List.of(110, 20), "size", List.of(200, 120))));

    assertEquals("pin", ((Map<?, ?>) covered.get("on")).get("name"));
    assertEquals(1, stage.input().sent.size(), "input was sent to something inside the target");
  }

  // Another window over the point would take the drop meant for the target.
  @Test
  void withTheSizeGivenAnotherWindowThatHoldsThePointIsInTheWay() throws ToolException {
    Map<String, Object> held =
        map("query", canvas, "at", List.of(50, 60), "size", List.of(200, 120));

    // A second window on stage is where the first is, and so holds every point of it.
    Stage.Window palette =
        stage.window("Palette", content -> content.add(new JLabel("Components")));

    Map<?, ?> covered = assertFails(Code.OBSCURED, () -> drag(held));

    assertEquals("Palette", ((Map<?, ?>) covered.get("window")).get("text"));
    assertEquals(List.of(), stage.input().sent);

    // Sent as events it is refused as well. They would reach the component whatever lies over it,
    // and a drop
    // that is held goes through only where a person could make it.
    Map<?, ?> asEvents =
        assertFails(
            Code.OBSCURED,
            () ->
                driver.perform(
                    arguments("action", "drag", "query", handle, "to", held, "method", "events")));

    assertEquals("Palette", ((Map<?, ?>) asEvents.get("window")).get("text"));

    // A drop that is not held is asked nothing of other windows, by events or by real input, as
    // before.
    Map<String, Object> notHeld = map("query", canvas, "at", List.of(50, 60));

    assertTrue(
        driver
            .perform(
                arguments("action", "drag", "query", handle, "to", notHeld, "method", "events"))
            .containsKey("dropped"));

    drag(notHeld);

    assertEquals(1, stage.input().sent.size());

    // And with the other window gone, the drop that is held goes through.
    stage.run(() -> palette.setShown(false));

    drag(held);

    assertEquals(2, stage.input().sent.size());
    assertFalse(stage.input().sent.get(1).isEmpty());
  }

  // A picture taken in one call and a drop made in another are two moments: the comparison is made
  // in the turn that acts.
  @Test
  void aDropIsHeldToWhatItsCallerSawOfTheTargetInTheTurnThatActs() throws Exception {
    List<Integer> around = List.of(40, 50, 20, 20);

    // What a caller keeps of a drop: the region it had painted, and the picture's hash.
    Object hash =
        driver.screenshot(arguments("query", canvas, "region", around)).description().get("hash");

    Map<String, Object> seen = map("region", around, "hash", hash);
    Map<String, Object> held =
        map("query", canvas, "at", List.of(50, 60), "size", List.of(200, 120), "seen", seen);

    // The target shows what it showed: the drop is made, and the answer says what was compared.
    Map<String, Object> dragged = drag(held);

    // What was compared before the press, and what the target showed at the last look with the
    // button held:
    // for a canvas that shows nothing of a drag over it, one picture.
    Map<?, ?> compared = (Map<?, ?>) ((Map<?, ?>) dragged.get("dropped")).get("seen");

    assertEquals(around, compared.get("region"));
    assertEquals(hash, compared.get("hash"));
    assertEquals(hash, compared.get("atRelease"));
    assertEquals(1, stage.input().sent.size());

    // It repaints, as a canvas does between a picture and a drop that are two calls.
    stage.run(() -> painted.shade = Color.ORANGE);

    Map<?, ?> changed = assertFails(Code.AMBIGUOUS, () -> drag(held));

    Map<?, ?> now = (Map<?, ?>) changed.get("seen");

    assertEquals(around, now.get("region"));
    assertFalse(hash.equals(now.get("hash")));
    assertEquals(seen, changed.get("expected"));
    assertEquals("to", changed.get("part"));
    assertEquals(
        1, stage.input().sent.size(), "input was sent to a target that shows something else");

    // The picture as it is now comes with the refusal, for whoever reports the difference to show
    // beside the old.
    BufferedImage picture =
        ImageIO.read(
            new ByteArrayInputStream(Base64.getDecoder().decode(String.valueOf(now.get("png")))));

    assertEquals(20, picture.getWidth());
    assertEquals(20, picture.getHeight());
    assertEquals(Color.ORANGE.getRGB(), picture.getRGB(3, 3));
    assertEquals(now.get("hash"), PictureHash.of(picture));

    // Given alone, what was seen holds the drop to the target itself as the size does.
    Object nearThePin =
        driver
            .screenshot(arguments("query", canvas, "region", List.of(60, 40, 10, 10)))
            .description()
            .get("hash");

    assertFails(
        Code.OBSCURED,
        () ->
            drag(
                map(
                    "query",
                    canvas,
                    "at",
                    List.of(110, 20),
                    "seen",
                    map("region", List.of(60, 40, 10, 10), "hash", nearThePin))));
  }

  private Map<String, Object> drag(Map<String, Object> to) throws ToolException {
    return driver.perform(arguments("action", "drag", "query", handle, "to", to));
  }
}
