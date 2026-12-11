package com.digitalpetri.swingagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.Agent.Settings;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentSettingsTest {

  // The agent acts on the application for whoever holds the token: unless told otherwise it listens
  // on loopback alone.
  @Test
  void aTokenAloneBindsLoopbackOnTheFirstFreePortOfTheDefaultRange() {
    Settings settings = Settings.from(Map.of("SWING_AGENT_TOKEN", "secret"));

    assertEquals(new Settings("127.0.0.1", 7800, 7815, "secret", false, null), settings);
  }

  // An agent with no token would let anyone who reaches the port drive the application.
  @Test
  void refusesToServeWithoutAToken() {
    IllegalStateException missing =
        assertThrows(IllegalStateException.class, () -> Settings.from(Map.of()));

    assertTrue(missing.getMessage().contains("SWING_AGENT_TOKEN"), missing.getMessage());

    assertThrows(
        IllegalStateException.class, () -> Settings.from(Map.of("SWING_AGENT_TOKEN", "  ")));
  }

  // A token with letters outside ASCII was taken from one client and refused from another: a
  // header's bytes are each client's guess.
  @Test
  void aTokenIsVisibleAsciiAndOneThatIsNotIsRefusedWithoutBeingWrittenOut() {
    // What a client may put after "Bearer": letters, digits and the marks between them.
    String every = "AZaz09-._~+/=!#$%&'*^`|:;,<>?@[]{}()\\\"";

    assertEquals(every, Settings.from(Map.of("SWING_AGENT_TOKEN", " " + every + " ")).token());

    // A letter outside ASCII is one sequence of bytes to one client and another to the next, and a
    // space or
    // a control character would not survive a header at all.
    for (String token :
        new String[] {
          "caf\u00e9-token", "\u5bc6\u7801", "two words", "tab\ttoken", "be\u0007ll", "del\u007f"
        }) {
      IllegalStateException refused =
          assertThrows(
              IllegalStateException.class,
              () -> Settings.from(Map.of("SWING_AGENT_TOKEN", token)),
              token);

      assertTrue(
          refused.getMessage().startsWith("SWING_AGENT_TOKEN holds a character"),
          refused.getMessage());
      assertTrue(!refused.getMessage().contains(token), "the refusal writes the token out");
    }
  }

  // Left to choose, the agent clicked and captured on a developer's own screen; only a plain yes
  // from the launcher allows it.
  @Test
  void
      theDisplayIsTakenForAPersonsUnlessTheLauncherSaysItIsTheApplicationsOwnAndWhatSaysNeitherIsRefused() {
    assertFalse(Settings.from(Map.of("SWING_AGENT_TOKEN", "secret")).ownDisplay());

    for (String no : new String[] {"no", "NO", " no ", "", "  "}) {
      assertFalse(
          Settings.from(Map.of("SWING_AGENT_TOKEN", "secret", "SWING_AGENT_OWN_DISPLAY", no))
              .ownDisplay(),
          no);
    }

    for (String yes : new String[] {"yes", "YES", " Yes "}) {
      assertTrue(
          Settings.from(Map.of("SWING_AGENT_TOKEN", "secret", "SWING_AGENT_OWN_DISPLAY", yes))
              .ownDisplay(),
          yes);
    }

    // A launcher that meant yes and wrote something else must not get no without being told, and
    // one that
    // wrote the number of a display must not get yes.
    for (String unclear : new String[] {"true", "on", "1", "own", "robot", "false", "off", ":99"}) {
      IllegalStateException refused =
          assertThrows(
              IllegalStateException.class,
              () ->
                  Settings.from(
                      Map.of("SWING_AGENT_TOKEN", "secret", "SWING_AGENT_OWN_DISPLAY", unclear)),
              unclear);

      assertEquals(
          "SWING_AGENT_OWN_DISPLAY is neither yes nor no: " + unclear, refused.getMessage());
    }

    // The name the tools give a caller is the one the launcher sets.
    assertEquals(
        Settings.OWN_DISPLAY_VARIABLE, com.digitalpetri.swingagent.ui.OwnDisplaySetting.name());
  }
}
