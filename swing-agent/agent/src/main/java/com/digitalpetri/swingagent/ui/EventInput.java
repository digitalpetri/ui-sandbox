package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.Locale;
import javax.swing.SwingUtilities;
import org.jspecify.annotations.Nullable;

/**
 * Input synthesized as AWT events and dispatched straight to a component.
 *
 * <p>This is the middle ground between calling the component's API and real input. Listeners, key
 * bindings and look-and-feel handlers all run as they would for a user, but the operating system
 * never sees it: it works on a covered or unfocused window and needs no input permission. What it
 * can't do is anything the OS does in response to real input, such as moving keyboard focus between
 * applications or driving a native peer.
 *
 * <p>Call only on the event dispatch thread.
 */
final class EventInput {

  private static final boolean POPUP_ON_RELEASE =
      System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

  /** How many of a scroll bar's units one notch of a wheel is, unless a system says otherwise. */
  static final int WHEEL_UNITS = 3;

  /** In how many moves a drag goes its way. */
  private static final int DRAG_STEPS = 8;

  private EventInput() {}

  /**
   * Moves to a point in {@code target}, then presses, releases and clicks there {@code clicks}
   * times.
   */
  static void click(Component target, Point point, int button, int clicks) {
    Component receiver = receiverAt(target, point);

    Point local = SwingUtilities.convertPoint(target, point, receiver);
    Point screen = onScreen(receiver, local);

    // The pointer arrives before it presses: a target that arms itself when it is hovered is armed.
    mouse(receiver, MouseEvent.MOUSE_ENTERED, 0, local, screen, 0, false, MouseEvent.NOBUTTON);
    mouse(receiver, MouseEvent.MOUSE_MOVED, 0, local, screen, 0, false, MouseEvent.NOBUTTON);

    clicks(receiver, local, button, 1, clicks);
  }

  /**
   * Presses, releases and clicks at a point of the component that takes them, once for each click
   * count from {@code first} to {@code last}: a multiple click from that click on. The pointer is
   * there already, so nothing enters or moves.
   */
  static void clicks(Component receiver, Point local, int button, int first, int last) {
    Point screen = onScreen(receiver, local);

    int held = InputEvent.getMaskForButton(button);
    boolean popup = button == MouseEvent.BUTTON3;

    for (int click = first; click <= last; click++) {
      mouse(
          receiver,
          MouseEvent.MOUSE_PRESSED,
          held,
          local,
          screen,
          click,
          popup && !POPUP_ON_RELEASE,
          button);
      mouse(
          receiver,
          MouseEvent.MOUSE_RELEASED,
          0,
          local,
          screen,
          click,
          popup && POPUP_ON_RELEASE,
          button);
      mouse(receiver, MouseEvent.MOUSE_CLICKED, 0, local, screen, click, false, button);
    }
  }

  /**
   * The pointer comes over a point of a component and stays: it enters and it moves, and nothing is
   * pressed.
   */
  static void hover(Component target, Point point) {
    Component receiver = receiverAt(target, point);
    Point local = SwingUtilities.convertPoint(target, point, receiver);
    Point screen = new Point(local);
    SwingUtilities.convertPointToScreen(screen, receiver);

    mouse(receiver, MouseEvent.MOUSE_ENTERED, 0, local, screen, 0, false, MouseEvent.NOBUTTON);
    mouse(receiver, MouseEvent.MOUSE_MOVED, 0, local, screen, 0, false, MouseEvent.NOBUTTON);
  }

  /**
   * The wheel turns over a scroll pane.
   *
   * @param notches how far: down for a positive number, up for a negative one.
   * @param sideways whether shift is held, which is how a wheel scrolls to the right and to the
   *     left.
   */
  static void wheel(Component pane, Point point, int notches, boolean sideways) {
    Point screen = new Point(point);
    SwingUtilities.convertPointToScreen(screen, pane);

    pane.dispatchEvent(
        new MouseWheelEvent(
            pane,
            MouseEvent.MOUSE_WHEEL,
            System.currentTimeMillis(),
            sideways ? InputEvent.SHIFT_DOWN_MASK : 0,
            point.x,
            point.y,
            screen.x,
            screen.y,
            0,
            false,
            MouseWheelEvent.WHEEL_UNIT_SCROLL,
            WHEEL_UNITS,
            notches));
  }

