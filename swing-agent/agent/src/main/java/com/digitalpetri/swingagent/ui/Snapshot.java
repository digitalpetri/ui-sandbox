package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JComboBox;
import javax.swing.JMenuBar;
import javax.swing.JSpinner;
import javax.swing.table.JTableHeader;
import javax.swing.text.JTextComponent;
import org.jspecify.annotations.Nullable;

/**
 * The pruned tree of everything showing, as of one moment on the event dispatch thread.
 *
 * <p>Pruning keeps what a user could name or act on. Containers that only arrange their children
 * are dropped and their children move up, unless the container has a name or a title. Scroll bars,
 * separators, renderer panes and similar furniture are dropped outright. A table's header is kept,
 * under its table, with its columns as its items.
 *
 * <p>One component can't break the snapshot. A component that fails when asked about itself is
 * kept, with what could be read and an {@code error}, and the rest of the UI is described as usual.
 */
final class Snapshot {

  /**
   * An anonymous custom-painted leaf this large is likely a canvas worth reporting rather than
   * decoration.
   */
  private static final int SIGNIFICANT_SIZE = 64;

  private final Refs refs;
  private final List<UiNode> tops = new ArrayList<>();
  private final List<UiNode> nodes = new ArrayList<>();
  private final Map<Component, UiNode> byComponent = new IdentityHashMap<>();

  private Snapshot(Refs refs) {
    this.refs = refs;
  }

  /**
   * Captures everything that is showing under the given roots. Call on the event dispatch thread.
   */
  static Snapshot capture(Refs refs, Roots roots) {
    // A describer's time is counted within one look at the UI, and this is where a look begins.
    Describers.lookBegins();

    Snapshot snapshot = new Snapshot(refs);

    for (Component top : roots.showing()) {
      snapshot.captureTop(top);
    }

    return snapshot;
  }

  /** The showing windows, in the order AWT lists them. */
  List<UiNode> windows() {
    return tops;
  }

  /**
   * Every node, depth first. This is the order in which {@code locate} lists matches and {@code
   * nth} counts.
   */
  List<UiNode> nodes() {
    return nodes;
  }

  /** The node for a component, or null if the component isn't showing or was pruned. */
  @Nullable UiNode find(Component component) {
    return byComponent.get(component);
  }

  /** Whether a component is one of the windows this snapshot was taken of. */
  boolean isTop(Component component) {
    UiNode node = byComponent.get(component);

    return node != null && node.top == component;
  }

  /**
   * The node for a showing component: the snapshot's own, or a bare one if the snapshot pruned the
   * component. A ref or keyboard focus can still mean a component that is no longer distinctive
   * enough to keep.
   */
  UiNode nodeOf(Component component) {
    UiNode node = byComponent.get(component);

    if (node == null) {
      node = new UiNode(component, topOf(component));
      node.ref = refs.of(component);
    }

    return node;
  }

  /**
   * The kept nodes above a node, from its window inward. A window has none: its owner is not its
   * container.
   */
  List<UiNode> ancestors(UiNode node) {
    List<UiNode> ancestors = new ArrayList<>();

    if (isTopLevel(node.component)) {
      return ancestors;
    }

    for (Component parent = holderOf(node.component); parent != null; parent = holderOf(parent)) {
      UiNode kept = byComponent.get(parent);

      if (kept != null) {
        ancestors.add(0, kept);
      }

      if (isTopLevel(parent)) {
        break;
      }
    }

    return ancestors;
  }

  /**
   * The component a component is held in, as a person reads its window: its container, but for a
   * table's header, which Swing puts in the scroll pane's column header and a person reads as the
   * table's own. So the header is {@code within} its table, and the table is among its ancestors.
   * Null for a component that has no container.
   */
  static @Nullable Component holderOf(Component component) {
    if (component instanceof JTableHeader header
        && header.getTable() != null
        && header.getTable().getTableHeader() == header) {
      return header.getTable();
    }

    return component.getParent();
  }

  /**
   * True for a window, and for whatever stands in a window's place in this snapshot. Containment
   * stops there.
   */
  boolean isTopLevel(Component component) {
    return component instanceof Window || isTop(component);
  }

  private Component topOf(Component component) {
    Component top = component;

    while (!isTopLevel(top) && top.getParent() != null) {
      top = top.getParent();
    }

    return top;
  }

  private void captureTop(Component top) {
    UiNode node = new UiNode(top, top);
    node.ref = refs.of(top);

    int mark = nodes.size();

    register(node);
    collectInside(top, node, node);

    // Tooltip and empty popup windows have nothing to offer.
    if (node.children.isEmpty() && node.isAnonymous() && node.error == null) {
      nodes.subList(mark, nodes.size()).clear();
      byComponent.remove(top);
      return;
    }

    tops.add(node);
  }

