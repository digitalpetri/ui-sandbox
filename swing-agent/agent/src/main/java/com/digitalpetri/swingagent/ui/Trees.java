package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JTree;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import org.jspecify.annotations.Nullable;

/** Reads and drives a JTree by the texts its rows show. */
final class Trees {

  private Trees() {}

  /**
   * How far a path of texts could be followed through the tree's model.
   *
   * @param path the node the whole path leads to; null if a segment is missing.
   * @param deepest the last node that did match; null if not even the first segment matched.
   * @param missing the first segment that didn't match; null if none is missing.
   * @param available the texts on offer where {@code missing} was looked for, as a failure lists
   *     them: the first of them, each cut where a text is cut.
   */
  record Resolution(
      @Nullable TreePath path,
      @Nullable TreePath deepest,
      @Nullable String missing,
      List<@Nullable Object> available) {}

  /** How many of the texts on offer a failure lists. */
  private static final int MAX_AVAILABLE = 50;

  /** The text a row shows, through the tree's renderer; null if it shows none or masks it. */
  static @Nullable String text(JTree tree, TreePath path) {
    return shown(tree, path).text();
  }

  /** What a row shows, through the tree's renderer: its text, or that it is masked. */
  static Shown shown(JTree tree, TreePath path) {
    Object value = path.getLastPathComponent();
    int row = tree.getRowForPath(path);

    boolean selected = tree.isPathSelected(path);
    boolean expanded = tree.isExpanded(path);
    boolean leaf = tree.getModel().isLeaf(value);

    try {
      Component renderer =
          tree.getCellRenderer()
              .getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);

      Rectangle bounds = row >= 0 ? tree.getRowBounds(row) : null;

      Shown shown = Texts.shown(renderer, null, bounds != null ? bounds.getSize() : null);

      if (shown.isMasked() || shown.text() != null) {
        return shown;
      }
    } catch (RuntimeException | Error e) {
      Faults.unlessTheJvms(e);

      // Not the model's own text in its place: that may be what the renderer was hiding.
      return Shown.failed(e);
    }