  /**
   * What is asked between a synthesized drag's last move and its release: whether the drop may
   * still be made.
   */
  @FunctionalInterface
  interface LastLook {
    void look() throws ToolException;
  }

  /** A drag with nothing asked before its release. */
  static void drag(Component source, Point from, Component target, Point to) {
    drag(source, from, target, to, () -> {});
  }

  /**
   * A press on one component, the way to a point of another with the button held, and the release
   * there. All of it goes to the component that was pressed, in its own coordinates, as AWT sends a
   * drag: this is the drag a component follows with its own mouse listeners. A drag that the system
   * carries, as drag and drop is, is not made of these.
   */
  static void drag(Component source, Point from, Component target, Point to, LastLook lastLook) {
    Point end = SwingUtilities.convertPoint(target, to, source);
    int held = InputEvent.BUTTON1_DOWN_MASK;

    mouse(
        source,
        MouseEvent.MOUSE_ENTERED,
        0,
        from,
        onScreen(source, from),
        0,
        false,
        MouseEvent.NOBUTTON);
    mouse(
        source,
        MouseEvent.MOUSE_MOVED,
        0,
        from,
        onScreen(source, from),
        0,
        false,
        MouseEvent.NOBUTTON);

    // From the press on, whatever a listener throws, a release follows: a component that was told
    // the button
    // went down is told that it came up, or it goes on as if a drag were still under way.
    Point reached = from;
    int moves = 0;

    try {
      mouse(
          source,
          MouseEvent.MOUSE_PRESSED,
          held,
          from,
          onScreen(source, from),
          1,
          false,
          MouseEvent.BUTTON1);

      for (int step = 1; step <= DRAG_STEPS; step++) {
        Point on =
            new Point(
                from.x + (end.x - from.x) * step / DRAG_STEPS,
                from.y + (end.y - from.y) * step / DRAG_STEPS);

        reached = on;
        moves = step;

        mouse(
            source,
            MouseEvent.MOUSE_DRAGGED,
            held,
            on,
            onScreen(source, on),
            0,
            false,
            MouseEvent.NOBUTTON);
      }
    } catch (RuntimeException | Error thrown) {
      DragCutShort cut = new DragCutShort(thrown, moves, reached);

      try {
        mouse(
            source,
            MouseEvent.MOUSE_RELEASED,
            0,
            reached,
            onScreen(source, reached),
            1,
            false,
            MouseEvent.BUTTON1);
      } catch (RuntimeException | Error onRelease) {
        cut.addSuppressed(onRelease);
      }

      throw cut;
    }

    try {
      lastLook.look();
    } catch (ToolException refused) {
      // Given up with no key: the pointer goes back to where it was pressed, and the button is let
      // go there.
      mouse(
          source,
          MouseEvent.MOUSE_DRAGGED,
          held,
          from,
          onScreen(source, from),
          0,
          false,
          MouseEvent.NOBUTTON);
      mouse(
          source,
          MouseEvent.MOUSE_RELEASED,
          0,
          from,
          onScreen(source, from),
          1,
          false,
          MouseEvent.BUTTON1);

      throw new DragGivenUp(refused, from, end);
    }

    mouse(
        source,
        MouseEvent.MOUSE_RELEASED,
        0,
        end,
        onScreen(source, end),
        1,
        false,
        MouseEvent.BUTTON1);
  }

  /**
   * A drag that was given up at the last look: the far end no longer was what the drop was held to.
   * The button was let go where it had been pressed, and nothing was dropped.
   */
  static final class DragGivenUp extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient ToolException refusal;
    private final Point from;
    private final Point reached;

    DragGivenUp(ToolException refusal, Point from, Point reached) {
      super(refusal);

      this.refusal = refusal;
      this.from = new Point(from);
      this.reached = new Point(reached);
    }

    ToolException refusal() {
      return refusal;
    }

