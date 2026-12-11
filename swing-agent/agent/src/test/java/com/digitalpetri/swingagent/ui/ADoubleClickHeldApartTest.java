package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Canvas;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.Timer;
import javax.swing.TransferHandler;
import javax.swing.tree.DefaultMutableTreeNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * A double click by real input whose presses arrive further apart than the display's double-click
 * time, as they do on a busy machine: what the application's listeners see, and what the agent does
 * about it, sent as a hand would and held apart.
 *
 * <p>Real input moves the pointer of whatever display it is on. So these run only on the display of
 * the windowed tests' container, {@code ./gradlew :swing-agent:agent:testOnDisplay}: the build
 * leaves them out, and a headless JVM skips them. The presses are held apart by the one setting
 * that only a test in this package can reach, {@link RobotInput#RobotInput(int)}.
 */
@Tag("display")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ADoubleClickHeldApartTest {

  /** Longer than AWT's own double-click time on X11, which is 500 ms where nothing says. */
  private static final int HELD_APART_MS = 650;

  /** Sent as a hand would. */
  private static final int WHOLE = 0;

  /**
   * The time each call is given unless a test says: more than the agent's default, as a client
   * gives a call on a busy machine, since what these tests ask of is not the time.
   */
  private static final int TIMEOUT_MS = 15_000;

  /** Every press and click the window's components heard, in order: {@code press1@pad}. */
  private final List<String> heard = new CopyOnWriteArrayList<>();

  private final AWTEventListener listening =
      event -> {
        if (event instanceof MouseEvent mouse
            && (mouse.getID() == MouseEvent.MOUSE_PRESSED
                || mouse.getID() == MouseEvent.MOUSE_CLICKED)) {
          Component on = mouse.getComponent();

          heard.add(
              (mouse.getID() == MouseEvent.MOUSE_PRESSED ? "press" : "click")
                  + mouse.getClickCount()
                  + "@"
                  + (on.getName() != null ? on.getName() : on.getClass().getSimpleName()));
        }
      };

  private JFrame frame;

  /** What a call answered, or the error it failed with; and what the window then said of itself. */
  private record Outcome(
      Map<?, ?> answer, boolean failed, String state, List<String> heard, long tookMs) {

    Map<?, ?> apart() {
      return (Map<?, ?>) answer.get("apart");
    }

    @Override
    public String toString() {
      return (failed ? "FAILED " : "OK ")
          + answer
          + " | "
          + state
          + " | heard "
          + heard
          + " | took "
          + tookMs
          + " ms";
    }
  }

  @BeforeAll
  static void onlyOnADisplay() {
    assumeFalse(GraphicsEnvironment.isHeadless(), "real input needs a display of the tests' own");
  }

  @BeforeEach
  void listen() {
    Toolkit.getDefaultToolkit().addAWTEventListener(listening, AWTEvent.MOUSE_EVENT_MASK);
  }

  @AfterEach
  void closeEverything() throws Exception {
    Toolkit.getDefaultToolkit().removeAWTEventListener(listening);

    closeWindows();
  }

  // On a real display: a component of the application's own reads the display's count, so its
  // double click is completed.
  @Test
  void aPadNobodyKnowsIsCompletedAndSaysSo() throws Exception {
    Outcome whole = doubleClick(WHOLE, content -> pad("pad", content), "query", map("name", "pad"));

    assertFalse(whole.answer().containsKey("apart"), whole.toString());
    assertEquals(List.of("press1@pad", "click1@pad", "press2@pad", "click2@pad"), whole.heard());

    Outcome apart =
        doubleClick(HELD_APART_MS, content -> pad("pad", content), "query", map("name", "pad"));

    assertEquals("robot", apart.answer().get("method"));
    assertEquals(
        List.of("press1@pad", "click1@pad", "press1@pad", "click1@pad", "press2@pad", "click2@pad"),
        apart.heard(),
        apart.toString());
    assertEquals(List.of(1, 1), apart.apart().get("clickCounts"));
    assertEquals(List.of(2), apart.apart().get("completed"));
    assertEquals(500, apart.apart().get("multiClickMs"));
    assertEquals("time", apart.apart().get("reason"));
    assertTrue(
        (Long) ((List<?>) apart.apart().get("gapsMs")).get(0) >= HELD_APART_MS, apart.toString());
  }

  // On a real display: the completion carries the right button.
  @Test
  void aRightDoubleClickHeldApartIsCompletedWithTheRightButton() throws Exception {
    List<Boolean> popupTriggers = new CopyOnWriteArrayList<>();

    Outcome apart =
        doubleClick(
            HELD_APART_MS,
            content -> {
              addPad("pad", content)
                  .addMouseListener(
                      new MouseAdapter() {
                        @Override
                        public void mousePressed(MouseEvent e) {
                          popupTriggers.add(
                              e.getButton() == MouseEvent.BUTTON3 && e.isPopupTrigger());
                        }
                      });

              return () -> "-";
            },
            "query",
            map("name", "pad"),
            "button",
            "right");

    assertEquals(List.of(2), apart.apart().get("completed"), apart.toString());
    assertEquals(3, popupTriggers.size(), apart.toString());

    // As the display sends a right press on X11, the completing one is a popup trigger too.
    assertEquals(popupTriggers.get(0), popupTriggers.get(2), popupTriggers.toString());
  }

  // On a real display: a tree's node opens whether or not the presses were held apart.
  @Test
  void aTreesNodeOpensEitherWay() throws Exception {
    for (int held : new int[] {WHOLE, HELD_APART_MS}) {
      Outcome outcome =
          doubleClick(
              held,
              content -> tree(content),
              "query",
              map("name", "tree"),
              "path",
              List.of("Plant", "Line 1"));

      assertEquals("opened=true", outcome.state(), outcome.toString());
      assertEquals(
          held == WHOLE ? null : List.of(2),
          outcome.answer().containsKey("apart") ? outcome.apart().get("completed") : null,
          outcome.toString());
    }
  }

  // On a real display: a native peer never sees the events a completion would send.
  @Test
  void aComponentWithANativePeerIsRefusedWhereHeldApart() throws Exception {
    Outcome apart =
        doubleClick(
            HELD_APART_MS,
            content -> {
              Canvas canvas = new Canvas();
              canvas.setName("canvas");
              canvas.setBackground(Color.CYAN);
              canvas.addMouseListener(new MouseAdapter() {});
              content.add(canvas, BorderLayout.CENTER);

              return () -> "-";
            },
            "query",
            map("name", "canvas"));

    assertRefused(apart, "native_peer");
    assertEquals(
        List.of("press1@canvas", "click1@canvas", "press1@canvas", "click1@canvas"), apart.heard());
  }

  // On a real display: two clicks asked for are two clicks, and are not completed into a double
  // click.
  @Test
  void twoClicksOnATreesNodeStayTwoClicks() throws Exception {
    Supplier<String> state = show(content -> tree(content));
    SwingDriver driver = new SwingDriver(Roots.WINDOWS, new RobotInput());

    heard.clear();

    for (int click = 0; click < 2; click++) {
      driver.perform(
          arguments(
              "action", "click", "query", map("name", "tree"), "path", List.of("Plant", "Line 1")));
    }

    settle(150);

    assertEquals(List.of("press1@tree", "click1@tree", "press1@tree", "click1@tree"), heard);
    assertEquals("opened=false", onEventThread(state::get));
  }

  // On a real display: once one press has arrived the rest are waited for to the call's own time.
  @Test
  void aDoubleClickWhoseFirstPressHoldsTheEventThreadIsWaitedForToTheCallsOwnTime()
      throws Exception {
    Outcome whole =
        doubleClick(
            WHOLE,
            content -> {
              JPanel pad = addPad("pad", content);
              boolean[] slept = {false};

              pad.addMouseListener(
                  new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                      if (!slept[0]) {
                        slept[0] = true;
                        pause(1000);
                      }
                    }
                  });

              return () -> "-";
            },
            "query",
            map("name", "pad"));

    assertFalse(whole.failed(), whole.toString());
    assertEquals(List.of("press1@pad", "click1@pad", "press2@pad", "click2@pad"), whole.heard());
  }

  // A second click sent late, after the call's time could no longer hold the wait, became a double
  // click.
  @Test
  void aSecondClickThatCannotWaitOutTheDisplaysTimeInItsOwnCallIsRefusedAndNotSent()
      throws Exception {
    Supplier<String> state = show(content -> pad("pad", content));

    // The clock by which the agent tells how long ago it pressed stands still: to it, the second
    // click comes no time after the first, however long a busy machine takes between the two.
    // Then it would wait the whole of the display's time and 50 ms, more than the call has.
    AtomicLong still = new AtomicLong(System.nanoTime());
    RobotInput input = new RobotInput();
    input.clockForTheLastPress(still::get);

    SwingDriver driver = new SwingDriver(Roots.WINDOWS, input);

    heard.clear();

    driver.perform(arguments("action", "click", "query", map("name", "pad")));

    ToolException refused =
        assertThrows(
            ToolException.class,
            () ->
                driver.perform(
                    arguments("action", "click", "query", map("name", "pad"), "timeout_ms", 500)));

    settle(150);

    assertEquals(ToolException.Code.INVALID_ARGUMENT, refused.code(), refused.getMessage());
    assertEquals(550L, refused.detail("neededMs"), String.valueOf(refused.toJson()));
    assertEquals(false, refused.detail("sent"), String.valueOf(refused.toJson()));
    assertNotNull(refused.detail("target"), "made after the target was found, it names it");
    assertEquals(List.of("press1@pad", "click1@pad"), heard, "a press was sent all the same");
    assertNotNull(onEventThread(state::get));

    // Given the time, the second click waits and is a click.
    heard.clear();

    driver.perform(arguments("action", "click", "query", map("name", "pad")));

    settle(150);

    assertEquals(List.of("press1@pad", "click1@pad"), heard);
  }

  // A press sent after the call's time was up acted for a caller already told it had failed.
  @Test
  void noPressIsSentOnceTheCallsTimeIsUp() throws Exception {
    // The pause between the two presses lasts until the call's time is up.
    RobotInput input = new RobotInput();
    input.pauseBetweenPresses((robot, deadline) -> {
      while (!deadline.hasPassed()) {
        pause(10);
      }
    });

    Outcome outcome =
        doubleClickBy(
            input, content -> pad("pad", content), "query", map("name", "pad"), "timeout_ms", 600);

    assertTrue(outcome.failed(), outcome.toString());
    assertEquals("edt_timeout", outcome.answer().get("code"), outcome.toString());
    assertEquals(true, outcome.answer().get("started"), outcome.toString());
    assertEquals(2, outcome.answer().get("expected"), outcome.toString());
    assertEquals(1, outcome.answer().get("sent"), outcome.toString());
    assertNotNull(outcome.answer().get("stuckAt"), outcome.toString());
    assertEquals(List.of("press1@pad", "click1@pad"), outcome.heard());
  }

  /**
   * Last of all, since a drag begun at a press leaves the display's next presses to whatever it
   * leaves behind: measured, the next test's second press never came.
   */
  @Test
  @Order(Integer.MAX_VALUE)
  void restOfThePressesThatAreNotComingAreSaidSoWithoutWaitingTheCallsWholeTime() throws Exception {
    Outcome outcome =
        doubleClick(
            WHOLE,
            content -> {
              JLabel label = new JLabel("Drag me: the drag begins at the press");
              label.setName("dragged");
              label.setTransferHandler(new TransferHandler("text"));
              label.addMouseListener(
                  new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                      label.getTransferHandler().exportAsDrag(label, e, TransferHandler.COPY);
                    }
                  });
              content.add(label, BorderLayout.NORTH);

              return () -> "-";
            },
            "query",
            map("name", "dragged"));

    // A drag begun at the first press takes the pointer, and the second never comes to this JVM.
    // The call says so once the event thread has taken a turn after the toolkit's allowance, and
    // does not wait out its time, which would end it as edt_timeout.
    assertTrue(outcome.failed(), outcome.toString());
    assertEquals("input_not_delivered", outcome.answer().get("code"), outcome.toString());
    assertEquals(true, outcome.answer().get("started"), "presses were sent: " + outcome);
    assertEquals(2, outcome.answer().get("expected"), outcome.toString());
    assertEquals(1, outcome.answer().get("received"), outcome.toString());
  }

  // A fixed wait for the first press failed above a load of about 100.
  @Test
  void aFirstPressTheToolkitHandsOverLateIsWaitedForAsLongAsTheCallCan() throws Exception {
    // The toolkit's thread is kept from the display for two seconds from before the call, so that
    // both presses reach the application late: later than the second and a half real input was
    // always waited for. The call has 15 s, and waits until a tenth of it is left.
    ToolkitHold hold = new ToolkitHold(2_000);
    Supplier<String> state =
        show(content -> {
          List<String> opened = new CopyOnWriteArrayList<>();

          JPanel pad = addPad("pad", content);
          pad.addMouseListener(
              new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                  if (e.getClickCount() == 2) {
                    opened.add("pad");
                  }
                }
              });

          return () -> "opened=" + opened;
        });

    hold.begin();

    Outcome outcome = ask(WHOLE, state, "query", map("name", "pad"));

    hold.awaitTheEnd();

    assertFalse(outcome.failed(), outcome.toString());
    assertEquals("opened=[pad]", outcome.state(), outcome.toString());
  }

  // The rest of a click's presses are waited for in proportion to the call's time.
  @Test
  void theRestOfAClickHasTheLongerToComeTheLongerTheCallHas() throws Exception {
    // The toolkit's thread is kept from the display for a while from the first press, as a machine
    // that does not run it keeps it: the second press reaches the application that much later. The
    // toolkit is allowed two seconds, or a fifth of the call's time where that is more.
    record Case(int notRunMs, int timeoutMs, boolean inTime) {}

    for (Case asked : List.of(new Case(2400, 15_000, true), new Case(2400, 5_000, false))) {

      // Once the first press has reached the application, the toolkit is kept from the display,
      // and then the second press is sent.
      ToolkitHold hold = new ToolkitHold(asked.notRunMs());
      RobotInput input = new RobotInput();

      input.pauseBetweenPresses((robot, deadline) -> {
        while (!heard.contains("press1@pad") && !deadline.hasPassed()) {
          pause(5);
        }

        hold.begin();
      });

      Outcome outcome =
          doubleClickBy(
              input,
              content -> {
                List<String> opened = new CopyOnWriteArrayList<>();

                JPanel pad = addPad("pad", content);
                pad.addMouseListener(
                    new MouseAdapter() {
                      @Override
                      public void mouseClicked(MouseEvent e) {
                        if (e.getClickCount() == 2) {
                          opened.add("pad");
                        }
                      }
                    });

                return () -> "opened=" + opened;
              },
              "query",
              map("name", "pad"),
              "timeout_ms",
              asked.timeoutMs());

      hold.awaitTheEnd();

      if (asked.inTime()) {
        assertFalse(outcome.failed(), asked + ": " + outcome);
        assertEquals("opened=[pad]", outcome.state(), asked + ": " + outcome);
      } else {
        // Then the second press comes after the answer: the stated limit, which the answer warns
        // of with "started".
        assertTrue(outcome.failed(), asked + ": " + outcome);
        assertEquals("input_not_delivered", outcome.answer().get("code"), asked + ": " + outcome);
        assertEquals(true, outcome.answer().get("started"), asked + ": " + outcome);
        assertEquals(1, outcome.answer().get("received"), asked + ": " + outcome);
      }
    }
  }

  // A second press that opens a modal dialog is answered at the allowance, not at the end of the
  // call's time.
  @Test
  void aPressThatOpensAModalDialogInItsOwnHandlingIsAnsweredOneWay() throws Exception {
    // The dialog blocks the window, and AWT drops what the display sends it after that: the
    // second press where the first opens the dialog, the second's release where the second does.
    // Neither comes, and each is said once the toolkit's allowance is past, not at the call's end.
    for (int which : new int[] {1, 2}) {
      int opening = which;

      Outcome outcome =
          doubleClick(
              which == 1 ? WHOLE : HELD_APART_MS,
              content -> {
                JPanel pad = addPad("pad", content);
                int[] presses = {0};

                pad.addMouseListener(
                    new MouseAdapter() {
                      @Override
                      public void mousePressed(MouseEvent e) {
                        if (++presses[0] == opening) {
                          JDialog dialog = new JDialog(frame, "Sure?", true);
                          dialog.setBounds(
                              frame.getX() + frame.getWidth() + 10, frame.getY(), 160, 90);

                          // It closes itself after the answer so that the test goes on.
                          Timer closing = new Timer(3_500, tick -> dialog.dispose());
                          closing.setRepeats(false);
                          closing.start();

                          dialog.setVisible(true);
                        }
                      }
                    });

                return () -> "-";
              },
              "query",
              map("name", "pad"));

      assertTrue(outcome.failed(), outcome.toString());
      assertEquals("input_not_delivered", outcome.answer().get("code"), outcome.toString());

      if (which == 1) {
        assertEquals(1, outcome.answer().get("received"), outcome.toString());
      } else {
        assertRefused(outcome, "not_finished");
      }
    }
  }

  // ---- helpers

  private static void assertRefused(Outcome outcome, String why) {
    assertTrue(outcome.failed(), outcome.toString());
    assertEquals("input_not_delivered", outcome.answer().get("code"), outcome.toString());
    assertEquals(why, outcome.answer().get("why"), outcome.toString());
    assertEquals(true, outcome.answer().get("started"), "the presses were sent: " + outcome);
    assertNull(((Map<?, ?>) outcome.answer().get("apart")).get("completed"), outcome.toString());
  }

  /**
   * Keeps the toolkit's thread from the display for a while, as a machine that does not run it
   * keeps it: on that thread, with the toolkit's lock let go, so that no other thread is kept. It
   * reaches into the X11 toolkit, which the display tests' JVM opens to them.
   */
  private static final class ToolkitHold {

    private final int forMs;
    private final CountDownLatch begun = new CountDownLatch(1);
    private final CountDownLatch ended = new CountDownLatch(1);

    ToolkitHold(int forMs) {
      this.forMs = forMs;
    }

    /** Has the toolkit's thread take the hold, and returns once it has. */
    void begin() {
      try {
        Method lock = Class.forName("sun.awt.SunToolkit").getMethod("awtLock");
        Method unlock = Class.forName("sun.awt.SunToolkit").getMethod("awtUnlock");
        Method schedule =
            Class.forName("sun.awt.X11.XToolkit")
                .getDeclaredMethod("schedule", Runnable.class, long.class);

        schedule.setAccessible(true);

        Runnable held =
            () -> {
              try {
                unlock.invoke(null);
                begun.countDown();

                try {
                  Thread.sleep(forMs);
                } finally {
                  lock.invoke(null);
                  ended.countDown();
                }
              } catch (ReflectiveOperationException | InterruptedException e) {
                throw new IllegalStateException(e);
              }
            };

        schedule.invoke(null, held, 1L);

        if (!begun.await(10, TimeUnit.SECONDS)) {
          throw new IllegalStateException("the toolkit's thread did not take the hold");
        }
      } catch (ReflectiveOperationException | InterruptedException e) {
        throw new IllegalStateException(e);
      }
    }

    void awaitTheEnd() throws InterruptedException {
      assertTrue(ended.await(forMs + 10_000L, TimeUnit.MILLISECONDS), "the hold did not end");
    }
  }

  /** Shows a window, double clicks what the arguments name, held apart as asked, and says. */
  private Outcome doubleClick(
      int held, Function<JPanel, Supplier<String>> build, Object... namesAndValues)
      throws Exception {
    Supplier<String> state = show(build);

    return ask(held, state, namesAndValues);
  }

  /** Shows a window, and double clicks what the arguments name by the real input given. */
  private Outcome doubleClickBy(
      RobotInput input, Function<JPanel, Supplier<String>> build, Object... namesAndValues)
      throws Exception {
    Supplier<String> state = show(build);

    return ask(input, "by a test's own input: ", state, namesAndValues);
  }

  private Outcome ask(int held, Supplier<String> state, Object... namesAndValues) throws Exception {
    return ask(
        new RobotInput(held), held == WHOLE ? "whole: " : "held apart: ", state, namesAndValues);
  }

  private Outcome ask(
      RobotInput input, String how, Supplier<String> state, Object... namesAndValues)
      throws Exception {
    List<Object> asked = new ArrayList<>(List.of("action", "double_click"));
    asked.addAll(List.of(namesAndValues));

    if (!asked.contains("timeout_ms")) {
      asked.addAll(List.of("timeout_ms", TIMEOUT_MS));
    }

    heard.clear();

    Map<?, ?> answer;
    boolean failed;
    long began = System.nanoTime();

    try {
      answer = new SwingDriver(Roots.WINDOWS, input).perform(arguments(asked.toArray()));
      failed = false;
    } catch (ToolException e) {
      answer = (Map<?, ?>) e.toJson().get("error");
      failed = true;
    }

    long tookMs = (System.nanoTime() - began) / 1_000_000;

    settle(150);

    Outcome outcome =
        new Outcome(
            new LinkedHashMap<>(answer),
            failed,
            onEventThread(state::get),
            List.copyOf(heard),
            tookMs);

    System.out.println(how + outcome);

    closeWindows();

    return outcome;
  }

  private Supplier<String> show(Function<JPanel, Supplier<String>> build) throws Exception {
    Supplier<String> state =
        onEventThread(() -> {
          frame = new JFrame("Held apart");
          frame.setName("heldApart");
          frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

          JPanel content = new JPanel(new BorderLayout());
          frame.setContentPane(content);
          frame.setSize(420, 300);
          frame.setLocation(100, 100);

          Supplier<String> said = build.apply(content);

          frame.setVisible(true);
          frame.toFront();

          return said;
        });

    // Real input goes to whatever is in front, so the window is in front before anything is sent.
    long until = System.nanoTime() + 15_000_000_000L;

    while (!onEventThread(() -> frame.isActive())) {
      assertTrue(System.nanoTime() < until, "the window did not become the active one");

      Thread.sleep(50);
    }

    // The display counts a press on from the one before it, so the last window's are left behind.
    Thread.sleep(600);

    return state;
  }

  private void closeWindows() throws Exception {
    boolean hadWindows =
        onEventThread(() -> {
          Window[] windows = Window.getWindows();
          for (Window window : windows) {
            window.dispose();
          }

          return windows.length > 0;
        });

    if (hadWindows) {
      Thread.sleep(100);
    }
  }

  /** Puts a pad in the middle of the window, one that listens for the mouse, and returns it. */
  private static JPanel addPad(String name, JPanel content) {
    JPanel pad = new JPanel();
    pad.setName(name);
    pad.setBackground(Color.ORANGE);
    pad.setPreferredSize(new Dimension(200, 120));
    pad.addMouseListener(new MouseAdapter() {});
    content.add(pad, BorderLayout.CENTER);

    return pad;
  }

  /** A window with a pad and nothing else to say. */
  private static Supplier<String> pad(String name, JPanel content) {
    addPad(name, content);

    return () -> "-";
  }

  private static Supplier<String> tree(JPanel content) {
    DefaultMutableTreeNode plant = new DefaultMutableTreeNode("Plant");
    DefaultMutableTreeNode line = new DefaultMutableTreeNode("Line 1");
    line.add(new DefaultMutableTreeNode("Motor A"));
    plant.add(line);
    plant.add(new DefaultMutableTreeNode("Line 2"));

    JTree tree = new JTree(plant);
    tree.setName("tree");
    content.add(new JScrollPane(tree), BorderLayout.CENTER);

    return () -> "opened=" + tree.isExpanded(1);
  }

  private static void settle(int millis) throws Exception {
    Thread.sleep(millis);
    onEventThread(() -> null);
  }

  private static void pause(int millis) {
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
