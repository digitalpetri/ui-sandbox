package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Point;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DragGestureRecognizer;
import java.awt.dnd.DragSource;
import java.awt.dnd.DropTarget;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.util.Collections;
import java.util.EventListener;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.plaf.UIResource;
import javax.swing.text.JTextComponent;
import org.jspecify.annotations.Nullable;

/**
 * Tells whether drag and drop stands ready where a drag is pressed: whether the component that
 * takes the press would have the system carry the drag, once the pointer has gone a little way with
 * the button down.
 *
 * <p>Not every drag is drag and drop. A slider, a canvas and a list that selects by a drag follow
 * the pointer with listeners of their own, and nobody carries anything. The agent tells from the
 * component alone, before the press, in three ways, and says which.
 *
 * <p><b>The judgement is for saying, and never for doing.</b> It can be wrong, and a second gesture
 * sent on the strength of it does twice whatever a component does with a drag by itself: measured,
 * a box moved twice, an item moved after the one that was meant, a stroke drawn twice. So the agent
 * says what it judged, in its answer, and says where a drag it judged ready was not taken up. It
 * sends a drag a second time only where its caller says that the drag was drag and drop before: see
 * {@link Performer}.
 *
 * <ul>
 *   <li><b>{@code drag_enabled}</b>: a list, a table, a tree or a text component of Swing's that is
 *       set to start drag and drop and whose handler hands something over, pressed where Swing
 *       starts it from. That is anywhere in a list that has rows, a node of a tree, a cell of a
 *       table that is selected or that selects one cell at a time, and the selected part of a text.
 *       Pressed anywhere else, the same component selects by the drag. Read in the JDK's source, of
 *       its look and feel's own listeners.
 *   <li><b>{@code gesture_recognizer}</b>: the component has a drag gesture recognizer, which is
 *       how AWT's drag and drop is begun. What the recognizer's listener then does is the
 *       application's to say, and it is taken to start the drag.
 *   <li><b>{@code transfer_handler}</b>: neither of those, and all of this: the component has a
 *       transfer handler that the application gave it and that hands something over; it has a mouse
 *       listener of the application's own, which is what would export it as a drag; and where the
 *       drag is dropped is another component, which takes drops. That is how an application drags
 *       what Swing does not drag for it. It is an inference: the listener's code is not the agent's
 *       to read.
 * </ul>
 *
 * <p><b>Where this is wrong.</b> It says ready, and the drag is one the component follows itself: a
 * recognizer whose listener starts nothing for this press; a component with a transfer handler for
 * its clipboard and a listener that drags something else, onto what takes drops. It says nothing,
 * and drag and drop does begin: a listener that begins it with a drag source of its own making and
 * no recognizer on the component; one that exports a handler of the look and feel's; a drop back
 * onto the component it began on, where only the handler tells.
 */
final class DragStarts {

  private DragStarts() {}

  /** How the agent tells that drag and drop stands ready. The wire form is the lower-case name. */
  enum By {
    DRAG_ENABLED,
    GESTURE_RECOGNIZER,
    TRANSFER_HANDLER;

    /** The word as an answer carries it. */
    String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /**
   * Drag and drop stands ready.
   *
   * @param by how the agent tells.
   * @param sources the drag sources of the component's recognizers, whichever way the agent tells.
   *     A drag source says what becomes of a drag to its own listeners and to nobody else, so
   *     whoever wants to hear of a drag that one of these carries listens to it. Swing's own drags
   *     are the default drag source's.
   */
  record Ready(By by, Set<DragSource> sources) {}

  /**
   * Whether drag and drop stands ready for a drag. Call on the event thread.
   *
   * @param pressed the component that takes the press.
   * @param point where it is pressed, in that component's own units.
   * @param droppedOn the component under the point where the button is let go.
   * @return how the agent tells that it does, or null where it can't tell that it does.
   */
  static @Nullable Ready at(Component pressed, Point point, Component droppedOn) {
    return at(pressed, point, droppedOn, DragStarts::takesDrops);
  }

  /**
   * As {@link #at(Component, Point, Component)}, with what says that a component takes drops handed
   * in. Nothing takes a drop where there is no display, so a test without one says which of its
   * components does.
   */
  static @Nullable Ready at(
      Component pressed, Point point, Component droppedOn, Predicate<Component> takesDrops) {

    // Listened to whichever way the agent tells: a drag source says what becomes of a drag to
    // its own listeners and to nobody else.
    Set<DragSource> sources = sourcesOfItsRecognizers(pressed);

    if (pressed instanceof JComponent component
        && handsSomethingOver(component)
        && swingStartsItAt(component, point)) {
      return new Ready(By.DRAG_ENABLED, sources);
    }

    if (!sources.isEmpty()) {
      return new Ready(By.GESTURE_RECOGNIZER, sources);
    }

    if (pressed instanceof JComponent component
        && theApplicationStartsIt(component, droppedOn, takesDrops)) {
      return new Ready(By.TRANSFER_HANDLER, sources);
    }

    return null;
  }

