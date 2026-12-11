package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.digitalpetri.swingagent.testing.McpClient;
import com.digitalpetri.swingagent.testing.McpException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * What the packaged agent serves, as any client sees it. The application behind it shows no window,
 * so this needs no display.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EndpointIT {

  private static final String TOKEN = "endpoint-token";

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final JsonNode NO_PARAMS = JSON.createObjectNode();

  private int port;
  private ProbeProcess probe;
  private AgentClient agent;

  @BeforeAll
  void startApplication() throws Exception {
    port = ProbeProcess.freePort();
    probe = ProbeProcess.named("endpoint").serving(TOKEN, port).start();

    probe.awaitReady();
    probe.await("the agent to serve", () -> ProbeProcess.serves(port));

    agent = AgentClient.connect(port, TOKEN);
  }

  @AfterAll
  void endApplication() throws Exception {
    agent.close();
    probe.finish();
    probe.close();
  }

  // A malformed chunked body was answered 500 on Java 25 and on Java 17, each in the JDK's own way.
  @Test
  void aBodyInChunksThatAreNoChunksIsTheRequestsFaultOnEveryJava() throws Exception {
    String head =
        "POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer "
            + TOKEN
            + "\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n";

    // The first three say they are longer than a chunk can be, which the JDK's server does not
    // expect: one was seen answered 500. The rest are wrong in ways it knows of.
    for (String body :
        List.of(
            "ffffffff\r\nabc\r\n0\r\n\r\n",
            "80000000\r\nabc\r\n0\r\n\r\n",
            "fffffffe\r\nabc\r\n0\r\n\r\n",
            "zz\r\nabc\r\n0\r\n\r\n",
            "-5\r\nhello\r\n0\r\n\r\n",
            "5\r\nhelloXX0\r\n\r\n")) {

      long sent = System.nanoTime();

      String answer = ProbeProcess.raw(port, head + body);

      long heldMs = (System.nanoTime() - sent) / 1_000_000;

      // Refused as the request's fault, or not answered at all. Never a fault of the server's.
      assertTrue(
          answer.isEmpty() || answer.startsWith("HTTP/1.1 400"), body + " was answered: " + answer);

      // Either way the connection is closed. A reader that gives up after one second was not kept
      // waiting.
      assertTrue(heldMs < 800, body + ": the connection was still open after " + heldMs + " ms");
    }

    assertTrue(ProbeProcess.serves(port));
  }

  // Eight such requests at once ended an application told to exit when out of memory, in heaps up
  // to 96 MB.
  @Test
  void eightOfTheLargestRequestsAtOnceLeaveAnApplicationAliveInTheSmallestHeapTheContractStates()
      throws Exception {
    int floorPort = ProbeProcess.freePort();

    // Eight requests of a megabyte of empty objects each, at once, ended an application that was
    // told to exit when out of memory in a heap of 96 MB. A request is bounded in its bytes and in
    // the values it holds, and one large request is read at a time.
    try (ProbeProcess floor =
        ProbeProcess.named("largest-requests")
            .serving(TOKEN, floorPort)
            .jvmArgument("-Xmx28m")
            .jvmArgument("-XX:+ExitOnOutOfMemoryError")
            .start()) {

      floor.awaitReady();
      floor.await("the agent to serve", () -> ProbeProcess.serves(floorPort));

      McpClient client =
          new McpClient(
              URI.create("http://127.0.0.1:" + floorPort + "/mcp"),
              TOKEN,
              Duration.ofSeconds(60),
              "test",
              "0");

      Map<String, Object> nowhere = Map.of("name", "no-such-field");
      List<String> listing = client.headers("tools/list", NO_PARAMS);

      // As long as a request may be, all of it one text.
      Callable<String> oneText =
          () ->
              client
                  .callTool(
                      "perform",
                      Map.of("action", "type", "query", nowhere, "text", "x".repeat(650_000)))
                  .text();

      // A request that is short, and holds five thousand values.
      Callable<String> manyValues = () -> status(client.send(padded(client, "[]", 5000), listing));

      // As long as a request may be, and nothing but empty objects.
      Callable<String> emptyObjects =
          () -> status(client.send(padded(client, "{}", 200_000), listing));

      // The megabyte itself, which is longer than a request may be.
      Callable<String> megabyte = () -> status(client.send(padded(client, "{}", 349_001), listing));

      ExecutorService callers = Executors.newFixedThreadPool(8);

      try {
        Map<String, Callable<String>> worst = new LinkedHashMap<>();

        worst.put("one text as long as a request may be", oneText);
        worst.put("a short request that holds 5000 values", manyValues);
        worst.put("nothing but empty objects", emptyObjects);
        worst.put("a megabyte of empty objects", megabyte);

        for (Map.Entry<String, Callable<String>> request : worst.entrySet()) {
          for (int round = 0; round < 2; round++) {
            List<Future<String>> atOnce = new ArrayList<>();

            for (int i = 0; i < 8; i++) {
              atOnce.add(callers.submit(request.getValue()));
            }

            for (Future<String> answer : atOnce) {
              try {
                String said = answer.get(45, TimeUnit.SECONDS);

                // Refused for what it is, each time: too long a text, or too much held.
                assertTrue(said.contains("invalid_argument") || said.equals("413"), said);
              } catch (ExecutionException e) {
                // Refused while it was still being sent, which a client may see as its
                // connection closed. That is no answer, and no harm to the application.
                assertTrue(e.getCause() instanceof McpException, String.valueOf(e.getCause()));
              } catch (TimeoutException e) {
                // Seen once, on a machine with much else to do, and not understood. If it
                // comes again, this says which request it was and where the agent's threads
                // were while it waited.
                throw new AssertionError(
                    request.getKey()
                        + ", round "
                        + round
                        + ": no answer and no closed"
                        + " connection within 45 seconds. The application's threads:\n"
                        + threadsOf(floor.pid()),
                    e);
              }
            }

            assertTrue(floor.isAlive(), "the application ended: " + floor.errors());
          }
        }
      } finally {
        callers.shutdownNow();
      }

      assertEquals(7, client.listTools().size());
    }
  }

  /**
   * Where the threads of another JVM are, as the JDK's own tool says, for a failure that needs
   * explaining.
   */
  private static String threadsOf(long pid) {
    try {
      Process dump =
          new ProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin", "jcmd").toString(),
                  String.valueOf(pid),
                  "Thread.print")
              .redirectErrorStream(true)
              .start();

      String threads = new String(dump.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

      dump.waitFor(20, TimeUnit.SECONDS);

      return threads;
    } catch (IOException | InterruptedException e) {
      return "could not be asked: " + e;
    }
  }

  private static String status(HttpResponse<String> response) {
    return String.valueOf(response.statusCode());
  }

  /** A request to list the tools whose params hold an array of so many of one value besides. */
  private static String padded(McpClient client, String value, int count) {
    String padding = "\"pad\":[" + (value + ",").repeat(count - 1) + value + "],";

    return client
        .body(1, "tools/list", JSON.createObjectNode())
        .replaceFirst("\"params\":\\{", "\"params\":{" + Matcher.quoteReplacement(padding));
  }

  // The version comes from the jar's manifest, which only the agent as it ships has.
  @Test
  void namesItselfWithTheVersionOfItsJar() {
    assertEquals("swing-agent", agent.serverInfo().name());
    assertEquals(System.getProperty("swingagent.agentVersion"), agent.serverInfo().version());
  }

  // The agent as it ships serves docs/tool-schemas.json and docs/tool-descriptions.json, the wire
  // format clients are built against.
  @Test
  void servesTheSchemasThatAreWrittenDown() throws IOException {
    ObjectMapper mapper = new ObjectMapper();
    Path schemas = Path.of(System.getProperty("swingagent.toolSchemas"));
    Path descriptions = Path.of(System.getProperty("swingagent.toolDescriptions"));

    assertEquals(
        mapper.readTree(schemas.toFile()),
        agent.toolSchemas(),
        schemas + " is not what the packaged agent serves");
    assertEquals(
        mapper.readTree(descriptions.toFile()),
        agent.toolDescriptions(),
        descriptions + " is not what the packaged agent serves");
  }
}
