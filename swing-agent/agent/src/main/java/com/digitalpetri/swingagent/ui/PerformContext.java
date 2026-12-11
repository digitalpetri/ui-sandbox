package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import org.jspecify.annotations.Nullable;

/**
 * Per-call mutable scratch state for one {@link Performer#perform} invocation.
 *
 * <p>Isolates planning traces, pre-action window snapshots, and post-gesture drag/click outcomes
 * per call instead of storing them on the shared {@link Performer} instance.
 */
final class PerformContext {

  /**
   * What real input is aimed at: the component, the item in it, and the point on screen. Two aims
   * are equal when input sent to the second would land where the first intended.
   */
  record Aim(@Nullable String ref, @Nullable Object item, @Nullable Point screen) {}

  /**
   * Where a target is, as far as an action moves it there: its place in its window, which a pane
   * that scrolls moves, and how many rows it shows where it is a tree, which a path that is opened
   * changes. A target whose sight changed while the action was planned was brought into view.
   *
   * @param node the target.
   * @param place its bounds, in the coordinates of its window.
   * @param rows how many rows a tree shows; 0 for anything else.
   */
  record Sight(UiNode node, Rectangle place, int rows) {

    /** Where the target is now. On the event thread. */
    static Sight of(UiNode node) {
      Component component = node.component;
      Container parent = component.getParent();

      Rectangle place =
          component == node.top || parent == null
              ? component.getBounds()
              : SwingUtilities.convertRectangle(parent, component.getBounds(), node.top);

      return new Sight(node, place, component instanceof JTree tree ? tree.getRowCount() : 0);
    }

    /** Whether the target has moved in its window, or its rows have changed, since this sight. */
    boolean changed() {
      return !equals(of(node));
    }
  }

  /**
   * What was on screen when the action in hand was planned. Set on the event thread, read after it.
   */
  final AtomicReference<@Nullable Set<Component>> shownBefore = new AtomicReference<>();

  /**
   * How many components fit the query of the target that was last looked for, and of the last
   * target of a call. Written and read on the event thread, in the one turn that plans an action.
   */
  @Nullable Integer counted;

  @Nullable Integer targetMatches;

  /**
   * The component that was last found, and the target the call in hand found: what a failure that
   * comes after says it was aimed at. Written and read on the event thread, in the one turn that
   * plans an action.
   */
  @Nullable UiNode found;

  @Nullable UiNode aimedAt;

  /**
   * Where the target the call in hand found was, as it was found and before the plan did anything
   * to bring it into view; null where the call has no target. Written and read on the event thread,
   * in the one turn that plans an action.
   */
  @Nullable Sight foundAt;

  /** And where the far end of a drag was, as it was found. Null for any other action. */
  @Nullable Sight farEndAt;

  /**
   * What the last real drag came to, for its answer to say under {@code dropped}: what the last
   * look saw and the release was sent on, what was heard of drag and drop taking the drag up and
   * the drop, and whether the drag was sent twice.
   */
  final AtomicReference<@Nullable Map<String, Object>> whatTheDragCameTo = new AtomicReference<>();

  /**
   * What the presses of the last real multiple click arrived as, where the display counted them
   * apart and the agent completed the click, for the answer to say.
   */
  final AtomicReference<@Nullable Map<String, Object>> clickedApart = new AtomicReference<>();

  /**
   * The press of the last real click whose release the application had before it took the press,
   * for the answer to say: see {@link RealInput.ReleasedFirst}.
   */
  final AtomicReference<@Nullable Map<String, Object>> clickedReleasedFirst =
      new AtomicReference<>();

  /** Clears per-plan lookup state before planning on the EDT, preserving {@link #shownBefore}. */
  void resetPlanState() {
    counted = null;
    targetMatches = null;
    found = null;
    aimedAt = null;
    foundAt = null;
    farEndAt = null;
  }
}
