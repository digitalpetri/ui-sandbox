package com.digitalpetri.swingagent.ui;

import static com.digitalpetri.swingagent.ui.Stage.arguments;
import static com.digitalpetri.swingagent.ui.Stage.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JTextField;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A click by real input into a part of a window that takes a press only once it has the focus, as
 * some docking frameworks do: such a framework consumes a press that lands in a part other than the
 * one with the focus, asks for the focus, and dispatches the press again when the focus comes. It
 * never holds back a release. Where the event thread is busy when the press arrives, the release is
 * on the queue before the press is dispatched again, and what acts on a release after its press
 * hears them the wrong way round.
 *
 * <p>Real input moves the pointer of whatever display it is on, so these run only on the display of
 * the windowed tests' container, as {@link ADoubleClickHeldApartTest} does.
 */
@Tag("display")
class AClickHeldUntilItsPressIsTakenTest {

  /** How long each of the turns that keep the event thread busy takes. */
  private static final int BUSY_TURN_MS = 40;

  /** How many of them follow the pointer's arrival: longer than any click takes to send. */
  private static final int BUSY_TURNS = 6;

  private static final int TIMEOUT_MS = 15_000;

  /** Every press and release the canvas heard, in order, and whether it then acted. */
  private final List<String> canvasHeard = new CopyOnWriteArrayList<>();

  private final List<AWTEventListener> listening = new ArrayList<>();

  private JFrame frame;
  private JComponent canvas;
  private JTextField elsewhere;

  @BeforeAll
  static void onlyOnADisplay() {
    assumeFalse(GraphicsEnvironment.isHeadless(), "real input needs a display of the tests' own");
  }

  @AfterEach
  void closeEverything() throws Exception {
    listening.forEach(Toolkit.getDefaultToolkit()::removeAWTEventListener);

    onEventThread(() -> {
      for (Window window : Window.getWindows()) {
        window.dispose();
      }

      return null;
    });
  }

  // In an application built on such a framework, about one first click in ninety onto a canvas
  // placed nothing: the event thread was busy when the press came, the docking framework dispatched
  // the press again only after the release, and the canvas, which acts on a release after a press,
  // heard the release first. The click holds the button until the press is taken. Seen to fail with
  // the click before this change: the canvas heard the release, then the press.
  @Test
  void aPressTakenOnlyOnceItsPartHasTheFocusIsHeldUntilThen() throws Exception {
    show();
    takesAPressOnlyWithTheFocus(DispatchedAgain.WHEN_THE_FOCUS_COMES);
    busyOnceThePointerArrives();

    Map<?, ?> answer = click();

    assertEquals(List.of("press", "release acted"), canvasHeard, answer.toString());
    assertNull(answer.get("releasedFirst"), answer.toString());
  }

  // A press the application takes only once it has had the release can't be held into order: the
  // click lets go, and its answer says that the press was taken after its release, so that a caller
  // stops there and does not fail later, where what the click did not do is missed.
  @Test
  void aPressTakenOnlyAfterItsReleaseIsSaidSo() throws Exception {
    show();
    takesAPressOnlyWithTheFocus(DispatchedAgain.AFTER_THE_RELEASE);

    Map<?, ?> answer = click("click", false);

    assertEquals(List.of("release ignored", "press"), canvasHeard, answer.toString());

    Map<?, ?> releasedFirst = (Map<?, ?>) answer.get("releasedFirst");

    assertNotNull(releasedFirst, answer.toString());
    assertEquals(1, releasedFirst.get("press"), answer.toString());
  }

  private Map<?, ?> click() throws Exception {
    return click("click", true);
  }

  private Map<?, ?> click(String action, boolean busy) throws Exception {
    Arguments asked =
        arguments("action", action, "query", map("name", "canvas"), "timeout_ms", TIMEOUT_MS);

    long began = System.nanoTime();
    Map<?, ?> answer = new SwingDriver(Roots.WINDOWS, new RobotInput()).perform(asked);
    long tookMs = (System.nanoTime() - began) / 1_000_000;

    if (busy) {
      Thread.sleep(BUSY_TURN_MS * (BUSY_TURNS + 2));
    }
    onEventThread(() -> null);

    System.out.println("took " + tookMs + " ms; heard " + canvasHeard + "; answered " + answer);

    return answer;
  }

  // A double click into such a part, on a busy event thread, had the canvas hear the first
  // release, the second press, and only then the first press dispatched again: the answer said the
  // click was whole, since the press dispatched again was taken for the second. Only the last press
  // is held, so the first can't be held into order; the answer says that it was taken after its
  // release.
  @Test
  void aDoubleClickWhoseFirstPressIsTakenAfterItsReleaseIsSaidSo() throws Exception {
    show();
    takesAPressOnlyWithTheFocus(DispatchedAgain.WHEN_THE_FOCUS_COMES);
    busyOnceThePointerArrives();

    Map<?, ?> answer = click("double_click", true);

    Map<?, ?> releasedFirst = (Map<?, ?>) answer.get("releasedFirst");

    assertNotNull(releasedFirst, canvasHeard + " " + answer);
    assertEquals(1, releasedFirst.get("press"), answer.toString());
  }