    /** What the source was sent, in order, in its own units. */
    java.util.List<Object> sent() {
      return java.util.List.of(
          java.util.Map.of("press", java.util.List.of(from.x, from.y)),
          java.util.Map.of("moveTo", java.util.List.of(reached.x, reached.y)),
          java.util.Map.of("moveTo", java.util.List.of(from.x, from.y)),
          java.util.Map.of("release", java.util.List.of(from.x, from.y)));
    }
  }

  /**
   * A drag that a listener of the source's own cut short by throwing. The press had been
   * dispatched, so a release was dispatched after it, where the drag had got to: this says how far
   * that was.
   */
  static final class DragCutShort extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int moves;
    private final Point releasedAt;

    DragCutShort(Throwable thrown, int moves, Point releasedAt) {
      super(thrown);

      this.moves = moves;
      this.releasedAt = new Point(releasedAt);
    }

    /**
     * What the source was sent, for an answer to say: the press, how many moves, and the release
     * and where.
     */
    java.util.Map<String, Object> sent() {
      java.util.Map<String, Object> sent = new java.util.LinkedHashMap<>();
      sent.put("pressed", true);
      sent.put("moves", moves);
      sent.put("released", true);
      sent.put("releasedAt", java.util.List.of(releasedAt.x, releasedAt.y));

      return sent;
    }
  }

  private static Point onScreen(Component component, Point local) {
    Point screen = new Point(local);
    SwingUtilities.convertPointToScreen(screen, component);

    return screen;
  }

  /**
   * Presses and releases a key on {@code target}, which receives it whether or not it has keyboard
   * focus.
   */
  static void key(Component target, Keys.Stroke stroke) {
    long when = System.currentTimeMillis();

    target.dispatchEvent(
        new KeyEvent(
            target,
            KeyEvent.KEY_PRESSED,
            when,
            stroke.modifiers(),
            stroke.keyCode(),
            stroke.keyChar()));

    if (stroke.typesCharacter()) {
      typed(target, stroke.keyChar(), stroke.modifiers());
    }

    target.dispatchEvent(
        new KeyEvent(
            target,
            KeyEvent.KEY_RELEASED,
            when,
            stroke.modifiers(),
            stroke.keyCode(),
            stroke.keyChar()));
  }

  /** Types text as a run of key-typed events, which is what a text component's keymap consumes. */
  static void type(Component target, String text) {
    for (char character : text.toCharArray()) {
      typed(target, character, 0);
    }
  }

  private static void typed(Component target, char character, int modifiers) {
    target.dispatchEvent(
        new KeyEvent(
            target,
            KeyEvent.KEY_TYPED,
            System.currentTimeMillis(),
            modifiers,
            KeyEvent.VK_UNDEFINED,
            character));
  }

  private static void mouse(
      Component receiver,
      int id,
      int modifiers,
      Point local,
      Point screen,
      int clicks,
      boolean popup,
      int button) {

    receiver.dispatchEvent(
        new MouseEvent(
            receiver,
            id,
            System.currentTimeMillis(),
            modifiers,
            local.x,
            local.y,
            screen.x,
            screen.y,
            clicks,
            popup,
            button));
  }

  /**
   * The component that takes a press at a point of a component: the deepest one there that listens
   * for the mouse, or the nearest above it that does. Null if none listens, in which case a press
   * does nothing.
   *
   * @param real whether the press is real input. AWT hands a real press to whatever above the point
   *     listens, the target's own ancestors included: a window that comes to the front when it is
   *     pressed anywhere takes a press on a label in it. A synthesized press is sent to the target
   *     or to something in it, and goes no further up.
   */
  static @Nullable Component takerAt(Component target, Point point, boolean real) {
    Component deepest = SwingUtilities.getDeepestComponentAt(target, point.x, point.y);

    for (Component c = deepest != null ? deepest : target; c != null; c = c.getParent()) {
      if (c.getMouseListeners().length > 0) {
        return c;
      }

      if (c == target && !real) {
        break;
      }
    }

    return null;
  }

  /**
   * The component AWT would deliver a mouse event to: the deepest one under the point that listens
   * for mouse events. A component without mouse listeners lets the event through to its parent.
   */
  private static Component receiverAt(Component target, Point point) {
    Component deepest = SwingUtilities.getDeepestComponentAt(target, point.x, point.y);

    for (Component c = deepest; c != null; c = c.getParent()) {
      if (c.getMouseListeners().length > 0) {
        return c;
      }

      if (c == target) {
        break;
      }
    }

    return target;
  }
}
