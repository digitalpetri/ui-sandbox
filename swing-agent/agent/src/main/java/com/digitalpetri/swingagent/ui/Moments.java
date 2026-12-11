package com.digitalpetri.swingagent.ui;

import java.util.Map;

/**
 * When, inside one call of {@code perform}, its target came into view and its first input was sent:
 * what the answer says as {@code inViewAfterMs} and {@code actedAfterMs}.
 *
 * <p>Each is a length of time from the call's beginning, on this JVM's clock, and never a moment on
 * a clock: the caller's JVM runs on another, and adds the length to its own moment of asking.
 *
 * <p>Whoever shows where an action landed needs both. Inside the one call the agent first brings
 * the target to where it acts on it, opening a tree's path or scrolling a pane, and presses later.
 * A picture from before the target came into view shows something else at the place of the press.
 *
 * <ul>
 *   <li><b>In view</b> is said only where the call brought the target there itself: a tree's path
 *       opened, a pane scrolled, where a drag is dropped scrolled into view, a look of the call
 *       that found nothing opened a node on the way, or the target's window, not the active one as
 *       the action was planned, raised for real input. For real input it is the moment, in the look
 *       immediately before the input is sent, by which what the planning turn changed was painted
 *       and sent to the display: the later of two true moments, by choice, since the display may
 *       show the target from that paint on. The look checks the aim again as well. What the choice
 *       costs is the stretch between the two: an application that holds its event thread after the
 *       paint leaves less of the time before the press in which a video captures a frame, and a
 *       quiet one leaves as much. For an action carried out in the turn that planned it, it is that
 *       turn's moment just before the action, and the display shows the target only with what the
 *       action did. Where the call did none of these things, the target was where the call found
 *       it, and the answer says nothing of when.
 *   <li><b>Acted</b> is the moment the action's first input was sent: the first press of a button
 *       or a key, or turn of the wheel, and for a hover, which presses nothing, the pointer's first
 *       move. An action carried out through the component or by events, with no real input, acted
 *       when it was carried out. A drag sent twice says its first gesture's.
 * </ul>
 *
 * <p>A call that failed says neither, and one that sent nothing says neither.
 */
final class Moments {

  private static final long NONE = Long.MIN_VALUE;

  private final long began;

  private volatile long inView = NONE;
  private volatile long acted = NONE;

  /** Whether the turn that planned real input brought the target into view. */
  private volatile boolean brought;

  /** The moments of the call whose time a deadline counts, from the call's beginning. */
  Moments(Deadline call) {
    this(call.beganNanos());
  }

  /** The moments of a call that began at a moment, by {@link System#nanoTime()}. */
  Moments(long beganNanos) {
    this.began = beganNanos;
  }

  /** The target is in view now, where the call brought it. */
  void inViewNow() {
    inViewAt(System.nanoTime());
  }

  /** The target was in view at this moment, by {@link System#nanoTime()}. */
  void inViewAt(long nanos) {
    inView = nanos;
  }

  /**
   * The turn that planned real input brought the target into view. The moment is taken in the look
   * immediately before the input is sent, once every paint asked for by then has run.
   */
  void broughtIntoView() {
    brought = true;
  }

  /** Whether the turn that planned real input brought the target into view. */
  boolean wasBroughtIntoView() {
    return brought;
  }

  /** The action's first input is sent at this moment, by {@link System#nanoTime()}. */
  void acted(long nanos) {
    if (acted == NONE) {
      acted = nanos;
    }
  }

  /** The action is carried out now, with no real input. */
  void actedNow() {
    acted(System.nanoTime());
  }

  /**
   * Says both in an answer, in whole milliseconds: {@code inViewAfterMs} where the call brought its
   * target into view, and {@code actedAfterMs}. A call that sent nothing says neither.
   *
   * <p>Each is rounded to the side a picture is safe on. The moment it acted is rounded down, so
   * that no picture from after the first input is taken for one from before it. The moment in view
   * is rounded up, so that no picture from before the target was in view is taken for one from
   * after it; and never past the moment it acted, which a caller holds it to.
   */
  void addTo(Map<String, Object> answer) {
    if (acted == NONE) {
      return;
    }

    long actedMs = Math.max(0, Math.floorDiv(acted - began, 1_000_000L));

    if (inView != NONE) {
      long inViewMs = Math.max(0, millisRoundedUp(inView - began));

      answer.put("inViewAfterMs", Math.min(inViewMs, actedMs));
    }

    answer.put("actedAfterMs", actedMs);
  }

  /** A length in nanoseconds as whole milliseconds, rounded up. */
  private static long millisRoundedUp(long nanos) {
    return -Math.floorDiv(-nanos, 1_000_000L);
  }
}