  /**
   * Whether a component's transfer handler hands anything over to a drag: one that only takes
   * drops, as a password field's does, has nothing for drag and drop to carry, and Swing starts
   * none for it.
   */
  private static boolean handsSomethingOver(JComponent component) {
    TransferHandler handler = component.getTransferHandler();

    if (handler == null) {
      return false;
    }

    try {
      return handler.getSourceActions(component) != TransferHandler.NONE;
    } catch (RuntimeException e) {
      // The application's own code, asked at a moment of the agent's choosing.
      return false;
    }
  }

  /**
   * Whether one of Swing's components that can start drag and drop does so for a press at a point,
   * as the listeners of the JDK's look and feel decide it.
   */
  private static boolean swingStartsItAt(JComponent component, Point point) {
    if (component instanceof JList<?> list) {
      // The row nearest the press, wherever in the list it is pressed.
      return list.getDragEnabled() && list.locationToIndex(point) >= 0;
    }

    if (component instanceof JTree tree) {
      return tree.getDragEnabled() && tree.getPathForLocation(point.x, point.y) != null;
    }

    if (component instanceof JTable table) {
      if (!table.getDragEnabled()) {
        return false;
      }

      int row = table.rowAtPoint(point);
      int column = table.columnAtPoint(point);

      if (row < 0 || column < 0) {
        return false;
      }

      // Where several cells can be selected, a drag from one that is not selects by the drag.
      boolean oneCellAtATime =
          table.getSelectionModel().getSelectionMode() == ListSelectionModel.SINGLE_SELECTION
              && table.getColumnModel().getSelectionModel().getSelectionMode()
                  == ListSelectionModel.SINGLE_SELECTION;

      return oneCellAtATime || table.isCellSelected(row, column);
    }

    if (component instanceof JTextComponent text) {
      if (!text.getDragEnabled() || text.getSelectionStart() == text.getSelectionEnd()) {
        return false;
      }

      // A drag from inside what is selected carries it. From anywhere else it selects.
      int pressedAt = text.viewToModel2D(point);

      return pressedAt >= text.getSelectionStart() && pressedAt < text.getSelectionEnd();
    }

    return false;
  }

  /**
   * The drag sources of the recognizers that listen to a component for a drag that is allowed to do
   * something. None, where the component has no such recognizer.
   */
  private static Set<DragSource> sourcesOfItsRecognizers(Component component) {
    Set<DragSource> sources = Collections.newSetFromMap(new IdentityHashMap<>());

    for (MouseListener listener : component.getMouseListeners()) {
      if (listener instanceof DragGestureRecognizer recognizer
          && recognizer.getSourceActions() != DnDConstants.ACTION_NONE) {
        sources.add(recognizer.getDragSource());
      }
    }

    return sources;
  }

  /**
   * Whether a component looks like one the application drags by itself, through a transfer handler:
   * see {@link DragStarts}.
   */
  private static boolean theApplicationStartsIt(
      JComponent component, Component droppedOn, Predicate<Component> takesDrops) {

    TransferHandler handler = component.getTransferHandler();

    if (handler == null || handler instanceof UIResource || !hearsTheMouseItself(component)) {
      return false;
    }

    // A drag that ends on the component it began on is the kind a component follows itself.
    if (SwingUtilities.isDescendingFrom(droppedOn, component) || !takesDrops.test(droppedOn)) {
      return false;
    }

    return handsSomethingOver(component);
  }

  /** Whether a component has a mouse listener that is not Swing's or AWT's own. */
  private static boolean hearsTheMouseItself(Component component) {
    for (MouseListener listener : component.getMouseListeners()) {
      if (isTheApplications(listener)) {
        return true;
      }
    }

    for (MouseMotionListener listener : component.getMouseMotionListeners()) {
      if (isTheApplications(listener)) {
        return true;
      }
    }

    return false;
  }

  private static boolean isTheApplications(EventListener listener) {
    String type = listener.getClass().getName();

    return !type.startsWith("javax.swing.")
        && !type.startsWith("java.awt.")
        && !type.startsWith("sun.")
        && !type.startsWith("com.sun.");
  }

  /** Whether a drop on a component is taken by it or by something it is in. */
  private static boolean takesDrops(Component component) {
    for (Component c = component; c != null; c = c.getParent()) {
      DropTarget target = c.getDropTarget();

      if (target != null && target.isActive()) {
        return true;
      }
    }

    return false;
  }
}
