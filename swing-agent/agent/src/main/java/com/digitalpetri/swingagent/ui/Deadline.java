package com.digitalpetri.swingagent.ui;

/**
 * The moment by which a call must have answered. {@code timeout_ms} bounds the whole call, not each
 * wait in it.
 */
final class Deadline {

  private final long budgetMs;
  private final long endNanos;

  private Deadline(long budgetMs) {
    this(budgetMs, System.nanoTime() + budgetMs * 1_000_000);
  }

  private Deadline(long budgetMs, long endNanos) {
    this.budgetMs = budgetMs;
    this.endNanos = endNanos;
  }

  static Deadline in(long millis) {
    return new Deadline(millis);
  }

  /**
   * The first half of this call's time, counted from when the call began: what a call that may do
   * its work twice gives the first time, so that the second has as much.
   */
  Deadline firstHalf() {
    long half = budgetMs / 2;

    return new Deadline(half, endNanos - (budgetMs - half) * 1_000_000);
  }

  /** How long the call was given in all. */
  long budgetMs() {
    return budgetMs;
  }

  /**
   * When the call began, by {@link System#nanoTime()}: the same for its first half, which is
   * counted from there too.
   */
  long beganNanos() {
    return endNanos - budgetMs * 1_000_000;
  }

  /** How long is left, never less than nothing. */
  long remainingMs() {
    return Math.max(0, (endNanos - System.nanoTime()) / 1_000_000);
  }

  /** A wait of {@code millis}, cut short where less than that is left. */
  long atMost(long millis) {
    return Math.min(millis, remainingMs());
  }

  boolean hasPassed() {
    return System.nanoTime() >= endNanos;
  }
}
