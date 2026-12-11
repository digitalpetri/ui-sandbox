package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Window;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A picture of the display taken the moment a call's answer comes in, as a caller may take one
 * after each call: it shows what the call did, for an action and for a plugin's tool for fixtures,
 * because the call is answered after the event thread has painted it and the toolkit has sent the
 * paint to the display. The swatch's new colour is set in work that the call left queued on the
 * event thread, where an answer that left as the call's own work ended would come before it.
 *
 * <p>The display is read through {@link Robot}, which reads what the display shows, so these run
 * only on the display of the windowed tests' container, {@code ./gradlew
 * :swing-agent:agent:testOnDisplay}: the build leaves them out, and a headless JVM skips them.
 */
@Tag("display")
class APictureTakenAsTheAnswerComesTest {

  /** What the swatch shows before a call. */
  private static final Color BEFORE = new Color(0x1E5AA0);

  /** What the work a call leaves queued has the swatch show. */
  private static final Color AFTER = new Color(0xE6A01E);

  /**
   * How long queued work holds the event thread before it sets the colour, where the turn is still
   * taken: under its bound, and so long that a picture taken as an answer comes in, with no turn
   * waited for, is taken before the colour is set.
   */
  private static final int HELD_UNDER_THE_BOUND_MS = 150;

  /**
   * How long the first piece of a chain of work holds the event thread, so that the turn is queued
   * behind the second piece before that piece runs. Work queued on an idle event thread runs at
   * once, and a chain of it would run to its end before the answer's turn was asked for.
   */
  private static final int GATE_MS = 100;

  /**
   * How long each later piece of a chain holds the event thread before it queues the next: long
   * enough that the thread which waits for a turn asks for the next one while the piece still runs,
   * so that each turn finds one piece behind it. With no hold, the event thread runs a whole chain
   * while that thread wakes, and one turn finds it ended.
   */
  private static final int STEP_MS = 20;

  private final SwingDriver driver = new SwingDriver(Roots.WINDOWS, new RobotInput());

  /** What the window's button does when it is pressed. */
  private volatile Runnable onPress = () -> {};

  private Robot display;
  private JFrame frame;
  private JPanel swatch;

  /**
   * The middle of the swatch on the display, read once the window is up. A picture is read there
   * with no question to the event thread, which would wait for the work a call queued and so be
   * taken after it.
   */
  private Point middle;

  @BeforeAll
  static void onlyOnADisplay() {
    assumeFalse(GraphicsEnvironment.isHeadless(), "reading the display needs one of its own");
  }

  @BeforeEach
  void show() throws Exception {
    display = new Robot();

    onEventThread(() -> {
      swatch = new JPanel();
      swatch.setName("swatch");
      swatch.setBackground(BEFORE);
      swatch.setPreferredSize(new Dimension(200, 120));

      JButton act = new JButton("Act");
      act.setName("act");
      act.addActionListener(event -> onPress.run());

      frame = new JFrame("Paint");
      frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
      frame.getContentPane().add(swatch, BorderLayout.CENTER);
      frame.getContentPane().add(act, BorderLayout.SOUTH);
      frame.pack();
      frame.setLocation(100, 100);
      frame.setVisible(true);
      frame.toFront();

      return null;
    });

    awaitShown(BEFORE, "the swatch did not show its first colour");

    middle =
        onEventThread(() -> {
          Point at = swatch.getLocationOnScreen();
          at.translate(swatch.getWidth() / 2, swatch.getHeight() / 2);

          return at;
        });

    assertEquals(BEFORE, shown(), "the swatch is not where it was read to be");
  }

  @AfterEach
  void closeEverything() throws Exception {
    // Whatever a test left queued has run before the window goes.
    onEventThread(() -> null);

    onEventThread(() -> {
      for (Window window : Window.getWindows()) {
        window.dispose();
      }

      return null;
    });
  }

  // ---- An action

  // Work that holds the event thread under the turn's bound is waited for.
  @Test
  void aColourSetAfterTheEventThreadWasHeldUnderTheBoundIsShownAsTheAnswerComes() throws Exception {

    onPress =
        () ->
            later(() -> {
              hold(HELD_UNDER_THE_BOUND_MS);
              swatch.setBackground(AFTER);
            });

    long took = press();

    assertEquals(AFTER, shown(), "the picture is of the moment before the action's work");
    assertTrue(took >= HELD_UNDER_THE_BOUND_MS, "answered before the work was done: " + took);

    System.out.println(
        "an action's colour, set after "
            + HELD_UNDER_THE_BOUND_MS
            + " ms held: answered after "
            + took
            + " ms");
  }

