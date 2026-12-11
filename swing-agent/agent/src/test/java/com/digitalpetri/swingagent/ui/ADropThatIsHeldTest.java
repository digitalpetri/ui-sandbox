package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Failures.assertFails;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.dnd.InvalidDnDOperationException;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What a drop that is held leaves alone and what it refuses: the far end is judged before the
 * source is touched, what lies over the point in the same window is in the way whether or not it
 * listens for the mouse, and a press is always followed by a release.
 *
 * <p>The stage and three of these tests were written to fail against the agent as it was. Where
 * what the agent does is not what such a test first asked for, the test says so.
 */
class ADropThatIsHeldTest {

  /** A component that paints what it shows, with nothing inside it. */
  private static final class Canvas extends JComponent {

    private static final long serialVersionUID = 1L;

    Color shade = Color.DARK_GRAY;

    @Override
    protected void paintComponent(Graphics g) {
      g.setColor(shade);
      g.fillRect(0, 0, getWidth(), getHeight());
    }
  }

  private static final List<Integer> SIZE = List.of(200, 120);
  private static final List<Integer> AROUND = List.of(18, 28, 64, 64);

  private Canvas painted;
  private JList<String> parts;
  private JPanel veil;

  /** What the palette's own listeners heard, in order. */
  private final List<String> heard = new CopyOnWriteArrayList<>();

  private final List<String> heardByTheBrush = new CopyOnWriteArrayList<>();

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
          content.setLayout(null);

          JPanel grip = new JPanel();
          grip.setName("handle");
          grip.setBounds(0, 0, 40, 40);
          grip.addMouseListener(new MouseAdapter() {});

          // A veil over the canvas, as an application lays one over its content while it is busy:
          // it
          // listens for the mouse so that nothing under it is pressed, and says why on a label.
          veil = new JPanel(null);
          veil.setName("veil");
          veil.setBounds(50, 0, 200, 120);
          veil.addMouseListener(new MouseAdapter() {});
          veil.setVisible(false);

          JLabel busy = new JLabel("Loading…");
          busy.setBounds(20, 40, 120, 40);
          veil.add(busy);

          painted = new Canvas();
          painted.setName("canvas");
          painted.setBounds(50, 0, 200, 120);

          DefaultListModel<String> model = new DefaultListModel<>();

          for (int part = 0; part < 100; part++) {
            model.addElement("Part " + part);
          }

          parts = new JList<>(model);
          parts.setName("parts");

          JScrollPane scrolled = new JScrollPane(parts);
          scrolled.setBounds(0, 150, 200, 100);

          // A palette that follows a drag with listeners of its own, and answers it by starting
          // drag and drop:
          // which, for a trigger that is no real input, throws.
          JPanel palette = new JPanel();
          palette.setName("palette");
          palette.setBounds(260, 0, 40, 40);

