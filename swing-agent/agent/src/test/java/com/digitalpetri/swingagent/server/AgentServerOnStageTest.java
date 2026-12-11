package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.digitalpetri.swingagent.ui.Stage;
import com.fasterxml.jackson.databind.JsonNode;
import java.awt.FlowLayout;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Speaks MCP to a server whose tools drive a UI on a {@link Stage}: the whole way from a client's
 * call to a Swing component and back, in a JVM without a display.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgentServerOnStageTest {

  private static final String TOKEN = "stage-test-token";

  private final List<String> events = new CopyOnWriteArrayList<>();

  private Stage stage;
  private AgentServer server;
  private AgentClient agent;

  @BeforeAll
  void startServer() throws Exception {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          JButton slow = new JButton("Slow");
          slow.addActionListener(event -> {
            events.add("slow started");
            pause(200);
            events.add("slow finished");
          });

          JButton quick = new JButton("Quick");
          quick.addActionListener(event -> events.add("quick"));

          JPasswordField password = new JPasswordField("hunter2", 10);
          password.setName("password");

          JTable items =
              new JTable(
                  new DefaultTableModel(
                      new Object[][] {{"Temperature", "21.5"}, {"Speed", "42"}},
                      new Object[] {"Name", "Value"}));
          items.setName("items");

          content.setLayout(new FlowLayout());
          content.add(slow);
          content.add(quick);
          content.add(password);
          content.add(new JScrollPane(items));
        });

    server = AgentServer.open(new AgentConfig("127.0.0.1", 0, TOKEN), stage.driver());
    agent = AgentClient.connect(server.port(), TOKEN);
  }

  @AfterAll
  void stopServer() {
    agent.close();
    server.close();
    stage.close();
  }

  // What the screen masks must not reach the client by any path, the JSON written to the wire
  // included.
  @Test
  void whatTheScreenMasksNeverCrossesTheWire() {
    String everything =
        agent.ok("observe").toString()
            + agent.ok("locate", Map.of("query", Map.of("role", "passwordfield")))
            + agent.ok("describe", Map.of("query", Map.of("name", "password")))
            + agent.read(Map.of("name", "password"));

    assertFalse(everything.contains("hunter2"), everything);
    assertTrue(everything.contains("\"masked\":true"), everything);

    assertEquals(
        0,
        agent.ok("locate", Map.of("query", Map.of("text", "hunter2"))).get("matchCount").asInt());
  }

  // Tool calls are taken one at a time: a second client's call must wait for the first client's
  // call to finish rather than interleave on the EDT while the first works off the EDT.
  @Test
  void twoClientsCannotInterleaveTheirCalls() throws Exception {
    events.clear();

    var firstInProgress = new CountDownLatch(1);
    var releaseFirst = new CountDownLatch(1);

    stage.input().beforeSending =
        () -> {
          events.add("first started");
          firstInProgress.countDown();
          try {
            assertTrue(
                releaseFirst.await(10, TimeUnit.SECONDS),
                "timed out waiting for the test to release the first call");
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while holding the first call", e);
          }
          events.add("first finished");
        };

    try (AgentClient other = AgentClient.connect(server.port(), TOKEN)) {
      // No component call clicks a table cell, so this call holds the driver lock off the EDT in
      // beforeSending while leaving the EDT free for any call that bypassed serialization.
      CompletableFuture<JsonNode> first =
          CompletableFuture.supplyAsync(() ->
              agent.ok(
                  "perform",
                  Map.of(
                      "action",
                      "click",
                      "query",
                      Map.of("name", "items"),
                      "item",
                      "Speed",
                      "timeout_ms",
                      10_000)));

      assertTrue(
          firstInProgress.await(10, TimeUnit.SECONDS),
          "the first client's call did not reach beforeSending");

      CompletableFuture<JsonNode> second =
          CompletableFuture.supplyAsync(() ->
              other.ok(
                  "perform",
                  Map.of(
                      "action",
                      "click",
                      "query",
                      Map.of("role", "button", "text", "Quick"),
                      "timeout_ms",
                      10_000)));

      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (server.busy() < 2 && !second.isDone() && System.nanoTime() < deadline) {
        pause(5);
      }

      // Give a buggy unserialized server room to run the second call on the free EDT before we
      // release the first call; a serialized server holds the second call until releaseFirst opens.
      pause(20);

      assertFalse(
          second.isDone(), "the second client's call completed while the first was still running");
      assertEquals(List.of("first started"), events);

      releaseFirst.countDown();

      first.get(10, TimeUnit.SECONDS);
      second.get(10, TimeUnit.SECONDS);

      assertEquals(List.of("first started", "first finished", "quick"), events);
    } finally {
      releaseFirst.countDown();
      stage.input().beforeSending = () -> {};
    }
  }

  // An Error on the server's thread ended it, and the caller waited for an answer that never came.
  @Test
  void whateverIsThrownInsideAToolTheCallIsAnsweredAndTheServerGoesOnServing() {
    // An Error on the server's own thread, as when the JVM has no memory left for what a tool is
    // doing. Thrown
    // on, it ended the thread, and the caller waited for an answer that never came.
    stage.input().beforeSending =
        () -> {
          throw new OutOfMemoryError("Java heap space, as far as this test goes");
        };

    try {
      long start = System.nanoTime();

      // No component call clicks a table cell, so this goes to the real input above.
      JsonNode error =
          agent.error(
              "perform",
              Map.of("action", "click", "query", Map.of("name", "items"), "item", "Speed"));

      long elapsedMs = (System.nanoTime() - start) / 1_000_000;

      assertEquals("internal", error.get("code").asText());
      assertTrue(error.get("message").asText().contains("OutOfMemoryError"), error.toString());
      assertTrue(elapsedMs < 5000, "the answer took " + elapsedMs + " ms");
    } finally {
      stage.input().beforeSending = () -> {};
    }

    // The same client, the same session, the next call.
    assertEquals("Sample", agent.ok("observe").get("windows").get(0).get("text").asText());
  }

  // started must reach the client: a caller told nothing happened would not look before trying
  // again.
  @Test
  void anActionThatOutlastsItsTimeoutSaysItHadStartedOverTheWire() {
    events.clear();

    JsonNode error =
        agent.error(
            "perform",
            Map.of(
                "action",
                "click",
                "query",
                Map.of("role", "button", "text", "Slow"),
                "timeout_ms",
                100));

    assertEquals("edt_timeout", error.get("code").asText());
    assertTrue(error.get("started").asBoolean());

    stage.drain();

    assertEquals(List.of("slow started", "slow finished"), events);
  }

  private static void pause(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