  /** When a part that took no press dispatches it again. */
  private enum DispatchedAgain {
    WHEN_THE_FOCUS_COMES,
    AFTER_THE_RELEASE
  }

  /**
   * Consumes a press on the canvas while the canvas has not the focus, asks for the focus, and
   * dispatches the press again later, once. A listener of the toolkit's, registered before the
   * agent's, as a docking framework's manager is.
   */
  private void takesAPressOnlyWithTheFocus(DispatchedAgain dispatchedAgain) {
    AtomicReference<MouseEvent> held = new AtomicReference<>();

    listen(
        event -> {
          if (event instanceof MouseEvent mouse
              && mouse.getComponent() == canvas
              && mouse.getID() == MouseEvent.MOUSE_PRESSED
              && !canvas.isFocusOwner()
              && held.get() == null) {
            held.set(mouse);
            mouse.consume();
            canvas.requestFocusInWindow();
          }

          boolean dispatchNow =
              switch (dispatchedAgain) {
                case WHEN_THE_FOCUS_COMES ->
                    event instanceof FocusEvent focus
                        && focus.getID() == FocusEvent.FOCUS_GAINED
                        && focus.getComponent() == canvas;
                case AFTER_THE_RELEASE ->
                    event instanceof MouseEvent mouse
                        && mouse.getComponent() == canvas
                        && mouse.getID() == MouseEvent.MOUSE_RELEASED;
              };

          MouseEvent press = dispatchNow ? held.getAndSet(null) : null;

          if (press != null) {
            Runnable again =
                () ->
                    canvas.dispatchEvent(
                        new MouseEvent(
                            canvas,
                            MouseEvent.MOUSE_PRESSED,
                            press.getWhen(),
                            press.getModifiersEx(),
                            press.getX(),
                            press.getY(),
                            press.getXOnScreen(),
                            press.getYOnScreen(),
                            press.getClickCount(),
                            press.isPopupTrigger(),
                            press.getButton()));

            // A turn later, as the focus a docked part asks for comes some milliseconds after the
            // press: never ahead of a release that came first.
            EventQueue.invokeLater(again);
          }
        },
        AWTEvent.MOUSE_EVENT_MASK | AWTEvent.FOCUS_EVENT_MASK);
  }

  /**
   * Keeps the event thread busy once the pointer arrives on the canvas, as an editor's rulers and
   * status bar do, in turns each of which puts the next on the queue first: whatever comes
   * meanwhile waits behind one.
   */
  private void busyOnceThePointerArrives() {
    AtomicBoolean begun = new AtomicBoolean();

    listen(
        event -> {
          if (event instanceof MouseEvent mouse
              && mouse.getComponent() == canvas
              && (mouse.getID() == MouseEvent.MOUSE_ENTERED
                  || mouse.getID() == MouseEvent.MOUSE_MOVED)
              && begun.compareAndSet(false, true)) {
            busy(BUSY_TURNS);
          }
        },
        AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
  }

  private static void busy(int turns) {
    if (turns > 0) {
      EventQueue.invokeLater(() -> {
        busy(turns - 1);
        pause(BUSY_TURN_MS);
      });
    }
  }

  private void listen(AWTEventListener listener, long mask) {
    Toolkit.getDefaultToolkit().addAWTEventListener(listener, mask);
    listening.add(listener);
  }

  /**
   * A window with a field that has the focus, and a canvas that acts on a release after a press, as
   * an editor's canvas does: a release with no press before it does nothing, and the press is kept
   * from then on.
   */
  private void show() throws Exception {
    onEventThread(() -> {
      frame = new JFrame("Taken");
      frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

      JPanel content = new JPanel(new BorderLayout());

      elsewhere = new JTextField("elsewhere");
      elsewhere.setName("elsewhere");

      canvas = new JPanel();
      canvas.setName("canvas");
      canvas.setFocusable(true);
      canvas.setBackground(Color.ORANGE);
      canvas.addMouseListener(
          new MouseAdapter() {
            private Point press;

            @Override
            public void mousePressed(MouseEvent e) {
              // A component with input methods, as an editor's canvas is, never hears a press that
              // was consumed.
              if (!e.isConsumed()) {
                press = e.getPoint();
                canvasHeard.add("press");
              }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
              canvasHeard.add(press != null ? "release acted" : "release ignored");
            }
          });

      content.add(elsewhere, BorderLayout.NORTH);
      content.add(canvas, BorderLayout.CENTER);

      frame.setContentPane(content);
      frame.setSize(420, 300);
      frame.setLocation(100, 100);
      frame.setVisible(true);
      frame.toFront();

      return null;
    });

    long until = System.nanoTime() + 15_000_000_000L;

    while (!onEventThread(() -> frame.isActive() && elsewhere.isFocusOwner())) {
      assertTrue(System.nanoTime() < until, "the field did not get the focus");

      onEventThread(() -> elsewhere.requestFocusInWindow());
      Thread.sleep(50);
    }

    // The pointer starts outside the canvas, so that its arrival there is heard.
    Point field = onEventThread(() -> elsewhere.getLocationOnScreen());
    new Robot().mouseMove(field.x + 10, field.y + 5);

    Thread.sleep(600);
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