          MouseAdapter starts =
              new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent event) {
                  heard.add("pressed");
                }

                @Override
                public void mouseDragged(MouseEvent event) {
                  heard.add("dragged");

                  throw new InvalidDnDOperationException(
                      "no drag and drop begins with an event that is no input");
                }

                @Override
                public void mouseReleased(MouseEvent event) {
                  heard.add("released");
                }
              };

          palette.addMouseListener(starts);
          palette.addMouseMotionListener(starts);

          content.add(palette);

          // A source whose own listener changes what the canvas shows once the drag is under way:
          // what a drag
          // does in an application that answers it, between the press and the release.
          JPanel brush = new JPanel();
          brush.setName("brush");
          brush.setBounds(260, 50, 40, 40);

          MouseAdapter paints =
              new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent event) {
                  heardByTheBrush.add("pressed at " + event.getX() + "," + event.getY());
                }

                @Override
                public void mouseDragged(MouseEvent event) {
                  painted.shade = Color.ORANGE;
                }

                @Override
                public void mouseReleased(MouseEvent event) {
                  heardByTheBrush.add("released at " + event.getX() + "," + event.getY());
                }
              };

          brush.addMouseListener(paints);
          brush.addMouseMotionListener(paints);

          content.add(brush);

          // The first added lies on top.
          content.add(veil);
          content.add(grip);
          content.add(painted);
          content.add(scrolled);
        });

    driver = stage.driver();
  }

  @AfterEach
  void closeStage() {
    stage.close();
  }

  /**
   * The point 50, 60 of the canvas, held to its size and to the picture of 64 by 64 around the
   * point.
   */
  private Map<String, Object> held() throws ToolException {
    return map(
        "query",
        canvas,
        "at",
        List.of(50, 60),
        "size",
        SIZE,
        "seen",
        map("region", AROUND, "hash", shown()));
  }

  /** The hash of what the canvas paints around the point at this moment. */
  private Object shown() throws ToolException {
    return driver
        .screenshot(arguments("query", canvas, "region", AROUND))
        .description()
        .get("hash");
  }

  /**
   * {@code perform}: a refusal at any step sends nothing, and a difference at any step before the
   * agent acts ends the call with nothing dropped.
   *
   * <p>Nothing is sent. The source's item has been scrolled into view all the same, before the far
   * end's picture is compared: a refused drop does not leave the application as it was.
   */
  @Test
  void aDropRefusedForWhatItsFarEndShowsLeavesWhereItStartsAsItWas() throws ToolException {
    Map<String, Object> held =
        map(
            "query",
            canvas,
            "at",
            List.of(50, 60),
            "size",
            SIZE,
            "seen",
            map("region", AROUND, "hash", "0".repeat(64)));

    Rectangle before = stage.get(parts::getVisibleRect);

    assertFails(
        Code.AMBIGUOUS,
        () ->
            driver.perform(
                arguments(
                    "action",
                    "drag",
                    "query",
                    map("name", "parts"),
                    "item",
                    "Part 90",
                    "to",
                    held,
                    "method",
                    "events")));

    assertEquals(
        before,
        stage.get(parts::getVisibleRect),
        "the list was scrolled by a drop that was refused");
  }

  /**
   * The guard's step 4: the point shows, the component itself is under it, and no other window of
   * the application holds it, a miss being {@code BLOCKED}. That is: the point shows and nothing
   * else would take the drop.
   *
   * <p>Something of the same window that lies over the point, and is no part of the target, counts
   * only if the deepest component there listens for the mouse itself. A label on a veil that
   * listens does not.
   */
  @Test
  void aHeldDropUnderSomethingOfTheSameWindowThatLiesOverThePointIsRefused() throws ToolException {
    Map<String, Object> held = held();

    stage.run(() -> veil.setVisible(true));

    // Control: under the bare veil, which listens for the mouse, the drop is refused.
    Map<String, Object> underTheVeil = map("query", canvas, "at", List.of(5, 5), "size", SIZE);

    assertFails(Code.OBSCURED, () -> drag(handle, underTheVeil, "events"));

    // Under the veil's label, at the point the caller kept, with the canvas painting what it
    // painted. The label listens for nothing and takes no click. A person could not drop through it
    // all the same.
    Map<?, ?> underItsLabel = assertFails(Code.OBSCURED, () -> drag(handle, held, "events"));

    assertEquals("Loading…", ((Map<?, ?>) underItsLabel.get("on")).get("text"));

    // A drop that is not held is asked only what it always was: whether something there would take
    // a click.
    Map<String, Object> notHeld = map("query", canvas, "at", List.of(50, 60));

    assertFails(
        Code.OBSCURED, () -> drag(handle, map("query", canvas, "at", List.of(5, 5)), "events"));
    assertTrue(drag(handle, notHeld, "events").containsKey("dropped"));
  }

  /**
   * By {@code events}, a drag that one of the source's own listeners answers by starting drag and
   * drop is {@code unsupported}: drag and drop takes real input.
   *
   * <p>That the source is then sent nothing can't be had: the agent learns that a listener starts
   * drag and drop only from what the listener does when it is sent the press and a move. Instead, a
   * press that was dispatched is always followed by a release, whatever a listener throws, and the
   * answer says what was sent.
   */
  @Test
  void aDragThatAListenerOfTheSourcesCutsShortIsFollowedByAReleaseAndTheAnswerSaysWhatWasSent()
      throws ToolException {

    Map<String, Object> held = held();

    Map<?, ?> refused =
        assertFails(Code.UNSUPPORTED, () -> drag(map("name", "palette"), held, "events"));

    assertEquals("method", refused.get("about"));

    // The button the source was told went down, it was told came up.
    assertEquals(List.of("pressed", "dragged", "released"), heard);

    Map<?, ?> sent = (Map<?, ?>) refused.get("sent");

    assertEquals(true, sent.get("pressed"));
    assertEquals(1, sent.get("moves"));
    assertEquals(true, sent.get("released"));
    assertEquals(2, ((List<?>) sent.get("releasedAt")).size());
  }

  /**
   * Of real input: where the picture is compared only before the press, the button is let go 0.6 s
   * or more later on whatever the canvas shows by then. So the far end is looked at once more with
   * the button held, the button is let go as the last statement of the turn that looked, and a
   * canvas that shows something else by then gets no drop.
   */
  @Test
  void aCanvasThatRepaintsWhileARealDragIsUnderWayIsRefusedAtTheLastLookAndTheDragIsGivenUp()
      throws ToolException {

    Map<String, Object> held = held();
    Object compared = ((Map<?, ?>) held.get("seen")).get("hash");

    // A canvas that repaints before the press is caught before anything is sent, as it was.
    stage.beforeRealInput(() -> painted.shade = Color.ORANGE);

    Map<?, ?> beforeThePress = assertFails(Code.AMBIGUOUS, () -> drag(handle, held, null));

    assertFalse(beforeThePress.containsKey("lastLook"));
    assertEquals(List.of(), stage.input().sent);

    stage.run(() -> painted.shade = Color.DARK_GRAY);

    // The same repaint a moment later: while the real drag is under way, with the button held.
    stage.input().beforeSending = () -> stage.run(() -> painted.shade = Color.ORANGE);

    Map<?, ?> atTheLastLook = assertFails(Code.AMBIGUOUS, () -> drag(handle, held, null));

    assertEquals(true, atTheLastLook.get("lastLook"));
    assertEquals(compared, ((Map<?, ?>) atTheLastLook.get("expected")).get("hash"));
    assertEquals("to", atTheLastLook.get("part"));

    // Nothing was dropped. The drag was given up with no key, since no drag and drop was under way,
    // and the
    // answer says in order what was sent: the press, the way there, the way back, the release.
    assertEquals(false, atTheLastLook.get("escape"));

    List<?> sent = (List<?>) atTheLastLook.get("sent");

    assertEquals(4, sent.size(), sent.toString());
    assertTrue(((Map<?, ?>) sent.get(0)).containsKey("press"), sent.toString());
    assertEquals(((Map<?, ?>) sent.get(0)).get("press"), ((Map<?, ?>) sent.get(3)).get("release"));

    assertEquals(1, stage.input().sent.size(), stage.input().sent.toString());
    assertTrue(
        stage.input().sent.get(0).contains("given up and let go at"), stage.input().sent.get(0));
  }

  // By real input the button was let go 0.6 s after the far end was looked at; a drop now says both
  // pictures.
  @Test
  void aDropThatIsMadeSaysWhatItsTargetShowedBeforeThePressAndAtTheLastLook() throws ToolException {
    Map<String, Object> held = held();
    Object atRest = ((Map<?, ?>) held.get("seen")).get("hash");

    Map<?, ?> seen = (Map<?, ?>) ((Map<?, ?>) drag(handle, held, null).get("dropped")).get("seen");

    // A canvas that shows under a drag what it shows at rest: the two are one picture.
    assertEquals(atRest, seen.get("hash"));
    assertEquals(atRest, seen.get("atRelease"));
    assertEquals(1, stage.input().sent.size());

    // A caller that kept a picture for the last look is held to that one there. One that is not
    // what the
    // canvas shows with the button held gets no drop, though the picture before the press was
    // right.
    Map<String, Object> another =
        map(
            "query",
            canvas,
            "at",
            List.of(50, 60),
            "size",
            SIZE,
            "seen",
            map("region", AROUND, "hash", atRest, "atRelease", "0".repeat(64)));

    Map<?, ?> refused = assertFails(Code.AMBIGUOUS, () -> drag(handle, another, null));

    assertEquals(true, refused.get("lastLook"));
    assertEquals("0".repeat(64), ((Map<?, ?>) refused.get("expected")).get("hash"));

    // And one that is, is dropped.
    Map<String, Object> both =
        map(
            "query",
            canvas,
            "at",
            List.of(50, 60),
            "size",
            SIZE,
            "seen",
            map("region", AROUND, "hash", atRest, "atRelease", atRest));

    assertTrue(drag(handle, both, null).containsKey("dropped"));
  }

  // By events too, nothing may repaint between the last look at the far end and the release.
  @Test
  void byEventsTheFarEndIsLookedAtOnceMoreBetweenTheLastMoveAndTheRelease() throws ToolException {
    Map<String, Object> held = held();

    // The brush's own listener repaints the canvas on the first move of the drag: after the look
    // that planned
    // the drag, and before the release.
    Map<?, ?> refused =
        assertFails(Code.AMBIGUOUS, () -> drag(map("name", "brush"), held, "events"));

    assertEquals(true, refused.get("lastLook"));
    assertEquals(false, refused.get("escape"));
    assertEquals(4, ((List<?>) refused.get("sent")).size());

    // The button the brush was told went down came up where it went down, and nowhere near the
    // canvas.
    assertEquals(2, heardByTheBrush.size(), heardByTheBrush.toString());
    assertEquals(
        heardByTheBrush.get(0).replace("pressed", "released"),
        heardByTheBrush.get(1),
        heardByTheBrush.toString());
  }

  private Map<String, Object> drag(Map<String, Object> from, Map<String, Object> to, String method)
      throws ToolException {

    return method == null
        ? driver.perform(arguments("action", "drag", "query", from, "to", to))
        : driver.perform(arguments("action", "drag", "query", from, "to", to, "method", method));
  }
}
