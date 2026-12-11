package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.awt.Rectangle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import javax.swing.JLabel;
import javax.swing.JSeparator;
import javax.swing.JViewport;
import org.jspecify.annotations.Nullable;

/**
 * What stands beside a component: the component just before it and the one just after it on its
 * line, and the one just under it in its column, among those that share its container. The value a
 * caption stands beside is found so, as a person reads the number in front of the words, or the
 * value drawn under its caption.
 *
 * <p>It is a neighbour on the screen, by where Swing laid the components out, and says nothing of
 * what the application means by the one beside the other. Where a label is tied to its field, the
 * field's accessible name says so in the developer's own word.
 *
 * <p><b>What it reads.</b> Before and after read the component a person sees just before or just
 * after the caption on its line. A component that is hidden where its layout keeps its slot is said
 * to be there and not read. Where the layout closes the gap, what a person then sees beside the
 * caption is read, as on the screen: the read cannot know that something else used to stand there.
 * So {@code text()} holds a value, since a wrong neighbour shows another text, while {@code
 * showing()} and {@code enabled()} say only that something stands there and what state it is in: to
 * hold that a particular value shows, hold its text. A label that shows only an icon is passed
 * over, a component of no size is no neighbour, and a separator ends the line.
 *
 * <p>Where what stands there can't be read, as a label hidden in its slot or one that shows no
 * text, the side lists nothing and says under {@code unread} what stands there and why: {@code
 * hidden} or {@code shows nothing}. Other furniture, such as a filler, is no neighbour.
 *
 * <p><b>On its line</b> is where a person reads one line: a sibling whose middle, from top to
 * bottom, lies within the component's own height, both edges included. A tall sibling whose middle
 * is above or below it is on another line, though the two overlap.
 *
 * <p><b>Just before</b> is the nearest on the line, on the side a person reads first: the left, or
 * the right in a container laid out right to left. A box may overlap its neighbour by {@link
 * Labels#SLACK} and still stand beside it. A gap wider than {@link #MAX_GAP_IN_LINES} lines of the
 * component's own text is no gap a person reads across, and what stands beyond it stands beside
 * nothing. Four lines leave room for a column of captions of different widths before their fields,
 * and keep out a value across half a dialog. Measured in a dialog laid out by hand, on labels 19
 * pixels high: a count stands 6 pixels before its caption, and a combo box 6 pixels after its own.
 *
 * <p><b>In its column</b> is where a person reads down from the component: of the two, the narrower
 * one's middle, from left to right, lies within the wider one, both edges included. A short caption
 * stands over a long value so, and a long caption over a short one. A sibling beside the column,
 * though it overlaps it at an edge, is in another. <b>Just under</b> is the nearest row in the
 * column below the component: the nearest, and every one in the column that shares a row with it,
 * from top to bottom, as a field and a combo box of another height side by side do. The same slack
 * holds, the same reach of {@link #MAX_GAP_IN_LINES} lines, and a separator across the column ends
 * it, as one across the line ends a side.
 *
 * <p><b>Never outside the place.</b> A caption that stands alone in its container stands where the
 * container stands, past two such containers at most, but never past the component the query looked
 * {@code within}: what is beside that is outside it.
 */
final class Beside {

  /** How many of the components on one side an answer describes. */
  static final int MAX_LISTED = 10;

  /** How wide a gap may be, in lines of the component's own text, and still be read across. */
  static final int MAX_GAP_IN_LINES = 4;

  /** How many containers a caption that stands alone in its own is looked past. */
  private static final int MAX_WRAPPERS = 2;

  private Beside() {}

  /**
   * What stands before and after a component on its line, as {@code describe} answers it with
   * {@code beside}. Call on the event dispatch thread, with the snapshot the component was found
   * in.
   *
   * @param places the components the query looked within, which the answer never leaves; empty
   *     where it looked within none.
   * @return {@code before}, {@code after} and {@code under}, each with {@code count}, how many
   *     components a person reads there, {@code nodes}, the first {@link #MAX_LISTED} of them, each
   *     as a node, and, where what stands there can't be read, {@code unread}: each as a node, with
   *     {@code why}. An answer of an older agent has no {@code under}.
   */
  static Map<String, Object> of(Snapshot snapshot, UiNode node, Set<Component> places) {
    Component anchor = anchorOf(snapshot, node.component, places);

    List<Component> before = List.of();
    List<Component> after = List.of();
    List<Component> under = List.of();

    if (anchor != null) {
      Rectangle box = anchor.getBounds();
      int reach = MAX_GAP_IN_LINES * lineHeight(node.component, box);

      List<Component> siblings = siblings(anchor);
      List<Component> separators = separators(anchor);

      List<Component> line = standing(siblings, sibling -> isOnTheLine(sibling, box));
      List<Component> lineEnds = standing(separators, separator -> isOnTheLine(separator, box));

      Gap toTheLeft = sibling -> box.x - right(sibling.getBounds());
      Gap toTheRight = sibling -> sibling.getBounds().x - right(box);

      boolean leftToRight = anchor.getParent().getComponentOrientation().isLeftToRight();

      before = nearest(line, lineEnds, leftToRight ? toTheLeft : toTheRight, reach);
      after = nearest(line, lineEnds, leftToRight ? toTheRight : toTheLeft, reach);

      List<Component> column = standing(siblings, sibling -> isInTheColumn(sibling, box));
      List<Component> columnEnds = standing(separators, separator -> isInTheColumn(separator, box));

      Gap below = sibling -> sibling.getBounds().y - bottom(box);

      under = nearestRow(column, columnEnds, below, reach);
    }

    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.BEFORE, side(snapshot, before));
    json.put(Fields.AFTER, side(snapshot, after));
    json.put(Fields.UNDER, side(snapshot, under));