  /**
   * What is left to go through of one component's insides.
   *
   * @param rest the components not yet looked at.
   * @param node the node of the component whose insides these are, which takes the blame if they
   *     can't be gone through.
   * @param owner the kept node that what is found here hangs under: {@code node} itself, or its
   *     nearest kept ancestor.
   * @param editorsOnly true inside a combo box or a spinner, where only a text editor is worth
   *     keeping and the arrow buttons and the popup's plumbing are noise.
   */
  private record Inside(Iterator<Component> rest, UiNode node, UiNode owner, boolean editorsOnly) {}

  /**
   * Collects everything inside a window, in the order a person reads it: a component, then what is
   * inside it, then the component after it.
   *
   * <p>The components still to be gone through are kept in a list and not on the stack, one call
   * inside the next, so a tree of components may be as deep as an application makes it.
   */
  private void collectInside(Component top, UiNode topNode, UiNode owner) {
    Deque<Inside> open = new ArrayDeque<>();

    enter(top, topNode, owner, open);

    while (!open.isEmpty()) {
      Inside inside = open.peekLast();

      try {
        if (!inside.rest.hasNext()) {
          open.removeLast();
        } else if (inside.editorsOnly) {
          collectEditor(inside.rest.next(), inside, topNode, open);
        } else {
          collect(inside.rest.next(), inside.owner, topNode, open);
        }
      } catch (RuntimeException | Error e) {
        Faults.unlessTheJvms(e);

        // Whatever was being gone through for this component is given up, and the component says
        // why.
        inside.node.note(Fields.CHILDREN, e);

        while (!open.isEmpty() && open.peekLast().node == inside.node) {
          open.removeLast();
        }
      }
    }
  }

  private void collect(Component component, UiNode parent, UiNode top, Deque<Inside> open) {
    Throwable unreadable = null;

    try {
      if (!component.isVisible() || Roles.isNoise(component)) {
        return;
      }

      // A menu bar the OS draws, as on macOS, takes no room in its window. Its items can still be
      // fired by
      // path.
      boolean hasNoArea = component.getWidth() <= 0 || component.getHeight() <= 0;

      if (hasNoArea
          && !(component instanceof JMenuBar)
          && !UiNode.isEmptyInItsScrollPane(component)) {
        return;
      }
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      unreadable = e;
    }

    UiNode node = new UiNode(component, top.component);

    if (unreadable != null) {
      node.note("visibility", unreadable);
    }

    // A table's header hangs under its table, where the table came first, as a scroll pane holds
    // the two.
    UiNode table = component instanceof JTableHeader ? byComponent.get(holderOf(component)) : null;
    UiNode owner = table != null ? table : parent;

    if (isWorthKeeping(node)) {
      node.ref = refs.of(component);

      owner.children.add(node);
      register(node);

      owner = node;
    }

    enter(component, node, owner, open);
  }

  /**
   * One of the components inside a combo box or a spinner: kept if it is the text editor, looked
   * into if not.
   */
  private void collectEditor(Component child, Inside inside, UiNode top, Deque<Inside> open) {
    if (!child.isVisible()) {
      return;
    }

    if (child instanceof JTextComponent) {
      collect(child, inside.owner, top, open);
    } else if (child instanceof Container nested) {
      open.addLast(
          new Inside(
              Arrays.asList(nested.getComponents()).iterator(), inside.node, inside.owner, true));
    }
  }

  /**
   * Puts a component's insides next in line to be gone through.
   *
   * @param node the component's own node, which takes the blame if its children can't be listed.
   * @param owner the kept node the children hang under: {@code node} itself, or its nearest kept
   *     ancestor.
   */
  private static void enter(Component component, UiNode node, UiNode owner, Deque<Inside> open) {
    try {
      if (component instanceof Container container) {
        // The arrow buttons and popup plumbing of a combo box or a spinner are noise; the text
        // editor is
        // the part worth addressing.
        boolean editorsOnly = component instanceof JComboBox || component instanceof JSpinner;

        open.addLast(
            new Inside(
                Arrays.asList(container.getComponents()).iterator(), node, owner, editorsOnly));
      }
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      node.note(Fields.CHILDREN, e);
    }
  }

  private static boolean isWorthKeeping(UiNode node) {
    if (node.name != null || node.error != null || node.described != null) {
      return true;
    }

    return switch (node.role) {
      case Roles.PANEL -> node.accessibleName != null;
      case Roles.CUSTOM ->
          node.accessibleName != null || node.tooltip != null || isSignificantLeaf(node.component);
      case Roles.LABEL -> node.text != null || node.tooltip != null;
      default -> true;
    };
  }

