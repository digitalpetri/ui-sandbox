package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * What the agent does on a display that is the application's own, which its launcher has said: real
 * input, a capture of the whole display, and what a coordinate is there.
 *
 * <p>None of it may be done on a person's display, so none of it runs unless the run says that the
 * display is the tests' own, as a container's is.
 */
@Tag("display")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OwnDisplayIT {

  private static final String TOKEN = "own-display-token";

  private static final Map<String, Object> COUNT = Map.of("role", "button", "text", "Count");
  private static final Map<String, Object> COUNTED = Map.of("name", "counted");
  private static final Map<String, Object> MARK = Map.of("name", "mark");
  private static final Map<String, Object> KEY = Map.of("name", "key");
  private static final Map<String, Object> TYPED = Map.of("name", "typed");

  private Application application;

  @BeforeAll
  void startApplication() throws Exception {
    application = Application.start("own-display", "--mark", "--key", "--gestures", "--log=100");
  }

  @AfterAll
  void stopApplication() {
    if (application != null) {
      application.close();
    }
  }

  // Bounds the agent reports are drawn on its capture of the display: only a real display shows
  // that they line up.
  @Test
  @Order(1)
  void aCaptureOfTheWholeDisplayIsAsLargeAsAwtTakesTheDisplayToBeAndBoundsIndexStraightIntoIt()
      throws Exception {
    AgentClient agent = application.agent;

    agent.ok("settle", Map.of("quiet_ms", 20));

    // What AWT takes the display to be, as the application itself says.
    String[] display = application.probe.ask("display").get(0).split("\\|");

    List<Integer> displayBounds =
        List.of(
            Integer.parseInt(display[1]),
            Integer.parseInt(display[2]),
            Integer.parseInt(display[3]),
            Integer.parseInt(display[4]));

    System.out.println(
        "the display, to AWT: "
            + displayBounds
            + ", at "
            + display[5]
            + " of its pixels to a unit");

    // A screenshot of no component is the whole display, through Robot.
    AgentClient.Result whole = agent.call("screenshot", Map.of());

    assertFalse(whole.isError(), whole.text());
    assertNotNull(whole.body());
    assertEquals("robot", whole.body().get("method").asText());
    assertEquals(displayBounds, ints(whole.body().get("bounds")));

    // One pixel for each of AWT's units: as the description says, and as the picture is.
    BufferedImage screen = picture(whole);

    assertEquals(displayBounds.get(2), whole.body().get("width").asInt());
    assertEquals(displayBounds.get(3), whole.body().get("height").asInt());
    assertEquals(displayBounds.get(2), screen.getWidth());
    assertEquals(displayBounds.get(3), screen.getHeight());

    // A mark whose pixels are known: a frame of one colour, one pixel wide, around another.
    List<Integer> mark =
        ints(agent.ok("describe", Map.of("query", MARK)).get("node").get("bounds"));

    assertEquals(List.of(40, 24), mark.subList(2, 4));

    int left = mark.get(0) - displayBounds.get(0);
    int top = mark.get(1) - displayBounds.get(1);

    // Its bounds index straight into the picture of the display, to the pixel: the frame is where
    // the bounds begin and end, the filling is one pixel in, and one pixel out is neither.
    assertEquals(Probe.Mark.FRAME, screen.getRGB(left, top) & 0xFFFFFF, "the top left corner");
    assertEquals(
        Probe.Mark.FRAME, screen.getRGB(left + 39, top + 23) & 0xFFFFFF, "the bottom right corner");
    assertEquals(Probe.Mark.FILL, screen.getRGB(left + 1, top + 1) & 0xFFFFFF, "one pixel in");
    assertEquals(
        Probe.Mark.FILL, screen.getRGB(left + 38, top + 22) & 0xFFFFFF, "one pixel in, at the end");

    for (int[] outside :
        new int[][] {
          {left - 1, top}, {left, top - 1}, {left + 40, top + 23}, {left + 39, top + 24}
        }) {
      int pixel = screen.getRGB(outside[0], outside[1]) & 0xFFFFFF;

      assertFalse(
          pixel == Probe.Mark.FRAME || pixel == Probe.Mark.FILL, "the mark reaches one pixel out");
    }

    // And the mark as it paints itself is, pixel for pixel, the mark as the display shows it.
    AgentClient.Result painted = agent.call("screenshot", Map.of("query", MARK));

    assertFalse(painted.isError(), painted.text());
    assertEquals("component", painted.body().get("method").asText());

    BufferedImage itself = picture(painted);

    assertEquals(40, itself.getWidth());
    assertEquals(24, itself.getHeight());

    int differing = 0;

    for (int y = 0; y < 24; y++) {
      for (int x = 0; x < 40; x++) {
        if ((screen.getRGB(left + x, top + y) & 0xFFFFFF) != (itself.getRGB(x, y) & 0xFFFFFF)) {
          differing++;
        }
      }
    }

    assertEquals(
        0, differing, "of the mark's 960 pixels, so many differ between the display and itself");

    // And one component as the screen shows it is that part of the display.
    AgentClient.Result captured =
        agent.call("screenshot", Map.of("query", COUNT, "method", "robot"));

    assertFalse(captured.isError(), captured.text());
    assertEquals("robot", captured.body().get("method").asText());

    List<Integer> countBounds =
        ints(agent.ok("describe", Map.of("query", COUNT)).get("node").get("bounds"));

    assertEquals(countBounds, ints(captured.body().get("bounds")));
    assertEquals(countBounds.get(2), picture(captured).getWidth());
  }

  // Real input had never run in the agent's own tests: only a display of the tests' own can show it
  // reaches the application.
  @Test
  @Order(2)
  void realInputReachesTheApplicationAndSaysThatItWasRealInput() {
    AgentClient agent = application.agent;

    // Asked for by name, on a button that a call on the component would press as well.
    JsonNode clicked =
        agent.ok("perform", Map.of("action", "click", "query", COUNT, "method", "robot"));

    assertEquals("robot", clicked.get("method").asText(), clicked.toString());

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("1", agent.read(COUNTED).get("value").asText());

    // A double click has no other form, so auto sends real input for it.
    JsonNode twice = agent.ok("perform", Map.of("action", "double_click", "query", COUNT));

    assertEquals("robot", twice.get("method").asText(), twice.toString());

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("3", agent.read(COUNTED).get("value").asText());
  }

  // On a real display: the key of an on-screen keyboard types only when a real click is sent to it.
  @Test
  @Order(3)
  void aButtonThatOnlyListensForTheMouseIsSentARealClickWhereTheMethodIsLeftToTheAgent() {
    AgentClient agent = application.agent;

    // A key types on the mouse's press and hears nothing of a press through the button. So the
    // agent, left to choose, sends the click as input, and says so.
    JsonNode pressed = agent.ok("perform", Map.of("action", "click", "query", KEY));

    assertEquals("robot", pressed.get("method").asText(), pressed.toString());
    assertTrue(pressed.get("taken").asBoolean(), pressed.toString());
    assertEquals("key", pressed.get("took").get("name").asText());

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("typed:Q", agent.read(TYPED).get("value").asText());

    // Asked for by name, the press through the button is made, and the answer says nothing took
    // it.
    JsonNode through =
        agent.ok("perform", Map.of("action", "click", "query", KEY, "method", "component"));

    assertEquals("component", through.get("method").asText(), through.toString());
    assertFalse(through.get("taken").asBoolean(), through.toString());
    assertFalse(through.has("took"), through.toString());

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("typed:Q", agent.read(TYPED).get("value").asText());
  }

  // A tooltip comes up and the real wheel turns only on a real display.
  @Test
  @Order(4)
  void aHoverBringsUpATooltipAndAScrollTurnsTheRealWheel() {
    AgentClient agent = application.agent;

    // Left to choose, a hover is real input: the pointer goes over the button and stays, and the
    // tooltip Swing brings up for it is what the result says came up.
    JsonNode hovered = agent.ok("perform", Map.of("action", "hover", "query", COUNT));

    assertEquals("robot", hovered.get("method").asText(), hovered.toString());
    assertEquals("Counts by one", hovered.path("tooltip").asText(), hovered.toString());

    // Away again, over something that has no tooltip: nothing comes up, and nothing is waited
    // for.
    JsonNode away =
        agent.ok("perform", Map.of("action", "hover", "query", Map.of("name", "canvas")));

    assertTrue(away.path("tooltip").isMissingNode(), away.toString());

    // By events, asked for by name, Swing brings the tooltip up as well: it goes by the events a
    // component is sent, and asks no pointer where it is.
    JsonNode byEvents =
        agent.ok("perform", Map.of("action", "hover", "query", COUNT, "method", "events"));

    assertEquals("events", byEvents.get("method").asText());
    assertEquals("Counts by one", byEvents.path("tooltip").asText(), byEvents.toString());

    // The real wheel, over a table with a hundred rows of which a few show.
    Map<String, Object> log = Map.of("name", "log");

    JsonNode wheel =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "scroll",
                "query",
                log,
                "direction",
                "down",
                "amount",
                3,
                "method",
                "robot"));

    assertEquals("robot", wheel.get("method").asText(), wheel.toString());
    assertTrue(
        wheel.get("view").get("shows").get(1).asInt() > 0,
        "the real wheel moved nothing: " + wheel);

    // And back to the top through the scroll bar, which is what a scroll is when left to choose.
    JsonNode back =
        agent.ok(
            "perform", Map.of("action", "scroll", "query", log, "direction", "up", "amount", 100));

    assertEquals("component", back.get("method").asText());
    assertEquals(0, back.get("view").get("shows").get(1).asInt(), back.toString());
  }

  // Swing's drag and drop takes a drag only from real input on a real display.
  @Test
  @Order(5)
  void aDragIsCarriedByDragAndDropOntoAnItemAndOntoAPointAndSaysWhetherItWasTaken() {
    AgentClient agent = application.agent;

    Map<String, Object> from = Map.of("name", "from");
    Map<String, Object> dropped = Map.of("name", "dropped");
    Map<String, Object> canvas = Map.of("name", "canvas");

    // An item of one list onto an item of another: Swing's drag and drop, which only real input
    // begins.
    JsonNode ontoAnItem =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                from,
                "item",
                "Valve",
                "to",
                Map.of("query", Map.of("name", "onto"), "index", 1)));

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("robot", ontoAnItem.get("method").asText(), ontoAnItem.toString());
    assertEquals("Valve on Slot B at index 1", agent.read(dropped).get("value").asText());
    assertTrue(ontoAnItem.get("dropped").path("accepted").asBoolean(), ontoAnItem.toString());
    assertEquals("onto", ontoAnItem.get("dropped").get("target").get("name").asText());

    // At a point of a component nobody can see into, in that component's own units.
    JsonNode atAPoint =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                from,
                "item",
                "Tank",
                "to",
                Map.of("query", Map.of("name", "page"), "at", List.of(30, 20))));

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("Tank on the page at 30,20", agent.read(dropped).get("value").asText());
    assertEquals(
        List.of(30, 20),
        List.of(
            atAPoint.get("dropped").get("at").get(0).asInt(),
            atAPoint.get("dropped").get("at").get(1).asInt()));
    assertEquals("page", atAPoint.get("dropped").get("on").get("name").asText());
    assertTrue(atAPoint.get("dropped").path("accepted").asBoolean(), atAPoint.toString());

    // Onto something that takes no drop: drag and drop says that it was not taken.
    JsonNode refusedDrop =
        agent.ok(
            "perform",
            Map.of("action", "drag", "query", from, "item", "Pump", "to", Map.of("query", canvas)));

    assertFalse(
        refusedDrop.get("dropped").path("accepted").asBoolean(true), refusedDrop.toString());
    assertEquals("Tank on the page at 30,20", agent.read(dropped).get("value").asText());

    // Synthesized events can't begin drag and drop, and say so.
    assertEquals(
        "unsupported",
        agent.errorCode(
            "perform",
            Map.of(
                "action", "drag",
                "query", from,
                "item", "Valve",
                "to", Map.of("query", Map.of("name", "onto"), "index", 0),
                "method", "events")));

    // The drag a component follows by itself is made of events, and of real input as well.
    Map<String, Object> followed = Map.of("name", "followed");

    agent.ok(
        "perform",
        Map.of(
            "action",
            "drag",
            "query",
            canvas,
            "at",
            List.of(10, 10),
            "to",
            Map.of("query", canvas, "at", List.of(90, 40)),
            "method",
            "events"));
    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("pressed 10,10 released 90,40", agent.read(followed).get("value").asText());

    JsonNode real =
        agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                canvas,
                "at",
                List.of(20, 20),
                "to",
                Map.of("query", canvas, "at", List.of(80, 30))));

    agent.ok("settle", Map.of("quiet_ms", 20));

    assertEquals("pressed 20,20 released 80,30", agent.read(followed).get("value").asText());
    assertTrue(real.get("dropped").path("accepted").isMissingNode(), "nobody was asked: " + real);
  }

  /** A probe with a window, told that the display is its own. */
  private record Application(ProbeProcess probe, AgentClient agent) implements AutoCloseable {

    static Application start(String name, String... options) throws Exception {
      // Only where the run says so. Anywhere else the display may be a person's.
      assumeTrue(
          Boolean.getBoolean("swingagent.ownDisplay"), "this needs a display of the tests' own");

      int port = ProbeProcess.freePort();

      ProbeProcess.Launch launch =
          ProbeProcess.named(name)
              .serving(TOKEN, port)
              .withWindow()
              .environment("SWING_AGENT_OWN_DISPLAY", "yes");

      for (String option : options) {
        int value = option.indexOf('=');

        if (value < 0) {
          launch.flag(option);
        } else {
          launch.argument(option.substring(0, value), option.substring(value + 1));
        }
      }

      ProbeProcess probe = launch.start();

      try {
        probe.awaitReady();
        probe.await("the agent to serve", () -> ProbeProcess.serves(port));

        return new Application(probe, AgentClient.connect(port, TOKEN));
      } catch (Exception | Error e) {
        probe.close();

        throw e;
      }
    }

    @Override
    public void close() {
      agent.close();
      probe.close();
    }
  }

  private static BufferedImage picture(AgentClient.Result result) throws IOException {
    return ImageIO.read(new ByteArrayInputStream(result.image()));
  }

  private static List<Integer> ints(JsonNode array) {
    return com.digitalpetri.swingagent.testing.Nodes.ints(array);
  }
}
