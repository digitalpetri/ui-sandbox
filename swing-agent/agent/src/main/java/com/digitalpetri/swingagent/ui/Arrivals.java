package com.digitalpetri.swingagent.ui;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.EventQueue;
import java.awt.Point;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/**
 * What the real presses of a click arrived as in this JVM, read from the mouse events it dispatched
 * at the click's point, with the click's button, in the order it dispatched them.
 *
 * <p><b>Not every press dispatched there is one of the display's.</b> A component may send a press
 * on to another at the same point, inside its own handling of it: a table does, when the press
 * starts a cell's editor, and so does a label that forwards what it hears to the row it is in. The
 * copy carries its original's time, click count and point, and {@link
 * java.awt.EventQueue#getCurrentEvent()} names the copy itself while it is dispatched, so nothing
 * in the event tells the two apart. The order does: the display releases a button before it presses
 * it again. So a press is the display's next one only where a release has been dispatched at the
 * point since the press before it, and it is not the press before it dispatched again, with its
 * time and click count. Another is a copy of the last, and what it was sent to is kept with that
 * press. A component that sends a press on in its handling of the release, after it, makes the copy
 * read as the display's next press: the stated limit.
 *
 * <p><b>A press is taken once it has been dispatched not consumed.</b> A listener of the toolkit's
 * may consume a press and dispatch it again later, as some docking frameworks do with a press into
 * a part that has not the focus: the framework asks for the focus, and dispatches the press again
 * when the focus comes. This listener is added at each click, after the application's own, so it
 * hears the press as they left it. Where a press's release is dispatched before the press is taken,
 * and the press is taken after, the application had them the wrong way round: see {@link
 * #firstTakenOnlyAfterItsRelease}.
 *
 * <p>It also keeps the turns of the event thread that a caller asks for: a turn comes after
 * whatever was on the event queue when it was asked for, so once it has been taken, what the
 * toolkit had handed over by then has been dispatched.
 */
final class Arrivals implements AWTEventListener {

  /**
   * How far a delivered mouse event may land from where Robot aimed, to allow for display scaling.
   */
  private static final int AIM_TOLERANCE = 3;

  private final Point screen;
  private final int button;

  private final List<Pressed> presses = new ArrayList<>();

  /** Whether the last press of the display's has been released, and then clicked. */
  private boolean released;

  private boolean clicked;

  /** How many turns of the event thread have been asked for, and how many taken. */
  private long turnsAsked;

  private long turnsTaken;

  /** A press of the display's, while it is still being heard. */
  private static final class Pressed {

    private final MouseEvent event;
    private final List<Component> passedTo = new ArrayList<>();

    /** Whether it arrived consumed, the first time it was dispatched. */
    private final boolean arrivedConsumed;

    /** Whether it has been dispatched not consumed. */
    private boolean taken;

    /** Whether its release was dispatched while it was not yet taken. */
    private boolean releasedFirst;

    private Pressed(MouseEvent event) {
      this.event = event;
      this.arrivedConsumed = event.isConsumed();
      this.taken = !arrivedConsumed;
    }

    /** Whether a press is this one dispatched again: its time, click count and point. */
    private boolean isAgain(MouseEvent press) {
      return press.getWhen() == event.getWhen()
          && press.getClickCount() == event.getClickCount()
          && press.getXOnScreen() == event.getXOnScreen()
          && press.getYOnScreen() == event.getYOnScreen();
    }
  }

  /**
   * @param screen the click's point on screen.
   * @param button the click's button, as {@link MouseEvent#getButton()} gives it.
   */
  Arrivals(Point screen, int button) {
    this.screen = new Point(screen);
    this.button = button;
  }

  @Override
  public void eventDispatched(AWTEvent event) {
    if (event instanceof MouseEvent mouse && isOurs(mouse)) {
      heard(mouse);
    }
  }

