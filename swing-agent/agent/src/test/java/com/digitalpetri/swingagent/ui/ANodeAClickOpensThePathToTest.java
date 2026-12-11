package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Results.object;
import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Graphics;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.text.Position;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A double click by real input on a tree's node whose path is closed: the call opens the path, and
 * says when the node was in view and when its first press went. Held to the frames a robot takes of
 * the node's place on the display all through the call, as a video of a run takes them.
 *
 * <ul>
 *   <li>Every frame taken before the tree painted the open branch shows the place as it was before
 *       the call: the node is not there. The moment in view is not before that paint.
 *   <li>Every frame taken after the moment the call says the node was in view, and before the
 *       moment it says its first press went, shows the node at its place, and not yet pressed.
 * </ul>
 *
 * <p>The tree paints the open branch in Swing's own turn, and the agent takes the moment in view
 * later, in its look before the press, once the toolkit has sent what was painted to the display: a
 * frame taken between may show the node, or not yet. The test says how long that was. The
 * application holds its event thread a while once the path is open, as a busy one does, so that the
 * stretch between the two moments holds frames.
 *
 * <p>Real input moves the pointer of whatever display it is on, and frames are read from the
 * display. So this runs only on the display of the windowed tests' container, {@code ./gradlew
 * :swing-agent:agent:testOnDisplay}: the build leaves it out, and a headless JVM skips it.
 */
@Tag("display")
class ANodeAClickOpensThePathToTest {

  /** A node under a branch the tree shows closed: the last branch, so the node comes below it. */
  private static final List<String> PIZZA = List.of("JTree", "food", "pizza");

  /** How many rows the tree shows with its three branches closed. */
  private static final int CLOSED = 4;

  /** How long the application holds its event thread once a branch has been opened. */
  private static final long HELD_MS = 150;

  /**
   * How far the test may place a moment the answer gives before the agent's own: the test takes the
   * call's start a moment before the agent does, and the answer rounds to a millisecond. A JVM's
   * first call has begun up to 13.5 ms after the test took it, in the container, and a later one
   * within a fraction of a millisecond: so the call that is measured comes second.
   */
  private static final long SLACK_NANOS = 5_000_000;

  private final SwingDriver driver = new SwingDriver(Roots.WINDOWS, new RobotInput());

  /** When the tree opened a branch, by {@link System#nanoTime()}: inside the agent's turn. */
  private final AtomicLong opened = new AtomicLong();

  /** When the tree first painted itself with a branch open. */
  private final AtomicLong painted = new AtomicLong();

  /** When the work that opening a branch set going began: once the agent's turn was over. */
  private final AtomicLong heldFrom = new AtomicLong();

  private JTree tree;

  /** Where on the display the node comes once its branch is open: what the frames are taken of. */
  private Rectangle place;

  @BeforeAll
  static void onlyOnADisplay() {
    assumeFalse(GraphicsEnvironment.isHeadless(), "reading the display needs one of its own");
  }

  @BeforeEach
  void show() throws Exception {
    onEventThread(() -> {
      tree =
          new JTree() {
            @Override
            protected void paintComponent(Graphics g) {
              super.paintComponent(g);

              if (getRowCount() > CLOSED) {
                painted.compareAndSet(0, System.nanoTime());
              }
            }
          };
      tree.setName("tree");

      JScrollPane scrolled = new JScrollPane(tree);
      scrolled.setPreferredSize(new Dimension(240, 220));

      JFrame frame = new JFrame("Plant");
      frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
      frame.getContentPane().add(scrolled, BorderLayout.CENTER);
      frame.pack();
      frame.setLocation(100, 100);
      frame.setVisible(true);
      frame.toFront();

      return null;
    });

    // Up and placed: the window manager may move a window after it is shown.
    Thread.sleep(500);

    // Where the node comes once its branch is open, read with the branch opened and closed again.
    place =
        onEventThread(() -> {
          TreePath food = tree.getNextMatch("food", 0, Position.Bias.Forward);

          tree.expandPath(food);

          Rectangle row = tree.getRowBounds(tree.getRowForPath(food) + 2);
          Point corner = row.getLocation();
          SwingUtilities.convertPointToScreen(corner, tree);

          tree.collapsePath(food);

          return new Rectangle(corner.x, corner.y, row.width, row.height);
        });

    // A busy application: what opening a branch sets going holds the event thread a while.
    onEventThread(() -> {
      tree.addTreeExpansionListener(
          new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
              opened.compareAndSet(0, System.nanoTime());

              EventQueue.invokeLater(() -> {
                heldFrom.compareAndSet(0, System.nanoTime());
                hold(HELD_MS);
              });
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {}
          });

      return null;
    });

    // The branch painted closed again, before anything is filmed.
    Thread.sleep(100);
    onEventThread(() -> null);

