package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Finds the nodes a query describes, and the nodes a scope stands for.
 *
 * <p>It reports every match and never chooses among them: a caller that wants one of several says
 * which with {@code nth}.
 *
 * <p>A scope is a ref or a name everywhere: {@code query.window}, {@code query.within}, {@code
 * observe.window} and {@code observe.root}. One that names nothing showing is not an error here. It
 * is an empty scope, and what that means is the caller's to say: {@code locate} answers with no
 * matches, a tool that needs a target fails.
 *
 * <p>A ref claims one specific component. It is stale once that component is no longer displayable:
 * disposed, or removed from its window. That is a fact about the component, read at the time of the
 * call, and never depends on whether the garbage collector has run.
 */
final class Locator {

  private static final int MAX_CANDIDATES = 10;

  /** How many near matches a query that matched nothing is told of. */
  private static final int MAX_NEAR = 5;

  private static final int MAX_HIDDEN_VISITED = 20_000;

  private Locator() {}

  /**
   * Every node a query describes, in snapshot order, whatever its {@code nth}.
   *
   * @throws ToolException {@link Code#STALE_REF} if a scope is a ref that is unknown or gone.
   */
  static List<UiNode> find(Snapshot snapshot, Refs refs, Query query) throws ToolException {
    Set<Component> windows =
        query.window() != null
            ? componentsOf(windowScope(snapshot, refs, query.window(), query.contains()))
            : null;

    Set<Component> ancestors =
        query.within() != null
            ? componentsOf(componentScope(snapshot, refs, query.within()))
            : null;

    List<UiNode> matches = new ArrayList<>();

    for (UiNode node : snapshot.nodes()) {
      if (windows != null && !windows.contains(node.top)) {
        continue;
      }

      if (ancestors != null && !isWithin(snapshot, node.component, ancestors)) {
        continue;
      }

      if (query.matches(node)) {
        matches.add(node);
      }
    }

    return matches;
  }

  /**
   * The matches a query's {@code nth} leaves: all of them without one, otherwise that one, or none.
   */
  static List<UiNode> selected(List<UiNode> matches, @Nullable Integer nth) {
    if (nth == null) {
      return matches;
    }

    return nth < matches.size() ? List.of(matches.get(nth)) : List.of();
  }

  /**
   * What nearly matched a query that matched nothing: components that fit it but for one thing,
   * each with {@code why}, the thing it differs in. A few of them, and never an answer: nothing is
   * acted on that the query did not match. They are what a caller shows a person, or tries by name,
   * when a query it kept no longer matches.
   *
   * <p>Besides what shows, a query that names a component is told of one with that name that does
   * not show: hidden, or in a tab that is not selected.
   */
  static List<Map<String, Object>> near(Snapshot snapshot, Refs refs, Query query) {
    List<Map<String, Object>> near = new ArrayList<>();
    Set<Component> listed = new HashSet<>();

    for (Map.Entry<String, Query> nearly : query.relaxed().entrySet()) {
      List<UiNode> found;

      try {
        found = find(snapshot, refs, nearly.getValue());
      } catch (ToolException e) {
        // A scope that is stale or matches no window: nothing is near by that way.
        continue;
      }

      for (UiNode node : found) {
        if (near.size() == MAX_NEAR) {
          return near;
        }

        if (listed.add(node.component)) {
          Map<String, Object> one = describe(snapshot, node);
          one.put(Fields.WHY, nearly.getKey());

          near.add(one);
        }
      }
    }

    if (query.name() != null && near.size() < MAX_NEAR) {
      Component hidden = notShowing(snapshot, query.name());

      if (hidden != null) {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put(Fields.NAME, query.name());
        one.put(Fields.ROLE, Roles.of(hidden));
        one.put(Fields.WHY, "not showing");

        near.add(one);
      }
    }

    return near;
  }

