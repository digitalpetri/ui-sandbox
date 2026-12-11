package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.McpClient;
import com.digitalpetri.swingagent.ui.Stage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.EventQueue;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What becomes of an action that waits its turn behind another caller's call, when the one who
 * asked for it is no longer waiting for it.
 *
 * <p>Tool calls are taken one at a time. A caller whose own time ran out while it waited was told
 * that nothing had happened, and nothing may. A caller that went away without saying so is another
 * matter: the server learns that a client has gone only when it writes to it, which is after the
 * action.
 */
class WaitingCallsTest {

  private static final String TOKEN = "waiting-calls-token";

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final Map<String, Object> BUTTON = Map.of("role", "button", "text", "Press");

  private final AtomicInteger presses = new AtomicInteger();

  private Stage stage;
  private AgentServer server;
  private McpClient client;

  @BeforeEach
  void startServer() throws Exception {
    stage = Stage.open();

    stage.window(
        "Sample",
        content -> {
          JButton press = new JButton("Press");
          press.addActionListener(event -> presses.incrementAndGet());

          content.add(press);
        });

    server = AgentServer.open(new AgentConfig("127.0.0.1", 0, TOKEN), stage.driver(), "dev");

    client =
        new McpClient(
            URI.create("http://127.0.0.1:" + server.port() + "/mcp"),
            TOKEN,
            Duration.ofSeconds(30),
            "test",
            "0");
  }

  @AfterEach
  void stopServer() {
    server.close();
    stage.close();
  }

  // An action whose caller was told it timed out while it waited must never happen when its turn
  // comes.
  @Test
  void anActionWhoseTimeRanOutWhileItWaitedItsTurnDoesNotHappenWhenTheTurnComes() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    try {
      CompletableFuture<McpClient.ToolResult> inTheWay = callBehindABusyEventThread(release);

      // It waits its turn for as long as it said it would, and is told that nothing has happened.
      McpClient.ToolResult waited =
          client.callTool("perform", Map.of("action", "click", "query", BUTTON, "timeout_ms", 100));

      JsonNode error = JSON.readTree(waited.text()).get("error");

      assertTrue(waited.isError(), waited.text());
      assertEquals("edt_timeout", error.get("code").asText());
      assertFalse(error.get("started").asBoolean(), waited.text());

      release.countDown();

      assertFalse(inTheWay.get(10, TimeUnit.SECONDS).isError());
    } finally {
      release.countDown();
    }

    // The turn has come and gone, the event thread has done all it was asked, and the button was
    // not pressed.
    client.callTool("settle", Map.of("quiet_ms", 20));
    stage.drain();

    assertEquals(0, presses.get());
  }

  /**
   * A stated limit, held here so that it is known and does not change unnoticed: an action whose
   * time has not run out happens when its turn comes, whether or not anyone is still there to hear
   * of it.
   */
  @Test
  void anActionWhoseCallerWentAwayWhileItWaitedStillHappensWhenItsTurnComes() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    try {
      CompletableFuture<McpClient.ToolResult> inTheWay = callBehindABusyEventThread(release);

      // A caller asks for the button to be pressed, with time enough, and closes its connection at
      // once.
      try (Socket socket = new Socket("127.0.0.1", server.port())) {
        socket.getOutputStream().write(pressOverTheWire(20_000).getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();

        awaitBusy(2);
      }

      assertEquals(0, presses.get());

      release.countDown();

      assertFalse(inTheWay.get(10, TimeUnit.SECONDS).isError());
    } finally {
      release.countDown();
    }

    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();

    while (presses.get() == 0 && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }

    assertEquals(1, presses.get(), "the action of a caller that had gone was not carried out");
  }

  /**
   * Keeps the event thread busy until it is released, and has one caller's call wait for it. That
   * call holds its turn for as long as it waits, so every other call waits behind it.
   */
  private CompletableFuture<McpClient.ToolResult> callBehindABusyEventThread(CountDownLatch release)
      throws InterruptedException {
    CountDownLatch held = new CountDownLatch(1);

    EventQueue.invokeLater(() -> {
      held.countDown();
      try {
        release.await(30, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });

    assertTrue(held.await(5, TimeUnit.SECONDS), "event thread did not enter hold");

    CompletableFuture<McpClient.ToolResult> inTheWay =
        CompletableFuture.supplyAsync(
            () -> client.callTool("observe", Map.of("timeout_ms", 20_000)));

    awaitBusy(1);

    return inTheWay;
  }

  private void awaitBusy(int atLeast) throws InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

    while (server.busy() < atLeast && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }

    assertTrue(server.busy() >= atLeast, "expected at least " + atLeast + " busy worker(s)");
  }

  /** A call that presses the button, as the text a client sends. */
  private String pressOverTheWire(int timeoutMs) {
    ObjectNode params = JSON.createObjectNode();
    params.put("name", "perform");
    params.set(
        "arguments",
        JSON.valueToTree(Map.of("action", "click", "query", BUTTON, "timeout_ms", timeoutMs)));

    StringBuilder headers = new StringBuilder();
    List<String> required = client.headers("tools/call", params);

    for (int i = 0; i + 1 < required.size(); i += 2) {
      headers.append(required.get(i)).append(": ").append(required.get(i + 1)).append("\r\n");
    }

    return Wire.post(
        server.port(), TOKEN, headers.toString(), client.body(1, "tools/call", params));
  }
}
