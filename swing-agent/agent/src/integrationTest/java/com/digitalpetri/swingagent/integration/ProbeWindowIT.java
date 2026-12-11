package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks what the agent does to a JVM whose application shows a window that the agent then works
 * in. It needs a display.
 *
 * <p>{@link AttachedJvmIT} asks the same of an application with no window, where the agent has
 * nothing to do on the event thread. Here it reads, clicks and paints there first.
 */
@NeedsDisplay
@Tag("display")
class ProbeWindowIT {

  private static final String TOKEN = "secret";

  private static final Map<String, Object> FRAME = Map.of("role", "frame");
  private static final Map<String, Object> COUNTED = Map.of("name", "counted");

  // The agent worked on the event thread under its own class loader, which the application then
  // found there.
  @Test
  void theEventThreadStaysTheApplicationsAfterTheAgentHasWorkedOnIt() throws Exception {
    int port = ProbeProcess.freePort();

    try (ProbeProcess probe =
        ProbeProcess.named("window").serving(TOKEN, port).withWindow().start()) {

      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        // Every tool that goes to the event thread: reading, acting, waiting and painting.
        JsonNode observed = agent.ok("observe");

        assertEquals(List.of("Probe"), texts(observed.get("windows")));
        assertEquals(1, agent.ok("locate", Map.of("query", FRAME)).get("matchCount").asInt());
        assertEquals("0", agent.read(COUNTED).get("value").asText());

        Map<String, Object> count = Map.of("role", "button", "text", "Count");

        assertEquals(
            "button",
            agent.ok("describe", Map.of("query", count)).get("node").get("role").asText());

        agent.ok("perform", Map.of("action", "click", "query", count));
        agent.ok("perform", Map.of("action", "click", "query", count, "method", "events"));
        agent.ok("settle", Map.of("quiet_ms", 20));

        assertEquals("2", agent.read(COUNTED).get("value").asText());

        AgentClient.Result painted = agent.call("screenshot", Map.of("query", FRAME));

        assertFalse(painted.isError(), painted.text());
      }

      // After all that, the event thread is the application's own, and no thread at all carries the
      // agent's
      // class loader.
      assertEquals(
          List.of("event-thread|application|finds-application-classes"), probe.ask("event-thread"));

      probe.assertNoThreadCarriesTheAgentsLoader();

      probe.ask("dispose");
      probe.finish();
    }
  }

  // A polling client kept a JVM alive after its last window was disposed.
  @Test
  void theJvmEndsOnceItsLastWindowIsDisposedEvenWhileAClientKeepsPolling() throws Exception {
    int port = ProbeProcess.freePort();

    try (ProbeProcess probe =
        ProbeProcess.named("window-polled").serving(TOKEN, port).withWindow().start()) {

      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      try (PollingClient client = PollingClient.start(port, TOKEN)) {
        probe.await("the client to be polling", () -> client.rounds() >= 2);

        // The application closes its window and its main thread ends. Only the event thread is
        // left, and
        // it ends by itself a moment after its last work, unless something keeps giving it work.
        probe.ask("dispose");

        probe.finish();

        // The client asked until there was nothing left to ask, so it was asking while the JVM
        // ended.
        assertTrue(client.wasCutOff(), "the client stopped polling before the JVM ended");
      }
    }
  }

  // An application may make its settings after its first window: three seconds after one, logging
  // and the time zone had been settled.
  @Test
  void anApplicationThatMakesItsSettingsThreeSecondsAfterItsFirstWindowStillMakesThem(
      @TempDir Path temporary) throws Exception {

    // An application that shows a window, waits, then makes the time zone and the logging
    // configuration. Here with every tool called in between, each doing its work in the window.
    CompletableFuture<LateSettings.Found> aloneFuture =
        CompletableFuture.supplyAsync(() -> {
          try {
            return LateSettings.of("late-window-alone", true, false, temporary);
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        });
    LateSettings.Found guest = LateSettings.of("late-window-guest", true, true, temporary);
    LateSettings.Found alone = aloneFuture.get();

    // By itself the application finds nothing settled. Without this, the rest would say nothing of
    // the agent.
    assertEquals("untouched", alone.logging());
    assertEquals("unset", alone.timeZone());
    assertEquals(0, alone.mbeanServers());
    assertEquals(LateSettings.TIME_ZONE, alone.zoneAfter());
    assertEquals(LateSettings.LOG_LEVEL, alone.levelAfter());

    // With the agent serving, logging is still the application's to set up, and no MBean server
    // exists.
    assertEquals(
        "untouched",
        guest.logging(),
        "java.util.logging was initialized before the application did");
    assertEquals(LateSettings.LOG_LEVEL, guest.levelAfter());
    assertEquals(0, guest.mbeanServers());

    // The agent set no system property, and the time zone is still the application's to set.
    assertEquals(LateSettingsIT.STILL_SETTLED, LateSettingsIT.setByTheAgent(alone, guest));
    assertEquals("unset", guest.timeZone());
    assertEquals(LateSettings.TIME_ZONE, guest.zoneAfter());
  }

  // Eight callers that never took their pictures held 32 MB, and an application in a heap of 28 MB
  // exited.
  @Test
  void
      eightCallersThatNeverTakeTheirPicturesLeaveAnApplicationAliveInTheSmallestHeapTheContractStates()
          throws Exception {
    int port = ProbeProcess.freePort();

    // Each picture is 4 MiB, and one that is not taken is held for a minute. Eight held together
    // were 32 MB,
    // and in a heap of 28 MB an application told to exit when out of memory did. One picture is in
    // hand at
    // a time now: the other seven wait their own time out and are told so.
    try (ProbeProcess probe =
        ProbeProcess.named("pictures-not-taken")
            .serving(TOKEN, port)
            .withWindow()
            .jvmArgument("-Xmx28m")
            .jvmArgument("-XX:+ExitOnOutOfMemoryError")
            .argument("--noise", 5000)
            .start()) {

      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      String call =
          "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"screenshot\","
              + "\"arguments\":{\"query\":{\"name\":\"noise\"},\"scale\":0.23,\"timeout_ms\":800},\"_meta\":{"
              + "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
              + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}";

      String request =
          "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:"
              + port
              + "\r\nAuthorization: Bearer "
              + TOKEN
              + "\r\n"
              + "MCP-Protocol-Version: 2026-07-28\r\n"
              + "Mcp-Method: tools/call\r\n"
              + "Mcp-Name: screenshot\r\n"
              + "Content-Type: application/json\r\n"
              + "Content-Length: "
              + call.length()
              + "\r\n\r\n"
              + call;

      List<Socket> callers = new ArrayList<>();

      try {
        for (int i = 0; i < 8; i++) {
          Socket caller = new Socket();

          // As little room as there is, so that a picture can't be parked in the socket's buffers.
          caller.setReceiveBufferSize(4096);
          caller.connect(new InetSocketAddress("127.0.0.1", port));
          caller.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
          caller.getOutputStream().flush();

          callers.add(caller);
        }

        // Long enough for the first picture to be made and for the other seven to give up waiting.
        Thread.sleep(1800);

        assertTrue(probe.isAlive(), "the application ended: " + probe.errors());

        try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
          // A caller beside them is answered, and one more picture is still not made: the first is
          // in hand until its caller is let go of.
          assertEquals(
              1,
              agent
                  .ok("locate", Map.of("query", Map.of("name", "noise")))
                  .get("matchCount")
                  .asInt());

          JsonNode waited =
              agent.error(
                  "screenshot", Map.of("query", Map.of("name", "noise"), "timeout_ms", 150));

          assertEquals("edt_timeout", waited.get("code").asText(), waited.toString());
          assertTrue(waited.get("message").asText().contains("one picture is in hand at a time"));
        }

        assertTrue(probe.isAlive(), "the application ended: " + probe.errors());
      } finally {
        for (Socket caller : callers) {
          caller.close();
        }
      }
    }
  }

  // A picture of several bands is painted in one turn and bounded in memory: in 32 MB it is
  // answered, or refused.
  @Test
  void inAHeapOf32MbAPictureIsAnsweredAndItsRefusalIsARefusalAndTheApplicationLives()
      throws Exception {
    int port = ProbeProcess.freePort();

    // A small heap. With 48 MB everything worked. With 32, the canvas of noise at scale 0.23 got no
    // answer at all, twice, and left two of the server's threads waiting; at full size it was
    // answered with an OutOfMemoryError and not with the refusal; and told to exit when out of
    // memory, the JVM did. The picture's text was being built whole, and then copied, on its way
    // out.
    try (ProbeProcess probe =
        ProbeProcess.named("small-heap")
            .serving(TOKEN, port)
            .withWindow()
            .jvmArgument("-Xmx32m")
            .jvmArgument("-XX:+ExitOnOutOfMemoryError")
            .argument("--noise", 5000)
            .start()) {

      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      Map<String, Object> noise = Map.of("name", "noise");

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        // 1150 by 1150 pixels, none of which compress: as large as a picture gets. Answered, each
        // time.
        for (int call = 0; call < 2; call++) {
          AgentClient.Result picture =
              agent.call("screenshot", Map.of("query", noise, "scale", 0.23));

          assertFalse(picture.isError(), picture.text());
          assertTrue(
              picture.image().length > 3_900_000 && picture.image().length <= 4 << 20,
              "the PNG is " + picture.image().length + " bytes");

          BufferedImage image = ImageIO.read(new ByteArrayInputStream(picture.image()));

          assertEquals(List.of(1150, 1150), List.of(image.getWidth(), image.getHeight()));

          // One band, so the event thread was held to paint it and no longer.
          assertTrue(picture.body().get("eventThreadMs").asLong() < 2000, picture.text());
        }

        // At full size it is refused, as a picture too large is, with a scale that fits.
        JsonNode refused = agent.error("screenshot", Map.of("query", noise));

        assertEquals("invalid_argument", refused.get("code").asText(), refused.toString());
        assertEquals(4 << 20, refused.get("maxBytes").asInt());
        assertTrue(refused.has("scaleThatFits"), refused.toString());

        assertEquals(List.of("Probe"), texts(agent.ok("observe").get("windows")));
      }

      assertTrue(probe.isAlive(), "the application ended: " + probe.errors());

      probe.ask("dispose");
      probe.finish();

      assertEquals(
          List.of("[swing-agent] MCP server listening on http://127.0.0.1:" + port + "/mcp"),
          probe.errors());
    }
  }

  private static List<String> texts(JsonNode nodes) {
    return com.digitalpetri.swingagent.testing.Nodes.texts(nodes, "text");
  }
}
