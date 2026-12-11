package com.digitalpetri.swingagent.testing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Reads the trees and arrays the agent's tools return. */
public final class Nodes {

  private Nodes() {}

  /**
   * Every node of the trees {@code observe} returns, depth first.
   *
   * @param trees the array under {@code windows}, or any array of nodes with {@code children}.
   * @return the nodes, parents before their children.
   */
  public static List<JsonNode> flatten(JsonNode trees) {
    List<JsonNode> nodes = new ArrayList<>();

    for (JsonNode tree : trees) {
      nodes.add(tree);

      if (tree.has("children")) {
        nodes.addAll(flatten(tree.get("children")));
      }
    }

    return nodes;
  }

  /**
   * The node with a name.
   *
   * @param nodes where to look.
   * @param name the node's {@code name}.
   * @return the first such node.
   * @throws AssertionError if there is none.
   */
  public static JsonNode named(List<JsonNode> nodes, String name) {
    return nodes.stream()
        .filter(node -> node.path("name").asText().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no node named " + name));
  }

  /**
   * The node with a role and a text.
   *
   * @param nodes where to look.
   * @param role the node's {@code role}.
   * @param text the node's {@code text}.
   * @return the first such node.
   * @throws AssertionError if there is none.
   */
  public static JsonNode captioned(List<JsonNode> nodes, String role, String text) {
    return nodes.stream()
        .filter(node ->
            node.path("role").asText().equals(role) && node.path("text").asText().equals(text))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + role + " captioned " + text));
  }

  /**
   * The elements of a JSON array as strings.
   *
   * @param array a JSON array, or any run of nodes.
   * @return each element's text.
   */
  public static List<String> strings(Iterable<JsonNode> array) {
    List<String> strings = new ArrayList<>();
    array.forEach(element -> strings.add(element.asText()));

    return strings;
  }

  /**
   * The elements of a JSON array as integers.
   *
   * @param array a JSON array of numbers.
   * @return each element's value.
   */
  public static List<Integer> ints(JsonNode array) {
    List<Integer> ints = new ArrayList<>();
    array.forEach(element -> ints.add(element.asInt()));

    return ints;
  }

  /**
   * One field of every node in a run of nodes.
   *
   * @param nodes a JSON array of objects.
   * @param field the field to read from each.
   * @return each node's value for the field, as text; empty where a node has none.
   */
  public static List<String> texts(JsonNode nodes, String field) {
    List<String> texts = new ArrayList<>();
    nodes.forEach(node -> texts.add(node.path(field).asText()));

    return texts;
  }
}
