package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import javax.swing.JLabel;
import javax.swing.JViewport;
import org.jspecify.annotations.Nullable;

/**
 * Infers the label of an input that nothing names.
 *
 * <p>Swing only ties a label to a field when the developer calls {@code JLabel.setLabelFor}, and
 * few forms do. A sighted user reads the label to the left of the field, or the one above it, so
 * this does the same with the field's siblings. It is a heuristic, which is why a snapshot reports
 * the result as {@code label}, apart from the accessible name.
 */
final class Labels {

  /** How far a label may overlap or sit off the field and still count as touching it. */
  static final int SLACK = 2;

  /** How far above a field its label may sit. */
  private static final int MAX_GAP_ABOVE = 12;

  /** How many label-less wrapper panels to look past for a label. */
  private static final int MAX_WRAPPERS = 2;

  private Labels() {}

  /**
   * The text of the label beside or above {@code input}, or null if no label is placed like one.
   */
  static @Nullable String adjacent(Component input) {
    // A scrolled input sits in a viewport; its label sits next to the scroll pane.
    Component anchor =
        input.getParent() instanceof JViewport viewport ? viewport.getParent() : input;

    for (int climbs = 0; anchor != null && anchor.getParent() != null; climbs++) {
      Container form = anchor.getParent();
      Rectangle field = anchor.getBounds();

      JLabel label = toTheLeft(form, anchor, field);

      if (label == null) {
        label = above(form, field);
      }

      if (label != null) {
        return Texts.clean(label.getText());
      }

      // A field is often wrapped, with a button or an icon, in a panel that holds no labels of its
      // own. Then
      // the label sits next to the wrapper.
      if (climbs == MAX_WRAPPERS || holdsLabels(form)) {
        return null;
      }

      anchor = form;
    }

    return null;
  }

  private static boolean holdsLabels(Container container) {
    for (Component child : container.getComponents()) {
      if (isFreeLabel(child)) {
        return true;
      }
    }

    return false;
  }

  private static @Nullable JLabel toTheLeft(Container form, Component anchor, Rectangle field) {
    JLabel nearest = null;
    int nearestGap = Integer.MAX_VALUE;

    for (Component sibling : form.getComponents()) {
      if (!isFreeLabel(sibling)) {
        continue;
      }

      Rectangle label = sibling.getBounds();
      int gap = field.x - (label.x + label.width);

      if (sharesRow(label, field) && gap >= -SLACK && gap < nearestGap) {
        nearest = (JLabel) sibling;
        nearestGap = gap;
      }
    }

    return nearest != null && nothingBetween(form, anchor, nearest.getBounds(), field)
        ? nearest
        : null;
  }

  private static @Nullable JLabel above(Container form, Rectangle field) {
    JLabel nearest = null;
    int nearestGap = Integer.MAX_VALUE;

    for (Component sibling : form.getComponents()) {
      if (!isFreeLabel(sibling)) {
        continue;
      }

      Rectangle label = sibling.getBounds();
      int gap = field.y - (label.y + label.height);
      boolean leftAligned = Math.abs(label.x - field.x) <= SLACK;

      if (leftAligned && gap >= -SLACK && gap <= MAX_GAP_ABOVE && gap < nearestGap) {
        nearest = (JLabel) sibling;
        nearestGap = gap;
      }
    }

    return nearest;
  }

  /**
   * A visible label with text that isn't already tied to some component through {@code
   * setLabelFor}.
   */
  private static boolean isFreeLabel(Component c) {
    return c instanceof JLabel label
        && label.isVisible()
        && label.getLabelFor() == null
        && Texts.clean(label.getText()) != null;
  }

  /** Whether two boxes share a row: they overlap from top to bottom. */
  static boolean sharesRow(Rectangle a, Rectangle b) {
    return a.y < b.y + b.height && b.y < a.y + a.height;
  }

  /**
   * False if another component sits between the label and the field, in which case the label names
   * that one.
   */
  private static boolean nothingBetween(
      Container form, Component anchor, Rectangle label, Rectangle field) {
    for (Component sibling : form.getComponents()) {
      if (sibling == anchor || sibling instanceof JLabel || !sibling.isVisible()) {
        continue;
      }

      Rectangle other = sibling.getBounds();

      if (sharesRow(other, field) && other.x >= label.x + label.width && other.x < field.x) {
        return false;
      }
    }

    return true;
  }
}
