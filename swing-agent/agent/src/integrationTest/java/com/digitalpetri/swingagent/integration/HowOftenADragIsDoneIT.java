package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * How often a real drag is done to an application. On the probe's bench: a component that moves its
 * own box while carrying a recognizer, a drag source nobody hears, and a transfer handler that is
 * slow to begin drag and drop.
 */
@Tag("display")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class HowOftenADragIsDoneIT {

  private static final String TOKEN = "bench-token";

  private static final Map<String, Object> SHAPES = Map.of("name", "shapes");
  private static final Map<String, Object> TAKEN = Map.of("name", "taken");
  private static final Map<String, Object> COURIER = Map.of("name", "courier");
  private static final Map<String, Object> CRATE = Map.of("name", "crate");

  private Bench bench;

  @BeforeAll
  void startBench() throws Exception {
    bench = Bench.start("bench-shared");
  }

  @AfterAll
  void stopBench() {
    if (bench != null) {
      bench.close();
    }
  }

  // Measured: a second gesture on the agent's own judgement moved a painted box and then cleared
  // the canvas's selection.
  @Test
  @Order(1)
  void aBoxThatACanvasMovesItselfIsMovedOnceThoughTheCanvasHasARecognizer() throws Exception {
    // From a point in the box to another point of the canvas. The recognizer's listener starts
    // nothing, and listeners of the canvas's own move the box.
    JsonNode dragged =
        bench.agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                SHAPES,
                "at",
                List.of(35, 35),
                "to",
                Map.of("query", SHAPES, "at", List.of(120, 70))));

    JsonNode dropped = dragged.get("dropped");

    // What the agent judged, and what it heard: said, and nothing done for it.
    assertEquals("gesture_recognizer", dropped.path("readyBy").asText(), dragged.toString());
    assertFalse(dropped.path("takenUp").asBoolean(true), dragged.toString());
    assertEquals(1, dropped.path("dragsHeard").size(), dragged.toString());
    assertFalse(dropped.has("attempts"), dragged.toString());

    Map<String, String> done = bench.done();

    // A second gesture pressed where the box no longer was, and cleared what was selected.
    assertEquals("1", done.get("boxMoves"), done.toString());
    assertEquals("0", done.get("shapesCleared"), done.toString());
    assertEquals("105,55", done.get("box"), done.toString());
    assertEquals("1", done.get("shapesRecognized"), done.toString());
  }

  // Measured: an item dropped twice, where a drag source nobody heard carried it.
  @Test
  @Order(2)
  void aDropThatADragSourceNobodyHearsCarriesIsMadeOnceThoughTheApplicationSendsARelease()
      throws Exception {

    // The application sends its label a release when its drag and drop has ended. Counted as
    // the release of a drag that nothing took up, it had the agent drop a second time.
    bench.probe.ask("courier-hears-its-end");

    long began = System.nanoTime();

    // As a caller asks that knows drag and drop carried this drag before: the one caller for whom
    // the agent would send a drag again.
    JsonNode dragged =
        bench.agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                COURIER,
                "to",
                Map.of("query", TAKEN, "at", List.of(50, 50)),
                "carriedBy",
                "drag_and_drop"));

    long tookMs = (System.nanoTime() - began) / 1_000_000;

    JsonNode dropped = dragged.get("dropped");

    // The label heard the drag begin and nothing of the way: the system had it. So the agent
    // says nothing of whether it was taken up, and sends nothing more.
    assertFalse(dropped.has("takenUp"), dragged.toString());
    assertFalse(dropped.has("attempts"), dragged.toString());

    Map<String, String> done = bench.done();

    assertEquals("[courier]", done.get("taken"), done.toString());
    assertEquals("1", done.get("courierEnds"), done.toString());

    // And it waits no longer for what it can't hear than it ever did: not the three seconds
    // that a drag it is listening for is given.
    assertTrue(tookMs < 3000, "the call took " + tookMs + " ms");

    System.out.println(
        "[how-often] a drag whose drag source is not heard, from the call to its answer: "
            + tookMs
            + " ms");
  }

  // A handler that takes its time to hand over keeps drag and drop from beginning until the gesture
  // is over: nothing took the drop.
  @Test
  @Order(3)
  void aDragThatDragAndDropTakesUpLateIsStillDropped() throws Exception {
    // The handler takes 600 ms to say what it hands over, on the event thread: drag and drop
    // begins only then, and every move of the gesture is over by then. Without one more move
    // once the event thread has caught up, the drop target never hears of the drag.
    bench.probe.ask("crate-is-slow");

    JsonNode dragged =
        bench.agent.ok(
            "perform",
            Map.of(
                "action",
                "drag",
                "query",
                CRATE,
                "item",
                "Crate",
                "to",
                Map.of("query", TAKEN, "at", List.of(50, 50)),
                "timeout_ms",
                15000));

    JsonNode dropped = dragged.get("dropped");

    assertTrue(dropped.path("takenUp").asBoolean(), dragged.toString());
    assertTrue(dropped.path("accepted").asBoolean(), dragged.toString());
    assertFalse(dropped.has("attempts"), dragged.toString());

    assertEquals("[courier, Crate]", bench.done().get("taken"));
  }

  /** A probe with its bench, told that the display is its own. */
  private record Bench(ProbeProcess probe, AgentClient agent) implements AutoCloseable {

    static Bench start(String name) throws Exception {
      assumeTrue(
          Boolean.getBoolean("swingagent.ownDisplay"), "this needs a display of the tests' own");

      int port = ProbeProcess.freePort();

      ProbeProcess probe =
          ProbeProcess.named(name)
              .serving(TOKEN, port)
              .environment("SWING_AGENT_OWN_DISPLAY", "yes")
              .withWindow()
              .flag("--bench")
              .start();

      try {
        probe.awaitReady();
        probe.await("the agent to serve", () -> ProbeProcess.serves(port));

        AgentClient agent = AgentClient.connect(port, TOKEN);

        agent.ok("settle", Map.of("quiet_ms", 20));

        return new Bench(probe, agent);
      } catch (Exception | Error e) {
        probe.close();

        throw e;
      }
    }

    /** What the drags did to the bench so far, each fact by its name. */
    Map<String, String> done() {
      Map<String, String> done = new LinkedHashMap<>();

      try {
        for (String fact : probe.ask("bench")) {
          int bar = fact.indexOf('|');

          if (bar > 0) {
            done.put(fact.substring(0, bar), fact.substring(bar + 1));
          }
        }
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }

      return done;
    }

    @Override
    public void close() {
      agent.close();
      probe.close();
    }
  }
}