  /** A custom leaf that reacts to the mouse, or is big enough to be a canvas. */
  private static boolean isSignificantLeaf(Component component) {
    boolean large =
        component.getWidth() >= SIGNIFICANT_SIZE && component.getHeight() >= SIGNIFICANT_SIZE;

    return large || component.getMouseListeners().length > 0;
  }

  private void register(UiNode node) {
    nodes.add(node);
    byComponent.put(node.component, node);
  }

  /**
   * Renders subtrees as JSON, stopping once {@code maxNodes} nodes are out, or once the answer has
   * reached the size an answer may be.
   *
   * @return an object with the trees under {@code windows}, the number of nodes rendered, and
   *     {@code truncated} if either limit cut anything off.
   */
  static Map<String, Object> describe(List<UiNode> roots, int maxNodes, int maxItems) {
    Budget budget = new Budget(maxNodes, Room.forOneAnswer());
    List<Map<String, Object>> trees = new ArrayList<>();

    for (UiNode root : roots) {
      if (budget.isSpent()) {
        break;
      }

      trees.add(describe(root, budget, maxItems));
    }

    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.WINDOWS, trees);
    json.put(Fields.NODE_COUNT, maxNodes - budget.remaining);

    // Nodes left out, or a node's rows or items stopped short: either way this is not the whole of
    // it.
    if (budget.cut || budget.room.isSpent()) {
      json.put(Fields.TRUNCATED, true);
    }

    return json;
  }

  /**
   * A node with the contents of its tree, table or list, as far as they could be read and as far as
   * there is room.
   *
   * @param room what the answer this node is part of has room for.
   */
  static Map<String, Object> describeWithContents(UiNode node, int maxItems, Room room) {
    Map<String, Object> contents = new LinkedHashMap<>();

    try {
      Items.describe(node, contents, maxItems, room);
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      contents.clear();
      node.note("contents", e);
    }

    Map<String, Object> json = node.describe();
    json.remove(Fields.ERROR);

    // The node's own few fields. Its contents took their room as they were read.
    room.take(json);

    json.putAll(contents);

    if (node.error != null) {
      json.put(Fields.ERROR, Texts.truncate(node.error, Bounds.TEXT_MAX_CHARS));
    }

    return json;
  }

  /**
   * A node that is being rendered: what is rendered of it so far, and the children still to come.
   *
   * @param json the node as it goes into the answer.
   * @param rest its children that are not rendered yet.
   * @param children its children that are.
   */
  private record Rendering(
      Map<String, Object> json, Iterator<UiNode> rest, List<Map<String, Object>> children) {

    static Rendering of(UiNode node, Budget budget, int maxItems) {
      budget.remaining--;

      return new Rendering(
          describeWithContents(node, maxItems, budget.room),
          node.children.iterator(),
          new ArrayList<>());
    }

    /**
     * Nothing more of this node's children is coming: those that were rendered go into the node.
     */
    void finish() {
      if (!children.isEmpty()) {
        json.put(Fields.CHILDREN, children);
      }
    }
  }

  /**
   * A node and what is beneath it, as far as the budget and {@link Bounds#TREE_MAX_DEPTH} allow.
   *
   * <p>The nodes whose children are still coming are kept in a list and not on the stack, so the
   * depth of a tree costs none.
   */
  private static Map<String, Object> describe(UiNode root, Budget budget, int maxItems) {
    Deque<Rendering> open = new ArrayDeque<>();

    Rendering top = Rendering.of(root, budget, maxItems);

    open.addLast(top);

    while (!open.isEmpty()) {
      Rendering node = open.peekLast();

      if (!node.rest.hasNext()) {
        node.finish();
        open.removeLast();

        continue;
      }

      // There is another child, and no room for it or no depth left: the node says that it holds
      // more.
      boolean tooDeep = open.size() >= Bounds.TREE_MAX_DEPTH;

      if (tooDeep || budget.isSpent()) {
        budget.cut = true;

        node.json.put(Fields.TRUNCATED, true);
        node.finish();
        open.removeLast();

        continue;
      }

      Rendering child = Rendering.of(node.rest.next(), budget, maxItems);

      node.children.add(child.json);
      open.addLast(child);
    }

    return top.json;
  }

  /**
   * How many more nodes a rendering may emit and how much room it has, and whether it had to leave
   * any out.
   */
  private static final class Budget {

    private final Room room;

    private int remaining;
    private boolean cut;

    Budget(int nodes, Room room) {
      this.remaining = nodes;
      this.room = room;
    }

    /**
     * Call only when there is another node to render: a true answer means that node is being left
     * out.
     */
    boolean isSpent() {
      if (remaining <= 0 || room.isSpent()) {
        cut = true;
      }

      return cut;
    }
  }
}
