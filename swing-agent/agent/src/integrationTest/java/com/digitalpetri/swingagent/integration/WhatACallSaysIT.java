package com.digitalpetri.swingagent.integration;

import static com.digitalpetri.swingagent.testing.Nodes.flatten;
import static com.digitalpetri.swingagent.testing.Nodes.named;
import static com.digitalpetri.swingagent.testing.Nodes.texts;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * What a call says of itself, on the sample application and over the wire, where only a real
 * display shows it: what an action brought up and took away, what became of one that kept the event
 * thread or was aimed at something covered, and what the JVM and its display are.
 *
 * <p>The application is this class's own. Each test puts back what it changes, and each first
 * checks that the one before it did.
 */
@DrivesSampleApp(options = "-Dsample.reports.menu=on")
@Tag("display")
class WhatACallSaysIT {

  /** Where the answer to {@code server/discover} says which JVM the agent is in. */
  private static final String JVM = "com.digitalpetri.swingagent/jvm";

  private static final Map<String, Object> MENU_BAR = Map.of("role", "menubar");
  private static final Map<String, Object> DIALOG = Map.of("role", "dialog");
  private static final Map<String, Object> FILE_MENU = Map.of("role", "menu", "text", "File");

  /** The button of the tool bar, which shares its caption with one in the items' panel. */
  private static final Map<String, Object> REFRESH =
      Map.of("role", "button", "text", "Refresh", "within", "toolbar");

  @BeforeEach
  void startFromTheMainWindowAlone(AgentClient agent) {
    assertEquals(
        List.of("mainWindow"),
        texts(agent.ok("observe", Map.of("max_items", 1)).get("windows"), "name"),
        "the test before this one left a window open");
  }

  // What discovery says of a display can be measured only on a real one.
  @Test
  void discoverySaysWhatTheJvmAndItsDisplayAreWithoutAPicture(AgentClient agent) {
    // Asked now, with the window up: what was asked when the client connected may have been before
    // it.
    JsonNode jvm = agent.mcp().discover().path("_meta").path(JVM);

    // The application says which Java it runs, in its status bar.
    assertEquals(
        agent.read(Map.of("name", "runtime")).get("value").asText(),
        "Java " + jvm.get("java").asText());
    assertEquals(
        System.getProperty("os.name") + " " + System.getProperty("os.arch"),
        jvm.get("os").asText());

    // The display, as AWT has it: whose it is, where it begins, how large it is, and how its units
    // scale.
    JsonNode display = jvm.get("display");

    assertEquals(Boolean.getBoolean("swingagent.ownDisplay"), display.get("own").asBoolean());
    assertEquals(2, display.get("origin").size(), display.toString());
    assertTrue(display.get("scale").asDouble() >= 1.0, display.toString());
    assertFalse(display.has("headless"), display.toString());

    // The rectangle that covers every screen: with one screen, that screen.
    if (display.get("screens").asInt() == 1) {
      assertEquals(
          List.of(
              display.get("origin").get(0).asInt(),
              display.get("origin").get(1).asInt(),
              display.get("size").get(0).asInt(),
              display.get("size").get(1).asInt()),
          List.of(
              display.get("everyScreen").get(0).asInt(),
              display.get("everyScreen").get(1).asInt(),
              display.get("everyScreen").get(2).asInt(),
              display.get("everyScreen").get(3).asInt()));
    }

    // The window the agent reports lies on the display it reports.
    JsonNode window =
        named(flatten(agent.ok("observe").get("windows")), "mainWindow").get("bounds");

    int left = display.get("origin").get(0).asInt();
    int top = display.get("origin").get(1).asInt();

    assertTrue(
        window.get(0).asInt() >= left
            && window.get(1).asInt() >= top
            && right(window) <= left + display.get("size").get(0).asInt()
            && bottom(window) <= top + display.get("size").get(1).asInt(),
        "the window is at " + window + " and the display is " + display);

    // The look and feel the application chose, which is the JDK's own on every system.
    assertEquals("javax.swing.plaf.metal.MetalLookAndFeel", jvm.get("lookAndFeel").asText());
  }

