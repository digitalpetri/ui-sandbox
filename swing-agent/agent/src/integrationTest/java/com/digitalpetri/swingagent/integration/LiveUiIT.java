package com.digitalpetri.swingagent.integration;

import static com.digitalpetri.swingagent.testing.Nodes.flatten;
import static com.digitalpetri.swingagent.testing.Nodes.named;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * What only a real window shows about the agent: a native text field that masks what it holds.
 *
 * <p>The application is this class's own. The tests don't depend on each other: each puts back what
 * it changes, and each first checks that the one before it did.
 */
@DrivesSampleApp
@Tag("display")
class LiveUiIT {

  /** Everything the sign-in form holds that the screen shows as dots or stars. */
  private static final List<String> SECRETS = List.of("hunter2", "4711", "s3cret!");

  private static final Map<String, Object> MENU_BAR = Map.of("role", "menubar");
  private static final Map<String, Object> SAVED_LOGINS = Map.of("name", "savedLogins");

  @BeforeEach
  void startFromTheMainWindowAlone(AgentClient agent) {
    assertEquals(
        0,
        agent.ok("locate", Map.of("query", Map.of("role", "dialog"))).get("matchCount").asInt(),
        "the test before this one left a dialog open");
  }

  // Only a real window has a native text field that masks: what it holds is never reported or
  // searched.
  @Test
  void nothingTheScreenMasksIsReportedOrSearched(AgentClient agent) {
    agent.ok(
        "perform",
        Map.of("action", "select", "query", MENU_BAR, "path", List.of("File", "Sign In…")));

    try {
      agent.ok("settle");

      // observe: the whole form, with each of the three ways an application masks what it shows.
      List<JsonNode> form =
          flatten(shown(agent, "observe", Map.of("window", "Sign In")).get("windows"));

      assertEquals(
          "operator", named(form, "user").get("text").asText(), "what is not masked is still read");

      assertMasked(named(form, "password").get("text"), 7);

      // An AWT text field with an echo character: the screen shows stars.
      assertMasked(named(form, "pin").get("text"), 4);

      // A column drawn by a password field: the screen shows dots.
      for (JsonNode row : named(form, "savedLogins").get("rows")) {
        assertTrue(row.get(0).isTextual(), row.toString());
        assertMasked(row.get(1), 7);
      }

      // describe and read, of each.
      for (String name : List.of("password", "pin")) {
        Map<String, Object> field = Map.of("name", name);
        int length = name.equals("pin") ? 4 : 7;

        assertMasked(
            shown(agent, "describe", Map.of("query", field)).get("node").get("text"), length);
        assertMasked(shown(agent, "read", Map.of("query", field)).get("value"), length);
      }

      JsonNode logins = shown(agent, "read", Map.of("query", SAVED_LOGINS));

      assertEquals(2, logins.get("rowCount").asInt());
      assertMasked(logins.get("rows").get(1).get(1), 7);

      JsonNode cell =
          shown(agent, "read", Map.of("query", SAVED_LOGINS, "row", 1, "column", "Password"));

      assertEquals(1, cell.get("row").asInt());
      assertMasked(cell.get("value"), 7);

      // What is masked can't be searched for either: a search that found it would say what it is.
      for (String secret : SECRETS) {
        for (String match : List.of("exact", "contains")) {
          Map<String, Object> query = Map.of("text", secret.substring(0, 4), "match", match);

          JsonNode located = shown(agent, "locate", Map.of("query", query));

          assertEquals(0, located.get("matchCount").asInt(), query.toString());
        }
      }

      Map<String, Object> byPassword = Map.of("column", "Password", "text", "hunter2");
      Map<String, Object> byUser = Map.of("column", "User", "text", "admin");

      assertEquals(
          "not_found", failed(agent, "read", Map.of("query", SAVED_LOGINS, "row", byPassword)));
      assertEquals(
          "not_found", failed(agent, "read", Map.of("query", SAVED_LOGINS, "item", "s3cret!")));
      assertEquals(
          "not_found",
          failed(
              agent,
              "perform",
              Map.of("action", "select", "query", SAVED_LOGINS, "item", "hunter2")));

      // The row itself is still found by what it does show, and its masked cell comes back masked.
      JsonNode admin =
          shown(agent, "read", Map.of("query", SAVED_LOGINS, "row", byUser, "column", "Password"));

      assertEquals(1, admin.get("row").asInt());

      // Typing into a masked field works, and what was typed is not echoed back.
      JsonNode typed =
          shown(
              agent,
              "perform",
              Map.of("action", "type", "query", Map.of("name", "password"), "text", "hunter2"));

      assertMasked(typed.get("target").get("text"), 7);
    } finally {
      agent.ok(
          "perform",
          Map.of(
              "action",
              "click",
              "query",
              Map.of("role", "button", "text", "Cancel", "window", "Sign In")));
      agent.ok("settle");
    }
  }

  /**
   * Calls a tool, asserts that it succeeded and that nothing in its answer is one of the secrets.
   */
  private static JsonNode shown(AgentClient agent, String tool, Map<String, Object> arguments) {
    AgentClient.Result result = agent.call(tool, arguments);

    assertFalse(result.isError(), tool + " " + arguments + " failed: " + result.text());
    assertNoSecret(tool, result);

    JsonNode body = result.body();

    assertNotNull(body, result.text());

    return body;
  }

  /** Calls a tool, asserts that it failed and that nothing in its answer is one of the secrets. */
  private static String failed(AgentClient agent, String tool, Map<String, Object> arguments) {
    AgentClient.Result result = agent.call(tool, arguments);

    assertTrue(result.isError(), tool + " " + arguments + " should have failed: " + result.text());
    assertNotNull(result.body(), result.text());

    // The request named the secret. The answer may repeat what it was asked, and nothing else.
    String asked = String.valueOf(arguments);

    for (String secret : SECRETS) {
      if (!asked.contains(secret)) {
        assertFalse(
            result.text().contains(secret), tool + " gave away " + secret + ": " + result.text());
      }
    }

    return result.body().get("error").get("code").asText();
  }

  private static void assertNoSecret(String tool, AgentClient.Result result) {
    for (String secret : SECRETS) {
      assertFalse(
          result.text().contains(secret), tool + " gave away " + secret + ": " + result.text());
    }
  }

  /**
   * Asserts that what stands where a text would be is masked: it says so, says how long the text
   * is, and says nothing else.
   */
  private static void assertMasked(@Nullable JsonNode reported, int length) {
    assertNotNull(reported, "nothing is reported where the masked text would be");
    assertTrue(reported.path("masked").asBoolean(), "not marked as masked: " + reported);
    assertEquals(length, reported.path("length").asInt(), reported.toString());
    assertEquals(2, reported.size(), reported.toString());
  }
}