  /** Takes in one mouse event of the click's, as the JVM dispatches it. */
  synchronized void heard(MouseEvent mouse) {
    switch (mouse.getID()) {
      case MouseEvent.MOUSE_PRESSED -> {
        Pressed again = theOneDispatchedAgain(mouse);

        if (again == null && (presses.isEmpty() || released)) {
          presses.add(new Pressed(mouse));
          released = false;
          clicked = false;
        } else {
          Pressed copied = again != null ? again : presses.get(presses.size() - 1);

          copied.passedTo.add(mouse.getComponent());
          copied.taken = copied.taken || !mouse.isConsumed();
        }
      }
      case MouseEvent.MOUSE_RELEASED -> {
        if (!presses.isEmpty()) {
          Pressed last = presses.get(presses.size() - 1);

          last.releasedFirst = last.releasedFirst || !last.taken;
          released = true;
        }
      }
      case MouseEvent.MOUSE_CLICKED -> clicked = clicked || released;
      default -> {}
    }

    notifyAll();
  }

  /**
   * The press of the display's that a press is, dispatched again, by its time, click count and
   * point: the latest that fits, or null. The press dispatched again may come after the display's
   * next press, as a double click's first press does where the application consumed it and the
   * second came before it was dispatched again.
   */
  private @Nullable Pressed theOneDispatchedAgain(MouseEvent press) {
    for (int i = presses.size() - 1; i >= 0; i--) {
      if (presses.get(i).isAgain(press)) {
        return presses.get(i);
      }
    }

    return null;
  }

  /** How many presses of the display's have been dispatched. */
  synchronized int pressCount() {
    return presses.size();
  }

  /** Whether a press of the display's has been taken: dispatched once not consumed. */
  synchronized boolean taken(int press) {
    return presses.size() >= press && presses.get(press - 1).taken;
  }

  /** Whether the last press of the display's has been released. */
  synchronized boolean released() {
    return released;
  }

  /** Whether the last press of the display's has been released and then clicked. */
  synchronized boolean clicked() {
    return clicked;
  }

  /** Whether any press of the display's arrived consumed, the first time it was dispatched. */
  synchronized boolean anyArrivedConsumed() {
    return presses.stream().anyMatch(pressed -> pressed.arrivedConsumed);
  }

  /**
   * The first press of the display's that was taken only after its release had been dispatched, by
   * its number from 1, or 0 where none was: the application had the two the wrong way round.
   */
  synchronized int firstTakenOnlyAfterItsRelease() {
    for (int i = 0; i < presses.size(); i++) {
      if (presses.get(i).releasedFirst && presses.get(i).taken) {
        return i + 1;
      }
    }

    return 0;
  }

  /** Whether the release of a press of the display's has been dispatched. */
  synchronized boolean released(int press) {
    return presses.size() > press || (presses.size() == press && released);
  }

  /** The presses of the display's so far, each with what it was sent on to. */
  synchronized List<RealInput.Apart.Press> presses() {
    List<RealInput.Apart.Press> made = new ArrayList<>();

    for (Pressed pressed : presses) {
      MouseEvent press = pressed.event;

      made.add(
          new RealInput.Apart.Press(
              press.getClickCount(),
              press.getWhen(),
              press.getComponent(),
              press.getPoint(),
              List.copyOf(pressed.passedTo)));
    }

    return made;
  }

  /**
   * Asks the event thread for a turn behind whatever is on its queue now.
   *
   * @return the turn, for {@link #hasTaken}.
   */
  synchronized long askForATurn() {
    long turn = ++turnsAsked;

    EventQueue.invokeLater(this::turnTaken);

    return turn;
  }

  private synchronized void turnTaken() {
    turnsTaken++;

    notifyAll();
  }

  /** Whether the event thread has taken a turn that was asked for. */
  synchronized boolean hasTaken(long turn) {
    return turnsTaken >= turn;
  }

  /**
   * Waits until a condition on what has arrived holds, and says whether it did in time. A turn the
   * event thread takes meanwhile ends the wait too, so that the caller can look again.
   */
  synchronized boolean await(BooleanSupplier condition, long millis) {
    long until = System.nanoTime() + millis * 1_000_000;

    while (!condition.getAsBoolean()) {
      long left = (until - System.nanoTime()) / 1_000_000;

      if (left <= 0) {
        return false;
      }

      try {
        wait(left);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();

        return false;
      }
    }

    return true;
  }

  private boolean isOurs(MouseEvent mouse) {
    return mouse.getButton() == button
        && Math.abs(mouse.getXOnScreen() - screen.x) <= AIM_TOLERANCE
        && Math.abs(mouse.getYOnScreen() - screen.y) <= AIM_TOLERANCE;
  }
}