    return json;
  }

  /**
   * The component whose siblings are its neighbours: the component itself, or its scroll pane where
   * it is scrolled. A component that stands alone in its container stands where the container
   * stands, as a caption wrapped in a panel of its own does, but never where a place stands. Null
   * for a window, which stands beside nothing.
   */
  private static @Nullable Component anchorOf(
      Snapshot snapshot, Component component, Set<Component> places) {
    if (snapshot.isTopLevel(component)) {
      return null;
    }

    Component anchor = component;

    if (component.getParent() instanceof JViewport viewport
        && viewport.getParent() != null
        && !places.contains(viewport.getParent())) {
      anchor = viewport.getParent();
    }

    for (int climbs = 0; climbs < MAX_WRAPPERS; climbs++) {
      Container parent = anchor.getParent();

      if (parent == null
          || snapshot.isTopLevel(parent)
          || places.contains(parent)
          || !siblings(anchor).isEmpty()) {
        break;
      }

      anchor = parent;
    }

    return anchor;
  }

  /**
   * The siblings of a component that could stand beside it, shown or not: all but furniture, a
   * label that shows an icon and no text, and a component of no size, which takes no room.
   */
  private static List<Component> siblings(Component anchor) {
    List<Component> siblings = new ArrayList<>();
    Container parent = anchor.getParent();

    if (parent == null) {
      return siblings;
    }

    for (Component sibling : parent.getComponents()) {
      if (sibling != anchor
          && !Roles.isNoise(sibling)
          && !isAnIcon(sibling)
          && sibling.getWidth() > 0
          && sibling.getHeight() > 0) {
        siblings.add(sibling);
      }
    }

    return siblings;
  }

  /** The separators that share a component's container and show: each ends the line. */
  private static List<Component> separators(Component anchor) {
    List<Component> separators = new ArrayList<>();
    Container parent = anchor.getParent();

    if (parent == null) {
      return separators;
    }

    for (Component sibling : parent.getComponents()) {
      if (sibling instanceof JSeparator && sibling.isVisible()) {
        separators.add(sibling);
      }
    }

    return separators;
  }

  private static boolean isAnIcon(Component component) {
    return component instanceof JLabel label
        && label.getIcon() != null
        && Texts.clean(label.getText()) == null;
  }

  /** Those of the components that stand where the test says. */
  private static List<Component> standing(List<Component> components, Predicate<Rectangle> where) {
    List<Component> standing = new ArrayList<>();

    for (Component component : components) {
      if (where.test(component.getBounds())) {
        standing.add(component);
      }
    }

    return standing;
  }

  /** Whether a sibling's middle, from top to bottom, lies within the component's height. */
  private static boolean isOnTheLine(Rectangle sibling, Rectangle box) {
    int middle = sibling.y + sibling.height / 2;

    return middle >= box.y && middle <= bottom(box);
  }

  /**
   * Whether a sibling is in the component's column: of the two, the narrower one's middle, from
   * left to right, lies within the wider one.
   */
  private static boolean isInTheColumn(Rectangle sibling, Rectangle box) {
    Rectangle narrower = sibling.width <= box.width ? sibling : box;
    Rectangle wider = narrower == sibling ? box : sibling;

    int middle = narrower.x + narrower.width / 2;

    return middle >= wider.x && middle <= right(wider);
  }

  /** How high a line of the component's text is; the height of its box where it has no font. */
  private static int lineHeight(Component component, Rectangle box) {
    if (component.getFont() == null) {
      return box.height;
    }

    FontMetrics metrics = component.getFontMetrics(component.getFont());

    return metrics.getHeight();
  }

  /** A gap, measured from the anchor to a sibling on one side of it. */
  private interface Gap {
    int of(Component sibling);
  }

  /**
   * The siblings on one side that stand nearest: those whose gap is the smallest. Two at the same
   * gap are both there.
   */
  private static List<Component> nearest(
      List<Component> standing, List<Component> separators, Gap gap, int reach) {
    List<Component> nearest = new ArrayList<>();
    int nearestGap = Integer.MAX_VALUE;

    for (Component sibling : withinReach(standing, separators, gap, reach)) {
      int distance = gap.of(sibling);

      if (distance > nearestGap) {
        continue;
      }

      if (distance < nearestGap) {
        nearest.clear();
        nearestGap = distance;
      }

      nearest.add(sibling);
    }

    return nearest;
  }

  /**
   * The row of siblings that stands nearest below: the nearest, and every one in the column that
   * shares a row with it, from top to bottom. Side by side under a wide caption, a field and a
   * combo box of another height, centred on one row, have tops a few pixels apart: both are the
   * row, and neither stands under the caption alone.
   */
  private static List<Component> nearestRow(
      List<Component> column, List<Component> separators, Gap gap, int reach) {
    List<Component> nearest = nearest(column, separators, gap, reach);
    List<Component> row = new ArrayList<>();

    for (Component sibling : withinReach(column, separators, gap, reach)) {
      for (Component one : nearest) {
        if (Labels.sharesRow(sibling.getBounds(), one.getBounds())) {
          row.add(sibling);

          break;
        }
      }
    }

    return row;
  }

  /**
   * The siblings on one side whose gap is not below {@code -SLACK}, not past the reach, and short
   * of the nearest separator on that side, in the order their container holds them.
   */
  private static List<Component> withinReach(
      List<Component> standing, List<Component> separators, Gap gap, int reach) {
    int end = reach + 1;

    for (Component separator : separators) {
      int distance = gap.of(separator);

      if (distance >= -Labels.SLACK && distance < end) {
        end = distance;
      }
    }

    List<Component> within = new ArrayList<>();

    for (Component sibling : standing) {
      int distance = gap.of(sibling);

      if (distance >= -Labels.SLACK && distance < end) {
        within.add(sibling);
      }
    }

    return within;
  }

  /**
   * One side of the answer: what a person reads of the components that stand there, and, where they
   * read nothing there, what stands there and why.
   */
  private static Map<String, Object> side(Snapshot snapshot, List<Component> standing) {
    List<Component> read = new ArrayList<>();
    List<Component> unread = new ArrayList<>();

    for (Component component : standing) {
      List<Component> kept = isShown(component) ? kept(snapshot, component) : List.of();

      if (kept.isEmpty()) {
        unread.add(component);
      } else {
        read.addAll(kept);
      }
    }

    List<Map<String, Object>> nodes = new ArrayList<>();

    for (Component component : read.subList(0, Math.min(read.size(), MAX_LISTED))) {
      nodes.add(snapshot.nodeOf(component).describe());
    }

    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.COUNT, read.size());
    json.put(Fields.NODES, nodes);

    // A component a person reads stands there; one beside it at the same gap that they do not, as
    // a label swapped for it, is no reading of this side.
    if (read.isEmpty() && !unread.isEmpty()) {
      List<Map<String, Object>> why = new ArrayList<>();

      for (Component component : unread.subList(0, Math.min(unread.size(), MAX_LISTED))) {
        Map<String, Object> one = snapshot.nodeOf(component).describe();
        one.put(Fields.WHY, whyUnread(component));

        why.add(one);
      }

      json.put(Fields.UNREAD, why);
    }

    return json;
  }

  private static boolean isShown(Component component) {
    return component.isVisible() && component.getWidth() > 0 && component.getHeight() > 0;
  }

  private static String whyUnread(Component component) {
    return component.isVisible() ? "shows nothing" : "hidden";
  }

  /**
   * What the snapshot keeps of a component: the component itself, or else the kept components
   * nearest beneath it, in the snapshot's order.
   */
  private static List<Component> kept(Snapshot snapshot, Component component) {
    List<Component> kept = new ArrayList<>();
    Deque<Component> toVisit = new ArrayDeque<>();

    toVisit.push(component);

    while (!toVisit.isEmpty()) {
      Component next = toVisit.pop();

      if (snapshot.find(next) != null) {
        kept.add(next);
      } else if (next instanceof Container container && next.isVisible()) {
        Component[] children = container.getComponents();

        // Pushed last to first, so that they come off in the order the container holds them.
        for (int i = children.length - 1; i >= 0; i--) {
          toVisit.push(children[i]);
        }
      }
    }

    return kept;
  }

  private static int right(Rectangle box) {
    return box.x + box.width;
  }

  private static int bottom(Rectangle box) {
    return box.y + box.height;
  }
}