    // A renderer that sets no text paints the row itself. What it painted can't be read, so the
    // tree's own
    // text for the value stands in.
    return Shown.text(
        Texts.clean(tree.convertValueToText(value, selected, expanded, leaf, row, false)));
  }

  /** The texts along a path, starting at the top visible level. */
  static List<@Nullable String> texts(JTree tree, TreePath path) {
    List<@Nullable String> texts = new ArrayList<>();

    for (TreePath step = path; step != null; step = step.getParentPath()) {
      texts.add(0, text(tree, step));
    }

    return tree.isRootVisible() ? texts : texts.subList(1, texts.size());
  }

  /**
   * Adds the rows currently showing, as far as there is room: text, depth, and whether each is
   * expanded or selected. If the rows end before {@code maxItems} of them for want of room, {@code
   * truncated} says so.
   */
  static void describe(JTree tree, Map<String, Object> json, int maxItems, Room room) {
    int rowCount = tree.getRowCount();
    int hiddenLevels = tree.isRootVisible() ? 1 : 2;

    List<Map<String, Object>> rows = new ArrayList<>();

    json.put(Fields.ROW_COUNT, rowCount);
    json.put(Fields.ROWS, rows);

    for (int row = 0; row < Math.min(rowCount, maxItems); row++) {
      TreePath path = tree.getPathForRow(row);

      Map<String, Object> item = new LinkedHashMap<>();
      shown(tree, path).putInto(item, "text");
      item.put(Fields.DEPTH, path.getPathCount() - hiddenLevels);

      if (!tree.getModel().isLeaf(path.getLastPathComponent())) {
        item.put(Fields.EXPANDED, tree.isExpanded(path));
      }

      if (tree.isRowSelected(row)) {
        item.put(Fields.SELECTED, true);
      }

      if (!room.take(item)) {
        json.put(Fields.TRUNCATED, true);

        break;
      }

      rows.add(item);
    }
  }

  /**
   * Follows {@code segments} through the model, whether or not the nodes are expanded on screen.
   *
   * @throws ToolException {@link Code#AMBIGUOUS} if two siblings show the same text; a tree can't
   *     be addressed by text past that point.
   */
  static Resolution resolve(JTree tree, List<String> segments) throws ToolException {
    TreeModel model = tree.getModel();
    Object root = model != null ? model.getRoot() : null;

    if (model == null || root == null) {
      return new Resolution(null, null, segments.get(0), List.of());
    }

    TreePath current = new TreePath(root);
    int next = 0;

    if (tree.isRootVisible()) {
      String rootText = text(tree, current);

      if (!segments.get(0).equals(rootText)) {
        return new Resolution(
            null, null, segments.get(0), reported(List.of(String.valueOf(rootText))));
      }

      next = 1;
    }

    for (; next < segments.size(); next++) {
      String segment = segments.get(next);
      Object parent = current.getLastPathComponent();

      // A node can have any number of children, so they are gone through one at a time and never
      // listed
      // whole: the first of their texts are kept for a failure to report, and the matches are
      // counted.
      List<String> available = new ArrayList<>();
      TreePath match = null;
      int matches = 0;

      for (int i = 0; i < model.getChildCount(parent); i++) {
        TreePath child = current.pathByAddingChild(model.getChild(parent, i));
        String childText = text(tree, child);

        if (available.size() < MAX_AVAILABLE) {
          available.add(String.valueOf(childText));
        }

        if (segment.equals(childText)) {
          match = match != null ? match : child;
          matches++;
        }
      }

      if (match == null) {
        return new Resolution(null, current, segment, reported(available));
      }

      if (matches > 1) {
        throw new ToolException(
                Code.AMBIGUOUS,
                matches + " tree nodes under " + texts(tree, current) + " show \"" + segment + "\"")
            .with(Fields.PATH, segments.subList(0, next + 1));
      }

      current = match;
    }

    return new Resolution(current, current, null, List.of());
  }

  /** Texts as a failure lists them: each cut where a text is cut, as far as a hint has room. */
  private static List<@Nullable Object> reported(List<String> texts) {
    Room room = Room.forAHint();
    List<@Nullable Object> reported = new ArrayList<>();

    for (String text : texts) {
      Object cut = Texts.cut(text);

      if (!room.take(cut)) {
        break;
      }

      reported.add(cut);
    }

    return reported;
  }

  /**
   * Selects a node through the selection model, expanding its ancestors and scrolling it into view.
   */
  static void select(JTree tree, TreePath path) {
    tree.setSelectionPath(path);
    tree.scrollPathToVisible(path);
  }

  /**
   * The row's rectangle within the tree, after making it visible; null if the tree can't show it.
   */
  static @Nullable Rectangle reveal(JTree tree, TreePath path) {
    tree.scrollPathToVisible(path);

    return tree.getPathBounds(path);
  }

  /**
   * The selection and the rows showing, or with a path, what the tree holds at that node: up to
   * {@code limit} of its children, as far as there is room. Children that end before the limit for
   * want of room say so with {@code truncated}.
   */
  static Map<String, Object> read(JTree tree, @Nullable List<String> segments, int limit, Room room)
      throws ToolException {

    Map<String, Object> json = new LinkedHashMap<>();

    if (segments == null) {
      // The rows take their room first. What is selected is told beside them, if there is room
      // left.
      Map<String, Object> rows = new LinkedHashMap<>();

      describe(tree, rows, limit, room);
      putSelectedPaths(tree, json, room);

      json.putAll(rows);

      return json;
    }

    Resolution resolution = resolve(tree, segments);
    TreePath path = resolution.path();

    if (path == null) {
      throw notFound(tree, segments, resolution);
    }

    TreeModel model = tree.getModel();
    Object node = path.getLastPathComponent();

    boolean leaf = model.isLeaf(node);
    int childCount = leaf ? 0 : model.getChildCount(node);

    List<@Nullable Object> children = new ArrayList<>();

    json.put(Fields.PATH, cut(texts(tree, path)));
    json.put(Fields.LEAF, leaf);
    json.put(Fields.EXPANDED, tree.isExpanded(path));
    json.put(Fields.SELECTED, tree.isPathSelected(path));
    json.put(Fields.CHILD_COUNT, childCount);
    json.put(Fields.CHILDREN, children);

    // One at a time: a node can have any number of children, and only these are wanted.
    for (int i = 0; i < Math.min(childCount, limit); i++) {
      Object child = shown(tree, path.pathByAddingChild(model.getChild(node, i))).json();

      if (!room.take(child)) {
        json.put(Fields.TRUNCATED, true);

        break;
      }

      children.add(child);
    }

    return json;
  }

  /**
   * Reports the selected paths: all of them if there is room, and otherwise only how many are
   * selected.
   */
  private static void putSelectedPaths(JTree tree, Map<String, Object> json, Room room) {
    int count = tree.getSelectionCount();

    List<List<@Nullable Object>> selection = new ArrayList<>();
    long size = 2;

    // Counted before it is listed: every row of a large tree can be selected at once.
    boolean fits = room.has(count * 8L);
    TreePath[] paths = fits ? tree.getSelectionPaths() : null;

    if (paths != null) {
      for (TreePath path : paths) {
        List<@Nullable Object> texts = cut(texts(tree, path));

        size += Room.sizeOf(texts) + 1;

        if (!room.has(size)) {
          fits = false;

          break;
        }

        selection.add(texts);
      }
    }

    if (fits && room.takeIfThereIs(size)) {
      json.put(Fields.SELECTED_PATHS, selection);
    } else {
      json.put(Fields.SELECTED_PATHS_COUNT, count);
    }
  }

  /** The texts along a path as an answer carries them, each cut where a text is cut. */
  static List<@Nullable Object> cut(List<@Nullable String> texts) {
    List<@Nullable Object> cut = new ArrayList<>();

    for (String text : texts) {
      cut.add(Texts.cut(text));
    }

    return cut;
  }

  static ToolException notFound(JTree tree, List<String> segments, Resolution resolution) {
    TreePath deepest = resolution.deepest();

    return new ToolException(
            Code.NOT_FOUND, "no tree node \"" + resolution.missing() + "\" along " + segments)
        .with(Fields.MATCHED, deepest != null ? cut(texts(tree, deepest)) : List.of())
        .with(Fields.MISSING, resolution.missing())
        .with(Fields.AVAILABLE, resolution.available());
  }
}