  /** A component with a name that is in some window and does not show, or null. */
  private static @Nullable Component notShowing(Snapshot snapshot, String name) {
    // Every window there is, showing or not, and whatever else the snapshot took for a window.
    Set<Component> tops = new LinkedHashSet<>(List.of(Window.getWindows()));

    for (UiNode node : snapshot.nodes()) {
      tops.add(node.top);
    }

    Deque<Component> toVisit = new ArrayDeque<>(tops);
    int visited = 0;

    // Bounded: an application can hold a great many components that show nowhere.
    while (!toVisit.isEmpty() && visited++ < MAX_HIDDEN_VISITED) {
      Component component = toVisit.pop();

      if (name.equals(component.getName()) && !component.isShowing()) {
        return component;
      }

      if (component instanceof Container container) {
        toVisit.addAll(List.of(container.getComponents()));
      }
    }

    return null;
  }

  /**
   * The components a query looks within: those its {@code within} stands for, or none where it has
   * none.
   *
   * @throws ToolException {@link Code#STALE_REF} if the scope is a ref that is unknown or gone.
   */
  static Set<Component> within(Snapshot snapshot, Refs refs, Query query) throws ToolException {
    return query.within() != null
        ? componentsOf(componentScope(snapshot, refs, query.within()))
        : Set.of();
  }

  /** How many showing components fit a query, whichever of them it then means. */
  static int count(Snapshot snapshot, Refs refs, Query query) throws ToolException {
    return find(snapshot, refs, query).size();
  }

  /**
   * The one node a ref or a query stands for.
   *
   * @throws ToolException {@link Code#STALE_REF}, {@link Code#NOT_SHOWING}, {@link Code#NOT_FOUND},
   *     or {@link Code#AMBIGUOUS} with the candidates.
   */
  static UiNode resolve(Snapshot snapshot, Refs refs, @Nullable String ref, @Nullable Query query)
      throws ToolException {

    if (ref != null && query == null) {
      return byRef(snapshot, refs, ref);
    }

    if (query != null && ref == null) {
      return byQuery(snapshot, refs, query);
    }

    throw new ToolException(Code.INVALID_ARGUMENT, "give exactly one of ref and query");
  }

  private static UiNode byRef(Snapshot snapshot, Refs refs, String ref) throws ToolException {
    Component component = live(refs, ref);

    if (component == null) {
      throw stale(ref);
    }

    if (!component.isShowing()) {
      throw new ToolException(Code.NOT_SHOWING, "the component behind " + ref + " is not showing");
    }

    return snapshot.nodeOf(component);
  }

  private static UiNode byQuery(Snapshot snapshot, Refs refs, Query query) throws ToolException {
    List<UiNode> matches = find(snapshot, refs, query);
    Integer nth = query.nth();

    if (nth != null) {
      if (nth < matches.size()) {
        return matches.get(nth);
      }

      throw new ToolException(
              Code.NOT_FOUND,
              "the query has no match "
                  + nth
                  + ": it matches "
                  + matches.size()
                  + " showing components, counted from 0")
          .with(Fields.MATCH_COUNT, matches.size())
          .with(Fields.PART, "target");
    }

    if (matches.isEmpty()) {
      List<Map<String, Object>> near = near(snapshot, refs, query);

      throw new ToolException(Code.NOT_FOUND, "no showing component matches the query")
          .with(Fields.MATCH_COUNT, 0)
          .with(Fields.PART, "target")
          .with(Fields.NEAR, near.isEmpty() ? null : near);
    }

    if (matches.size() > 1) {
      throw new ToolException(
              Code.AMBIGUOUS,
              matches.size()
                  + " components match the query; narrow it, say which with nth, or use a"
                  + " ref")
          .with(Fields.MATCH_COUNT, matches.size())
          .with(Fields.PART, "target")
          .with(Fields.CANDIDATES, candidates(snapshot, matches));
    }

    return matches.get(0);
  }

  /**
   * The first few of what a query matches, as a failure lists them for a caller to choose among.
   */
  static List<Map<String, Object>> candidates(Snapshot snapshot, Refs refs, Query query)
      throws ToolException {
    return candidates(snapshot, find(snapshot, refs, query));
  }

  private static List<Map<String, Object>> candidates(Snapshot snapshot, List<UiNode> matches) {
    return matches.stream().limit(MAX_CANDIDATES).map(match -> describe(snapshot, match)).toList();
  }

  /**
   * A match as JSON: the node, plus its ancestors under {@code in} as printed strings for a reader.
   */
  static Map<String, Object> describe(Snapshot snapshot, UiNode node) {
    Map<String, Object> json = node.describe();

    List<String> ancestors = snapshot.ancestors(node).stream().map(UiNode::toString).toList();

    if (!ancestors.isEmpty()) {
      json.put(Fields.IN, ancestors);
    }

    return json;
  }

