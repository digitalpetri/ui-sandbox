package com.digitalpetri.swingagent.sample;

import java.util.List;

/**
 * What the application holds, for those who are not on the event dispatch thread: the page's
 * requests, which each have a thread of their own.
 *
 * <p>The event dispatch thread puts each new state here, whole. Any thread may read the latest, or
 * wait for one it has not seen.
 */
final class Published {

  /**
   * Everything the application holds that is worth keeping: what the data file says, and what the
   * page shows.
   *
   * @param items the items, in order.
   * @param setpoint the setpoint, as {@link Plant} writes it.
   * @param valveOpen whether the valve is open.
   * @param gestures what was done with the pointer that the application took note of, oldest first.
   */
  record State(List<Item> items, String setpoint, boolean valveOpen, List<Gesture> gestures) {

    State {
      items = List.copyOf(items);
      gestures = List.copyOf(gestures);
    }

    /** A state in which nothing of note has been done with the pointer. */
    State(List<Item> items, String setpoint, boolean valveOpen) {
      this(items, setpoint, valveOpen, List.of());
    }
  }

  /**
   * What a reader was given.
   *
   * @param state the state.
   * @param revision counts the states: a reader that has seen this one has seen this state.
   * @param clock the clock.
   */
  record Seen(State state, long revision, long clock) {}

  private State state;
  private long revision;
  private long clock;

  Published(State state) {
    this.state = state;
  }

  synchronized void publish(State next) {
    state = next;
    revision++;

    notifyAll();
  }

  synchronized void tick(long next) {
    clock = next;

    notifyAll();
  }

  synchronized Seen latest() {
    return new Seen(state, revision, clock);
  }

  /**
   * Waits for something a reader has not seen: a state other than the one it has, or another
   * reading of the clock.
   *
   * @param revisionSeen the revision the reader has, or a negative number if it has none.
   * @param clockSeen the clock as the reader has it, or a negative number.
   * @return the latest, which is what the reader already has if the time ran out.
   */
  synchronized Seen awaitNews(long revisionSeen, long clockSeen, long timeoutMillis)
      throws InterruptedException {
    long deadline = System.nanoTime() + timeoutMillis * 1_000_000;

    while (revision == revisionSeen && clock == clockSeen) {
      long left = (deadline - System.nanoTime()) / 1_000_000;

      if (left <= 0) {
        break;
      }

      wait(left);
    }

    return new Seen(state, revision, clock);
  }
}
