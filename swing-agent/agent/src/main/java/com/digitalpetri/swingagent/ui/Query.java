package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What a caller knows about the component it wants. The fields combine with AND.
 *
 * @param name the component's name, as set by {@code Component.setName}. Always matched exactly.
 * @param role the component's role, such as {@code button}.
 * @param label what names the component: its accessible name, the label next to it, or, for a
 *     component without text, its tooltip.
 * @param text the text the component shows.
 * @param state what a plugin says the component shows besides its text, such as a color.
 * @param window narrows the search to a window, given by ref, name or title.
 * @param within narrows the search to the descendants of a component, given by ref or name.
 * @param contains if true, label, text, state and window title match as case-insensitive substrings
 *     rather than exactly.
 * @param nth which match is meant, from 0, in the order {@code locate} lists them; null if the
 *     query must match exactly one component wherever one is required.
 */
record Query(
    @Nullable String name,
    @Nullable String role,
    @Nullable String label,
    @Nullable String text,
    @Nullable String state,
    @Nullable String className,
    @Nullable String window,
    @Nullable String within,
    boolean contains,
    @Nullable Integer nth) {

  /** How texts compare. The wire form is the lower-case name. */
  enum Match {
    EXACT,
    CONTAINS
  }

  static Query from(Arguments arguments) throws ToolException {
    Query query =
        new Query(
            arguments.string(Fields.NAME),
            arguments.string(Fields.ROLE),
            arguments.string(Fields.LABEL),
            arguments.string(Fields.TEXT),
            arguments.string(Fields.STATE),
            arguments.string(Fields.CLASS),
            arguments.string(Fields.WINDOW),
            arguments.string(Fields.WITHIN),
            arguments.choice(Fields.MATCH, Match.class, Match.EXACT) == Match.CONTAINS,
            arguments.optionalInteger(Fields.NTH, Bounds.POSITION));

    if (query.name == null
        && query.role == null
        && query.label == null
        && query.text == null
        && query.state == null
        && query.className == null) {
      throw new ToolException(
          Code.INVALID_ARGUMENT,
          "a query needs at least one of name, role, label, text, state, class");
    }

    return query;
  }

  /**
   * The queries that ask for nearly the same: each leaves one thing out, and says in a few words
   * what a match of it differs in. In the order in which a change is likeliest: the same thing
   * somewhere else first.
   */
  Map<String, Query> relaxed() {
    Map<String, Query> nearly = new LinkedHashMap<>();

    if (window != null) {
      nearly.put(
          "in another window",
          new Query(name, role, label, text, state, className, null, within, contains, null));
    }

    if (within != null) {
      nearly.put(
          "outside the ancestor named",
          new Query(name, role, label, text, state, className, window, null, contains, null));
    }

    // Each of what describes the component itself, left out in turn, where something is left to ask
    // by. A broad role and what changes at runtime (state, text) go before what identifies the
    // component (name, label, class), so a failed wait for a state or a text still lists the
    // component the caller named.
    int describing =
        (name != null ? 1 : 0)
            + (role != null ? 1 : 0)
            + (label != null ? 1 : 0)
            + (text != null ? 1 : 0)
            + (state != null ? 1 : 0)
            + (className != null ? 1 : 0);

    if (describing > 1) {
      if (role != null) {
        nearly.put(
            "another role",
            new Query(name, null, label, text, state, className, window, within, contains, null));
      }

      if (state != null) {
        nearly.put(
            "another state",
            new Query(name, role, label, text, null, className, window, within, contains, null));
      }

      if (text != null) {
        nearly.put(
            "another text",
            new Query(name, role, label, null, state, className, window, within, contains, null));
      }

      if (name != null) {
        nearly.put(
            "another name",
            new Query(null, role, label, text, state, className, window, within, contains, null));
      }

      if (label != null) {
        nearly.put(
            "another label",
            new Query(name, role, null, text, state, className, window, within, contains, null));
      }

      if (className != null) {
        nearly.put(
            "another class",
            new Query(name, role, label, text, state, null, window, within, contains, null));
      }
    }

    return nearly;
  }

  /** Whether a node is what the query describes, leaving the scopes and {@code nth} aside. */
  boolean matches(UiNode node) {
    return (name == null || name.equals(node.name))
        && (role == null || role.equals(node.role))
        && (label == null || isLabelOf(label, node))
        && (text == null || Texts.matches(text, node.text, contains))
        && (state == null || Texts.matches(state, node.state, contains))
        && (className == null || isA(node.component.getClass(), className));
  }

  /**
   * Whether a class is the one named or extends it. A class is named in full, as {@code describe}
   * gives it, or by its simple name: an application's own components are often told apart by
   * nothing else.
   */
  private static boolean isA(Class<?> type, String named) {
    for (Class<?> c = type; c != null; c = c.getSuperclass()) {
      if (c.getName().equals(named) || c.getSimpleName().equals(named)) {
        return true;
      }
    }

    return false;
  }

  private boolean isLabelOf(String label, UiNode node) {
    return Texts.matches(label, node.accessibleName, contains)
        || Texts.matches(label, node.label, contains)
        || (node.text == null && Texts.matches(label, node.tooltip, contains));
  }
}