  // Real popups and modal dialogs, by events and by real input, are what opened and closed are
  // recorded from.
  @Test
  void anActionSaysWhichWindowsAndPopupsItBroughtUpAndTookAway(AgentClient agent) {
    // A menu pressed through itself brings up its popup, in the turn that pressed it.
    JsonNode opening = agent.ok("perform", Map.of("action", "click", "query", FILE_MENU));

    assertEquals(List.of("popupmenu"), texts(opening.get("opened"), "role"), opening.toString());
    assertEquals(0, opening.get("closed").size(), opening.toString());

    // A press on the menu that is open takes the popup away again.
    JsonNode closing =
        agent.ok("perform", Map.of("action", "click", "query", FILE_MENU, "method", "events"));

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals(List.of("popupmenu"), texts(closing.get("closed"), "role"), closing.toString());
    assertEquals(0, closing.get("opened").size(), closing.toString());
    assertEquals(
        opening.get("opened").get(0).get("ref"),
        closing.get("closed").get(0).get("ref"),
        "the popup that went is not the one that came");

    if (Boolean.getBoolean("swingagent.ownDisplay")) {
      // By real input too, which is read a turn after it was delivered.
      JsonNode pressed =
          agent.ok("perform", Map.of("action", "click", "query", FILE_MENU, "method", "robot"));

      assertEquals(List.of("popupmenu"), texts(pressed.get("opened"), "role"), pressed.toString());

      JsonNode again =
          agent.ok("perform", Map.of("action", "click", "query", FILE_MENU, "method", "robot"));

      agent.ok("settle", Map.of("quiet_ms", 20));

      assertEquals(List.of("popupmenu"), texts(again.get("closed"), "role"), again.toString());
    }

    // A menu item that opens a modal dialog is still running inside it when the call answers: the
    // dialog is what blocks, and it is what the action opened.
    JsonNode form =
        agent.ok(
            "perform",
            Map.of("action", "select", "query", MENU_BAR, "path", List.of("File", "New Item…")));

    agent.ok("settle", Map.of("quiet_ms", 20));

    try {
      assertEquals(List.of("dialog"), texts(form.get("opened"), "role"), form.toString());
      assertEquals("New Item", form.get("opened").get(0).get("text").asText());
      assertEquals(
          form.get("blockedBy").get(0).get("ref"),
          form.get("opened").get(0).get("ref"),
          form.toString());
    } finally {
      // Closed by what its close button sends, which says which window went.
      JsonNode closed = agent.ok("perform", Map.of("action", "close", "query", DIALOG));

      agent.ok("settle", Map.of("quiet_ms", 20));

      assertEquals(List.of("dialog"), texts(closed.get("closed"), "role"), closed.toString());
      assertEquals(form.get("opened").get(0).get("ref"), closed.get("closed").get(0).get("ref"));
    }
  }

  // On a real display: an action that keeps the event thread, and one aimed at something covered,
  // say what became of them.
  @Test
  void anActionThatKeepsTheEventThreadAndOneThatIsCoveredSayWhatBecameOfThem(AgentClient agent) {
    Map<String, Object> summary = Map.of("name", "summary");

    // A menu item whose listener keeps the event thread for a second and a half. The call is
    // answered when its own time is up: the action had started, it may still take effect, and this
    // is where it is.
    JsonNode slow =
        agent.error(
            "perform",
            Map.of(
                "action",
                "select",
                "query",
                MENU_BAR,
                "path",
                List.of("Reports", "Busy Summary…"),
                "timeout_ms",
                200));

    assertEquals("edt_timeout", slow.get("code").asText(), slow.toString());
    assertTrue(slow.get("started").asBoolean(), slow.toString());
    assertTrue(slow.get("stuckAt").toString().contains("sample.Reports"), slow.toString());

    // And it does take effect: the window it was about to show comes, and a caller that looked
    // finds it.
    assertEquals(
        1,
        agent
            .ok("locate", Map.of("query", summary, "until", "present", "timeout_ms", 20_000))
            .get("matchCount")
            .asInt());

    agent.ok("perform", Map.of("action", "close", "query", summary));
    agent.ok("settle", Map.of("quiet_ms", 20));

    // A pane laid over the whole window, which takes every click. A click sent to a button under it
    // is refused, with what it was aimed at, and nothing is pressed.
    Map<String, Object> cover =
        Map.of(
            "action", "select", "query", MENU_BAR, "path", List.of("Reports", "Cover the Window"));

    String before = agent.read(Map.of("name", "status")).get("value").asText();

    agent.ok("perform", cover);
    agent.ok("settle", Map.of("quiet_ms", 20));

    try {
      JsonNode covered =
          agent.error("perform", Map.of("action", "click", "query", REFRESH, "method", "events"));

      assertEquals("obscured", covered.get("code").asText(), covered.toString());
      assertEquals("Refresh", covered.get("target").get("text").asText());

      if (Boolean.getBoolean("swingagent.ownDisplay")) {
        // Real input is held back the same way: the click would land on the pane.
        assertEquals(
            "obscured",
            agent.errorCode(
                "perform", Map.of("action", "click", "query", REFRESH, "method", "robot")));
      }

      assertEquals(
          before,
          agent.read(Map.of("name", "status")).get("value").asText(),
          "a button was pressed");
    } finally {
      // A menu item is fired through itself, which needs no place on screen: the pane does not
      // cover that.
      agent.ok("perform", cover);
      agent.ok("settle", Map.of("quiet_ms", 20));
    }

    // With the pane gone the same click is taken.
    agent.ok("perform", Map.of("action", "click", "query", REFRESH, "method", "events"));
    agent.ok("settle");

    assertEquals(
        "Refreshed from tool bar", agent.read(Map.of("name", "status")).get("value").asText());
  }

  private static int right(JsonNode bounds) {
    return bounds.get(0).asInt() + bounds.get(2).asInt();
  }

  private static int bottom(JsonNode bounds) {
    return bounds.get(1).asInt() + bounds.get(3).asInt();
  }
}
