package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SchemasTest {

  /** Every tool's input schema, by the tool's name. */
  static final Map<String, Map<String, Object>> TOOLS = tools();

  private static Map<String, Map<String, Object>> tools() {
    Map<String, Map<String, Object>> tools = new LinkedHashMap<>();
    tools.put("observe", Schemas.OBSERVE);
    tools.put("locate", Schemas.LOCATE);
    tools.put("describe", Schemas.DESCRIBE);
    tools.put("perform", Schemas.PERFORM);
    tools.put("settle", Schemas.SETTLE);
    tools.put("read", Schemas.READ);
    tools.put("screenshot", Schemas.SCREENSHOT);

    return tools;
  }

  // An earlier agent's schemas declared no maximum: a caller must be able to read a limit without
  // hitting it.
  @Test
  void everyIntegerAndNumberDeclaresItsMinimumAndItsMaximum() {
    List<String> numeric = new ArrayList<>();
    List<String> unbounded = new ArrayList<>();

    TOOLS.forEach((tool, schema) ->
        walk(
            tool,
            schema,
            (path, node) -> {
              if (isNumeric(node)) {
                numeric.add(path);

                if (!(node.get("minimum") instanceof Number)
                    || !(node.get("maximum") instanceof Number)) {
                  unbounded.add(path);
                }
              }
            }));

    assertEquals(List.of(), unbounded, "a caller must be able to read a limit without hitting it");

    // The walk has to have reached the arguments it is about, or the assertion above says nothing.
    assertTrue(numeric.contains("locate.limit"), numeric.toString());
    assertTrue(numeric.contains("perform.query.nth"), numeric.toString());
    assertTrue(numeric.contains("perform.row.anyOf[0]"), numeric.toString());
    assertTrue(numeric.contains("perform.row.anyOf[1].nth"), numeric.toString());
    assertTrue(numeric.contains("perform.at[]"), numeric.toString());
    assertTrue(numeric.contains("read.column"), numeric.toString());
    assertTrue(numeric.contains("screenshot.scale"), numeric.toString());
  }

  // Without nth a query must match exactly one component: a default would make the agent choose
  // between matches.
  @Test
  void anArgumentWhoseAbsenceIsNotAValueHasNoDefault() {
    // Without nth a query must match exactly one component; no number says that.
    assertFalse(property(Schemas.QUERY, "nth").containsKey("default"));
    assertFalse(property(Schemas.PERFORM, "index").containsKey("default"));
    assertFalse(property(Schemas.READ, "index").containsKey("default"));
  }

  // Every object of every schema forbids what it does not name, so that a misspelt argument is
  // refused, not ignored.
  @Test
  void noToolAcceptsAnArgumentItDoesNotDeclare() {
    TOOLS.forEach((tool, schema) ->
        walk(
            tool,
            schema,
            (path, node) -> {
              if ("object".equals(node.get("type"))) {
                assertEquals(false, node.get("additionalProperties"), path);
              }
            }));
  }

  /** What the walk does at each schema it reaches. */
  private interface Visitor {
    void visit(String path, Map<String, Object> schema);
  }

  /** Visits a schema and every schema nested in it: properties, array items and alternatives. */
  private static void walk(String path, Map<String, Object> schema, Visitor visitor) {
    visitor.visit(path, schema);

    if (schema.get("properties") instanceof Map<?, ?> properties) {
      properties.forEach((name, property) -> walk(path + "." + name, map(property), visitor));
    }

    if (schema.get("items") instanceof Map<?, ?> items) {
      walk(path + "[]", map(items), visitor);
    }

    if (schema.get("anyOf") instanceof List<?> alternatives) {
      for (int i = 0; i < alternatives.size(); i++) {
        walk(path + ".anyOf[" + i + "]", map(alternatives.get(i)), visitor);
      }
    }
  }

  private static boolean isNumeric(Map<String, Object> schema) {
    Object type = schema.get("type");
    List<?> types = type instanceof List<?> list ? list : List.of(String.valueOf(type));

    return types.contains("integer") || types.contains("number");
  }

  private static Map<String, Object> property(Map<String, Object> schema, String name) {
    return map(map(schema.get("properties")).get(name));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object schema) {
    return (Map<String, Object>) assertInstanceOf(Map.class, schema);
  }
}