    painted.set(0);
  }

  @AfterEach
  void closeEverything() throws Exception {
    onEventThread(() -> null);

    onEventThread(() -> {
      for (Window window : Window.getWindows()) {
        window.dispose();
      }

      return null;
    });
  }

  // A caller cuts a video by the moments an answer gives: every frame between them must show the
  // node there and unpressed.
  @Test
  void theNodeIsAtItsPlaceFromTheMomentInViewAndUnpressedUntilTheFirstPress() throws Exception {
    assertEquals(CLOSED, onEventThread(() -> tree.getRowCount()), "three branches, closed");

    Arguments arguments =
        arguments("action", "double_click", "query", map("name", "tree"), "path", PIZZA);

    // A first call, which the JVM takes longer to begin, selects the tree's root.
    driver.perform(
        arguments(
            "action",
            "select",
            "query",
            map("name", "tree"),
            "path",
            List.of("JTree"),
            "method",
            "component"));
    onEventThread(() -> null);

    Frame before = Frame.take(new Robot(), place);

    List<Frame> frames = new CopyOnWriteArrayList<>();
    AtomicBoolean filming = new AtomicBoolean(true);
    Thread camera = new Thread(() -> film(frames, filming), "camera");

    camera.start();
    Thread.sleep(100);

    long began = System.nanoTime();
    Map<String, Object> answer = driver.perform(arguments);

    Thread.sleep(100);
    filming.set(false);
    camera.join();

    onEventThread(() -> null);
    Frame after = Frame.take(new Robot(), place);

    assertEquals("robot", answer.get("method"));
    assertEquals(
        List.of(place.x, place.y, place.width, place.height),
        object(answer.get("item")).get("bounds"),
        "the node is where it was read to come");
    assertFalse(before.same(after), "the node shows otherwise once it is pressed");

    long inView = began + millis(answer.get("inViewAfterMs")) * 1_000_000;
    long pressed = began + millis(answer.get("actedAfterMs")) * 1_000_000;
    long paintedAt = painted.get();

    // The first frame that shows the node, read off the frames themselves.
    long shown =
        frames.stream()
            .filter(taken -> !taken.same(before))
            .mapToLong(Frame::began)
            .min()
            .orElse(Long.MAX_VALUE);

    System.out.println(
        "a node a double click opened the path to, from the call's start: the branch opened at "
            + micros(opened.get() - began)
            + ", the tree painted it open at "
            + micros(paintedAt - began)
            + ", the first frame that shows the node was begun at "
            + micros(shown - began)
            + ", the call says in view at "
            + micros(inView - began)
            + " and the first press at "
            + micros(pressed - began)
            + ", and the agent's turn was over at "
            + micros(heldFrom.get() - began)
            + "; "
            + frames.size()
            + " frames; answer "
            + answer);

    assertTrue(paintedAt != 0, "the call opened the branch and the tree painted it");
    assertTrue(inView + SLACK_NANOS >= paintedAt, "in view before the tree painted the node");

    int beforeThePaint = 0;
    int between = 0;

    for (Frame taken : frames) {
      if (taken.ended() < paintedAt) {
        beforeThePaint++;

        assertTrue(taken.same(before), "a frame from before the tree painted it shows the node");
      }

      if (taken.began() > inView + SLACK_NANOS && taken.ended() < pressed) {
        between++;

        assertFalse(taken.same(before), "a frame after the moment in view has no node");
        assertFalse(taken.same(after), "a frame before the first press shows it pressed");
      }
    }

    assertTrue(beforeThePaint > 0, "no frame was taken before the paint");
    assertTrue(between > 0, "no frame was taken between the two moments");
  }

  /** Takes frames of the node's place, one after another, until told to stop. */
  private void film(List<Frame> frames, AtomicBoolean filming) {
    try {
      Robot camera = new Robot();

      while (filming.get()) {
        frames.add(Frame.take(camera, place));
      }
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * A picture of part of the display and when it was taken: begun and ended, by {@link
   * System#nanoTime()}, since a picture takes a moment to read.
   */
  private record Frame(long began, long ended, int[] pixels) {

    static Frame take(Robot robot, Rectangle area) {
      long began = System.nanoTime();
      BufferedImage image = robot.createScreenCapture(area);
      long ended = System.nanoTime();

      return new Frame(
          began, ended, image.getRGB(0, 0, area.width, area.height, null, 0, area.width));
    }

    /** Whether this frame shows what another shows. */
    boolean same(Frame other) {
      return Arrays.equals(pixels, other.pixels);
    }
  }

  private static String micros(long nanos) {
    return nanos / 1_000 + " µs";
  }

  private static long millis(Object value) {
    assertNotNull(value, "the answer says the moment");

    return ((Number) value).longValue();
  }

  private static void hold(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static <T> T onEventThread(Callable<T> work) throws Exception {
    List<T> result = new ArrayList<>(1);

    try {
      EventQueue.invokeAndWait(() -> {
        try {
          result.add(work.call());
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
      });
    } catch (InvocationTargetException e) {
      throw new AssertionError("the event thread failed", e.getCause());
    }

    return result.get(0);
  }
}
