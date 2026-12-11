package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reads the maps and lists the tools return, for tests that call them without JSON in between. */
public final class Results {

  private Results() {}

  /** A value as a JSON object. */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> object(Object value) {
    return (Map<String, Object>) assertInstanceOf(Map.class, value);
  }

  /** A value as a JSON array of objects. */
  public static List<Map<String, Object>> objects(Object value) {
    List<Map<String, Object>> objects = new ArrayList<>();

    for (Object element : assertInstanceOf(List.class, value)) {
      objects.add(object(element));
    }

    return objects;
  }

  /** Every node of the trees {@code observe} returns, depth first. */
  public static List<Map<String, Object>> flatten(Object trees) {
    List<Map<String, Object>> nodes = new ArrayList<>();

    for (Map<String, Object> tree : objects(trees)) {
      nodes.add(tree);

      if (tree.containsKey("children")) {
        nodes.addAll(flatten(tree.get("children")));
      }
    }

    return nodes;
  }

  /** One field of every object in an array, in order; null where an object has none. */
  public static List<Object> each(Object objects, String field) {
    List<Object> values = new ArrayList<>();

    for (Map<String, Object> object : objects(objects)) {
      values.add(object.get(field));
    }

    return values;
  }

  /** The node with a name, among nodes. */
  public static Map<String, Object> named(List<Map<String, Object>> nodes, String name) {
    return nodes.stream()
        .filter(node -> name.equals(node.get("name")))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no node named " + name + " among " + nodes));
  }
}
