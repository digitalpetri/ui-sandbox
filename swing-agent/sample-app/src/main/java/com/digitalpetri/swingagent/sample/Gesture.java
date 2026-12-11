package com.digitalpetri.swingagent.sample;

/**
 * Something a user did with the pointer that the application took note of: a drop, a choice from a
 * context menu, a click with a key held, a scroll. The data file lists them, so that whoever drove
 * the application can check, without asking the UI, that what was meant to happen did.
 *
 * @param kind what was done: {@code drop}, {@code context-menu}, {@code click} or {@code scroll}.
 * @param what what it was done with: the thing that was dropped, the menu item chosen, the key
 *     held.
 * @param where what it was done to or on: the line it was dropped on, the target of the menu.
 */
record Gesture(String kind, String what, String where) {

  /** The kinds of gesture the application takes note of. */
  static final java.util.List<String> KINDS =
      java.util.List.of("drop", "context-menu", "click", "scroll");
}
