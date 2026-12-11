package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks what the agent does to a JVM it is a guest in, with an application that shows no window.
 * It needs no display.
 *
 * <p>None of this shows in a test of the agent's classes: whether the application's own settings
 * survive, whether its JVM can end, whether anything is written where it runs. They are properties
 * of a whole process.
 */
class AttachedJvmIT {

  private static final String TOKEN = "secret";

  // The agent now does nothing until the application's event thread exists, and never starts one.
  @Test
  void theAgentDoesNothingUntilTheApplicationHasAnEventThread(@TempDir Path temporary)
      throws Exception {
    int port = ProbeProcess.freePort();

    Path loggingConfig =
        Files.writeString(temporary.resolve("logging.properties"), ".level=FINEST\nhandlers=\n");
    Path itsTemporary = Files.createDirectory(temporary.resolve("tmp"));

    try (ProbeProcess probe =
        ProbeProcess.named("waits")
            .serving(TOKEN, port)
            .temporaryDirectory(itsTemporary)
            .flag("--awt-when-told")
            .argument("--timezone", "Pacific/Auckland")
            .argument("--logging-config", loggingConfig)
            .start()) {

      // The application is up and touches nothing of AWT until it is told. In half a second the
      // agent has done nothing: it serves nothing, and it has written nothing. The probe used to
      // touch AWT on a timer, and the test's first request, slow in a cold JVM, could reach the
      // agent after it and be answered (CI, 2026-11-29).
      probe.awaitWaiting();
      Thread.sleep(500);

      assertFalse(ProbeProcess.serves(port), "the agent serves");
      assertEquals(List.of(), names(itsTemporary));

      probe.startUi();
      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        // Discovery reports JVM and headless display without probing LAF or display geometry.
        JsonNode jvm = agent.discovered().path("_meta").path("com.digitalpetri.swingagent/jvm");
        assertTrue(jvm.get("java").asText().matches("\\d+(\\.\\d+)*.*"), jvm.toString());
        assertEquals(
            System.getProperty("os.name") + " " + System.getProperty("os.arch"),
            jvm.get("os").asText());
        assertEquals(2, jvm.get("display").size(), jvm.toString());
        assertFalse(jvm.get("display").get("own").asBoolean());
        assertTrue(jvm.get("display").get("headless").asBoolean());
        assertFalse(jvm.has("lookAndFeel"), jvm.toString());

        // Calls of every kind, among them one the schema turns down.
        assertEquals(
            0,
            agent.ok("locate", Map.of("query", Map.of("role", "frame"))).get("matchCount").asInt());
        assertEquals(0, agent.ok("observe").get("windows").size());
        assertTrue(agent.ok("settle", Map.of("quiet_ms", 10)).get("settled").asBoolean());
        assertTrue(agent.call("perform", Map.of("action", "explode")).isError());
        assertTrue(
            agent.call("locate", Map.of("query", Map.of("role", "frame"), "limit", 501)).isError());
      }

      sendWhatNoClientOfTheAgentsWould(port);

      // What the application set in main is what holds. The agent has no logger. The one that is
      // there is the JDK's own, for its HTTP server, which the JDK creates in the logging the
      // application has set up, as it does for every part of itself that logs.
      assertEquals(
          List.of("settings|Pacific/Auckland|FINEST|[com.sun.net.httpserver]"),
          probe.ask("settings"));

      // Its event thread is its own, and no thread at all carries the agent's class loader.
      assertEquals(
          List.of("event-thread|application|finds-application-classes"), probe.ask("event-thread"));

      probe.assertNoThreadCarriesTheAgentsLoader();

      probe.finish();

      // The agent's one line, and nothing else.
      assertEquals(
          List.of("[swing-agent] MCP server listening on http://127.0.0.1:" + port + "/mcp"),
          probe.errors());

      assertEquals(List.of(), names(itsTemporary), "the agent wrote to the temporary directory");
    }
  }

  // A polling client kept a JVM alive after its application had ended.
  @Test
  void theJvmEndsWithTheApplicationsLastThreadEvenWhileAClientKeepsPolling() throws Exception {
    int port = ProbeProcess.freePort();

    try (ProbeProcess probe = ProbeProcess.named("polled").serving(TOKEN, port).start()) {
      probe.awaitReady();
      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      try (PollingClient client = PollingClient.start(port, TOKEN)) {
        probe.await("the client to be polling", () -> client.rounds() >= 2);

        probe.finish();

        // The client asked until there was nothing left to ask, so it was asking while the JVM
        // ended.
        assertTrue(client.wasCutOff(), "the client stopped polling before the JVM ended");
      }
    }
  }

  // A runtime without jdk.httpserver is common in jlinked applications: one line, and the
  // application runs on.
  @Test
  void aRuntimeWithoutTheJdksHttpServerIsOneLineAtOnceAndTheApplicationCarriesOn()
      throws Exception {
    int port = ProbeProcess.freePort();

    // A Java runtime cut down to what this application needs, as one made with jlink for it would
    // be. The agent's server is built on a module that is then not there.
    try (ProbeProcess probe =
        ProbeProcess.named("no-http-server")
            .serving(TOKEN, port)
            .jvmArgument(
                "--limit-modules=java.desktop,java.instrument,java.logging,java.management")
            .flag("--awt-when-told")
            .start()) {

      // Said before the application has any UI: one without a UI would otherwise never be told.
      probe.await("the agent to report", () -> !probe.errors().isEmpty());

      probe.startUi();
      probe.awaitReady();

      assertFalse(ProbeProcess.serves(port), "the agent serves");

      probe.finish();

      assertEquals(List.of("waiting", "ready", "finished"), probe.output());
      assertEquals(1, probe.errors().size(), probe.errors().toString());

      String line = probe.errors().get(0);

      assertTrue(line.startsWith("[swing-agent] not started: "), line);
      assertTrue(line.contains("jdk.httpserver"), line);
    }
  }

  // A failed bind left a thread of the agent's behind in the application's JVM.
  @Test
  void aPortAlreadyTakenIsOneLineLeavesNoThreadBehindAndTheApplicationCarriesOn() throws Exception {
    // The agent binds the loopback address, so that is the address to take. A socket on the
    // wildcard address would not do: an operating system may let the two share a port, and the
    // agent would rightly start.
    InetAddress loopback = InetAddress.getByName("127.0.0.1");

    try (ServerSocket taken = new ServerSocket(0, 50, loopback)) {
      int port = taken.getLocalPort();

      assertThrows(
          BindException.class,
          () -> new ServerSocket(port, 50, loopback).close(),
          "this test did not manage to take the port, so it would say nothing about the agent");

      try (ProbeProcess probe = ProbeProcess.named("port-taken").serving(TOKEN, port).start()) {
        probe.awaitReady();
        probe.await("the agent to report", () -> !probe.errors().isEmpty());

        // A start that failed leaves nothing running: no thread with one of the agent's names, and
        // none that carries its class loader.
        Thread.sleep(100);

        List<String> left =
            probe.ask("threads").stream()
                .filter(thread ->
                    thread.endsWith("|agent")
                        || thread.split("\\|")[1].matches(ProbeProcess.AGENT_THREAD))
                .toList();

        assertEquals(List.of(), left);

        probe.finish();

        assertEquals(1, probe.errors().size(), probe.errors().toString());
        assertTrue(
            probe.errors().get(0).startsWith("[swing-agent] not started: "), probe.errors().get(0));
      }
    }
  }

  // An agent that unpacked its libraries left them behind whenever its JVM was killed.
  @Test
  void theAgentWritesNoFileAnywhereSoAKilledJvmLeavesNothingBehind(@TempDir Path sandbox)
      throws Exception {
    // Every place a process writes to without being told where: its temporary directory, the
    // directory it runs in, and its user's home. Each is empty and the test's own.
    Path temporary = Files.createDirectory(sandbox.resolve("tmp"));
    Path working = Files.createDirectory(sandbox.resolve("cwd"));
    Path home = Files.createDirectory(sandbox.resolve("home"));

    int port = ProbeProcess.freePort();

    try (ProbeProcess probe =
        ProbeProcess.named("writes-nothing")
            .serving(TOKEN, port)
            .temporaryDirectory(temporary)
            .workingDirectory(working)
            .jvmArgument("-Duser.home=" + home)
            .start()) {

      probe.await("the agent to serve", () -> ProbeProcess.serves(port));

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        assertEquals(7, agent.tools().size());

        // Every tool once, whatever it answers where there is no window. The picture is asked of a
        // component: one of no component is of the whole display, which is the developer's.
        for (String tool : agent.toolNames()) {
          Map<String, Object> arguments =
              switch (tool) {
                case "observe" -> Map.of();
                case "settle" -> Map.of("quiet_ms", 10);
                case "perform" -> Map.of("action", "click", "query", Map.of("role", "button"));
                default -> Map.of("query", Map.of("role", "button"));
              };

          assertTrue(agent.call(tool, arguments).body() != null, tool);
        }
      }

      assertEquals(List.of(), names(temporary));
      assertEquals(List.of(), names(working));
      assertEquals(List.of(), names(home));

      // Killed, a JVM cleans up nothing. The agent used to leave 9 MB of libraries on every such
      // exit, and now has nothing to leave.
      probe.kill();
    }

    assertEquals(List.of(), names(temporary));
    assertEquals(List.of(), names(working));
    assertEquals(List.of(), names(home));
  }

  // A missing token was reported only once an event thread came, so an application with no UI was
  // never told.
  @Test
  void settingsTheAgentCannotWorkWithAreReportedAtOnceBeforeTheApplicationHasAnyUi()
      throws Exception {
    // No token, and an application that touches nothing of AWT for a good while. One with no UI at
    // all never would, and would never be told if the agent waited for its event thread first.
    int port = ProbeProcess.freePort();

    try (ProbeProcess probe =
        ProbeProcess.named("no-token-no-ui")
            .environment("SWING_AGENT_PORT", port)
            .flag("--awt-when-told")
            .start()) {

      probe.await("the agent to report", () -> !probe.errors().isEmpty());

      assertEquals(1, probe.errors().size(), probe.errors().toString());
      assertTrue(
          probe.errors().get(0).startsWith("[swing-agent] not started: "),
          probe.errors().toString());
      assertTrue(probe.errors().get(0).contains("SWING_AGENT_TOKEN"), probe.errors().toString());

      probe.startUi();
      probe.awaitReady();
      assertFalse(ProbeProcess.serves(port), "the agent serves");
      probe.finish();

      // Said once, and not again when the event thread appeared.
      assertEquals(1, probe.errors().size(), probe.errors().toString());
    }
  }

  // A container gives every JVM the agent, and a launcher may name it too: one agent, one server,
  // nothing said — even when a stranger sends malformed or HEAD requests with default JUL logging.
  @Test
  void givenTwiceTheAgentRunsOnce(@TempDir Path temporary) throws Exception {
    int port = ProbeProcess.freePort();

    try (ProbeProcess twice =
        ProbeProcess.named("twice")
            .serving(TOKEN, port)
            .temporaryDirectory(temporary)
            .agentTwice()
            .start()) {

      twice.await("the agent to serve", () -> ProbeProcess.serves(port));

      // Verify default JUL logging stays silent on malformed / HEAD / DELETE requests.
      sendWhatNoClientOfTheAgentsWould(port);

      // With the token, and naming the server as a client of it does, so that each is refused for
      // what is wrong with it.
      String authorized =
          "Host: 127.0.0.1:"
              + port
              + "\r\nConnection: close\r\nAuthorization: Bearer "
              + TOKEN
              + "\r\n";

      for (String request :
          List.of(
              "HEAD /mcp HTTP/1.1\r\n" + authorized + "\r\n",
              "HEAD /elsewhere HTTP/1.1\r\n" + authorized + "\r\n",
              "DELETE /mcp HTTP/1.1\r\n" + authorized + "\r\n",
              "POST /mcp HTTP/1.1\r\n" + authorized + "Content-Length: 8\r\n\r\nnot json")) {

        assertTrue(ProbeProcess.raw(port, request).startsWith("HTTP/1.1 4"), request);
      }

      try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
        assertEquals(7, agent.tools().size(), "the one agent serves");
      }

      // One server, and so one set of its threads.
      long dispatchers =
          twice.ask("threads").stream()
              .filter(thread -> thread.split("\\|")[1].equals("swing-agent-http-dispatcher"))
              .count();

      assertEquals(1, dispatchers);

      twice.finish();

      // The second agent says nothing, and the JDK server writes nothing to stderr either.
      assertEquals(
          List.of("[swing-agent] MCP server listening on http://127.0.0.1:" + port + "/mcp"),
          twice.errors());
    }

    assertEquals(List.of(), names(temporary));
  }

  /**
   * Sends requests no client of the agent's would send, from someone with no token. The JDK's
   * server answers some of them by itself, before the agent is asked.
   */
  private static void sendWhatNoClientOfTheAgentsWould(int port) throws IOException {
    for (String request :
        List.of(
            "HEAD /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
            "GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
            "this is not a request\r\n\r\n",
            "POST /mcp\r\n\r\n",
            "POST /mcp HTTP/1.1\r\n"
                + "Host: x\r\n"
                + "Connection: close\r\n"
                + "Content-Length: nonsense\r\n\r\n",
            "POST /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\nExpect: 100-continue\r\n"
                + "Content-Length: 5\r\n\r\nhello")) {

      String answer = ProbeProcess.raw(port, request);

      // Refused, after the word to go on that a client may ask for before it sends a body.
      assertTrue(
          answer.matches("(?s)(HTTP/1\\.1 100 .*?\r\n\r\n)?HTTP/1\\.1 4\\d\\d .*"),
          request + answer);
    }
  }

  private static List<String> names(Path directory) throws IOException {
    try (Stream<Path> files = Files.list(directory)) {
      return files.map(file -> file.getFileName().toString()).sorted().toList();
    }
  }
}