  /**
   * What {@code observe} reports: every showing window, the windows a scope names, or the
   * components a scope names, each as the root of its subtree.
   *
   * @param window a window scope, or null for any window.
   * @param root a component scope, or null to report whole windows.
   * @return the roots, in snapshot order; empty if a scope names nothing showing.
   * @throws ToolException {@link Code#STALE_REF} if a scope is a ref that is unknown or gone.
   */
  static List<UiNode> roots(
      Snapshot snapshot, Refs refs, @Nullable String window, @Nullable String root)
      throws ToolException {

    List<UiNode> windows =
        window != null ? windowScope(snapshot, refs, window, false) : snapshot.windows();

    if (root == null) {
      return windows;
    }

    Set<Component> allowed = componentsOf(windows);

    return componentScope(snapshot, refs, root).stream()
        .filter(node -> allowed.contains(node.top))
        .toList();
  }

  /**
   * The showing windows a scope stands for: the window behind a ref, or every window with that name
   * or title.
   *
   * @param contains whether a title may merely contain the scope's text.
   */
  private static List<UiNode> windowScope(
      Snapshot snapshot, Refs refs, String scope, boolean contains) throws ToolException {

    Component referred = live(refs, scope);

    if (referred != null && !snapshot.isTopLevel(referred)) {
      throw new ToolException(
          Code.INVALID_ARGUMENT, scope + " is not a window; a window scope needs one");
    }

    return scope(
        snapshot,
        refs,
        scope,
        snapshot.windows(),
        window -> scope.equals(window.name) || Texts.matches(scope, window.text, contains));
  }

  /**
   * The showing components a scope stands for: the component behind a ref, or every component with
   * that name.
   */
  private static List<UiNode> componentScope(Snapshot snapshot, Refs refs, String scope)
      throws ToolException {
    return scope(snapshot, refs, scope, snapshot.nodes(), node -> scope.equals(node.name));
  }

  /**
   * Reads a scope as a ref first and as a name second.
   *
   * <p>A ref claims one specific component, so a scope written like a ref that is neither a live
   * ref nor anyone's name is an error rather than an empty scope.
   *
   * @param candidates the nodes a name may mean.
   * @param named whether a candidate goes by the scope's text.
   * @return the nodes in scope, in snapshot order; empty if nothing showing is meant.
   */
  private static List<UiNode> scope(
      Snapshot snapshot, Refs refs, String scope, List<UiNode> candidates, Predicate<UiNode> named)
      throws ToolException {

    Component referred = live(refs, scope);

    if (referred != null) {
      return referred.isShowing() ? List.of(snapshot.nodeOf(referred)) : List.of();
    }

    List<UiNode> matches = candidates.stream().filter(named).toList();

    if (matches.isEmpty() && Refs.hasFormOfRef(scope)) {
      throw stale(scope);
    }

    return matches;
  }

  /** The component behind a ref, if it is still there: known to the agent and still displayable. */
  private static @Nullable Component live(Refs refs, String ref) {
    Component component = refs.resolve(ref);

    return component != null && component.isDisplayable() ? component : null;
  }

  private static ToolException stale(String ref) {
    return new ToolException(Code.STALE_REF, "unknown ref, or its component is gone: " + ref);
  }

  private static Set<Component> componentsOf(List<UiNode> nodes) {
    Set<Component> components = Collections.newSetFromMap(new IdentityHashMap<>());

    for (UiNode node : nodes) {
      components.add(node.component);
    }

    return components;
  }

  /**
   * True if one of {@code ancestors} holds the component, as {@link Snapshot#holderOf} has it: a
   * table holds its header. Containment stops at the component's window.
   */
  private static boolean isWithin(
      Snapshot snapshot, Component component, Set<Component> ancestors) {
    if (snapshot.isTopLevel(component)) {
      return false;
    }

    for (Component parent = Snapshot.holderOf(component);
        parent != null;
        parent = Snapshot.holderOf(parent)) {
      if (ancestors.contains(parent)) {
        return true;
      }

      if (snapshot.isTopLevel(parent)) {
        return false;
      }
    }

    return false;
  }
}