  // An event thread held past the bound is not waited for: the answer goes without its turn.
  @Test
  void anEventThreadHeldPastTheBoundIsNotWaitedFor() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    onPress =
        () ->
            later(() -> {
              try {
                release.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              swatch.setBackground(AFTER);
            });

    try {
      long took = press();
      Color seen = shown();

      assertTrue(
          took < PaintTurn.MOST_MS + 200,
          "the answer waited for the event thread past the bound: " + took + " ms");
      assertEquals(BEFORE, seen, "the work that holds the event thread had already ended");

      System.out.println("an action whose work holds the event thread: answered after " + took);
    } finally {
      release.countDown();
    }
  }

  // ---- A plugin's tool

  // The test once asked the event thread where the swatch was, which raced the paint: two cases
  // passed without the turn.
  @Test
  void aColourSetByWorkQueuedBehindTheFirstTurnIsShownAsTheAnswerComes() throws Exception {
    // The first turn finds the second piece of work waiting behind it, and is given again.
    long took = timed(() -> driver.callPluginTool("chains", 5_000, null, true, chained(2, 0)));

    assertEquals(AFTER, shown(), "the picture is of the moment before the second piece of work");

    System.out.println("a colour set behind the first turn: answered after " + took + " ms");
  }

  // The control: without the turn the picture is of the moment before, so the other cases measure
  // something.
  @Test
  void aToolThatIsNotAnsweredAfterThePaintLeavesAPictureOfTheMomentBefore() throws Exception {
    // What every tool did before: what the turn is for, shown where there is none.
    long took =
        timed(() ->
            driver.callPluginTool("paints", 5_000, null, false, queuesAColourHeldUnderTheBound()));

    assertEquals(BEFORE, shown(), "the work was done before the answer came");
    assertTrue(took < HELD_UNDER_THE_BOUND_MS, "the answer waited: " + took + " ms");

    awaitShown(AFTER, "the work the tool queued never showed");
  }

  // ---- How

  /**
   * A tool that leaves a chain of work queued: a gate that holds the event thread until the
   * answer's first turn is queued, and then pieces of work, each queued by the one before, the last
   * of which holds the event thread a while and sets the colour.
   */
  private Callable<Map<String, Object>> chained(int pieces, int lastHoldsMs) {
    return () -> {
      later(() -> hold(GATE_MS));
      later(chain(pieces, lastHoldsMs));

      return Map.of();
    };
  }

  /**
   * The first of so many pieces of work, each of which holds the event thread a moment and queues
   * the next.
   */
  private Runnable chain(int pieces, int lastHoldsMs) {
    if (pieces == 1) {
      return () -> {
        hold(lastHoldsMs);
        swatch.setBackground(AFTER);
      };
    }

    Runnable next = chain(pieces - 1, lastHoldsMs);

    return () -> {
      hold(STEP_MS);
      later(next);
    };
  }

  /** A tool that leaves work queued: hold the event thread a while, then set the colour. */
  private Callable<Map<String, Object>> queuesAColourHeldUnderTheBound() {
    return () -> {
      later(() -> {
        hold(HELD_UNDER_THE_BOUND_MS);
        swatch.setBackground(AFTER);
      });

      return Map.of();
    };
  }

  /** Presses the button through the agent's own call, and says how long the call took. */
  private long press() throws Exception {
    return timed(() ->
        driver.perform(
            arguments("action", "click", "query", map("name", "act"), "method", "component")));
  }

  private static long timed(Callable<?> call) throws Exception {
    long began = System.nanoTime();

    call.call();

    return (System.nanoTime() - began) / 1_000_000;
  }

  /**
   * What the display shows at the middle of the swatch, at this moment, asking the event thread
   * nothing.
   */
  private Color shown() {
    return display.getPixelColor(middle.x, middle.y);
  }

  /** Waits until the swatch shows a colour, asking the event thread where it is each time. */
  private void awaitShown(Color colour, String otherwise) throws Exception {
    long until = System.nanoTime() + 10_000_000_000L;

    while (!colour.equals(shownAsTheEventThreadPlacesIt())) {
      assertTrue(System.nanoTime() < until, otherwise + ": " + shownAsTheEventThreadPlacesIt());

      Thread.sleep(50);
    }
  }

  private Color shownAsTheEventThreadPlacesIt() throws Exception {
    Point at =
        onEventThread(() -> {
          Point place = swatch.getLocationOnScreen();
          place.translate(swatch.getWidth() / 2, swatch.getHeight() / 2);

          return place;
        });

    return display.getPixelColor(at.x, at.y);
  }

  private static void later(Runnable work) {
    EventQueue.invokeLater(work);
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
