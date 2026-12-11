package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.digitalpetri.swingagent.testing.JdksOwnAnswers;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.fasterxml.jackson.databind.JsonNode;
import java.awt.EventQueue;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Speaks MCP and plain HTTP to a server started in this JVM, which has no display and so shows no
 * window. What the endpoint itself promises needs no UI to check: who may call, what discovery
 * discloses, and what a response gives away.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgentServerTest {

  private static final String TOKEN = "unit-test-token";

  private AgentServer server;
  private AgentClient agent;

  @BeforeAll
  void startServer() throws Exception {
    // The agent serves only once the application has an event thread, so AWT's event queue is never
    // made on
    // a thread of the agent's. This test has no application and stands in for one here. Without it,
    // when this
    // class is the first to run, the queue is made on a thread of the server's, and every event
    // thread of
    // this JVM from then on is in the server's thread group, where another test finds it.
    EventQueue.invokeAndWait(() -> {});

    server = AgentServer.open(new AgentConfig("127.0.0.1", 0, TOKEN), new SwingDriver());
    agent = AgentClient.connect(server.port(), TOKEN);
  }

  @AfterAll
  void stopServer() {
    agent.close();
    server.close();
  }

  // A check for five product names let "NumberFormatException thrown" through: no answer may name
  // what serves it.
  @Test
  void noAnswerOfTheEndpointsNamesTheSoftwareThatAnswers() throws Exception {
    List<String> responses = new ArrayList<>();

    // Refused for want of a token, refused as no JSON-RPC, a method the endpoint does not take, a
    // path that is not the endpoint, one with a very long header, three that only look odd, and one
    // that names another host.
    responses.add(
        raw("POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"));
    responses.add(
        raw(
            "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:"
                + server.port()
                + "\r\nAuthorization: Bearer "
                + TOKEN
                + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: 2\r\n"
                + "Connection: close\r\n\r\n"
                + "{}"));
    responses.add(
        raw(
            "PUT /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer "
                + TOKEN
                + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"));
    responses.add(
        raw(
            "GET /elsewhere HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer "
                + TOKEN
                + "\r\nConnection: close\r\n\r\n"));
    responses.add(
        raw(
            "GET /mcp HTTP/1.1\r\nHost: x\r\nX-Long: "
                + "x".repeat(70_000)
                + "\r\nConnection: close\r\n\r\n"));
    responses.add(
        raw("POST /m cp HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"));
    responses.add(raw("GET /mcp HTTP/2.0\r\nHost: x\r\nConnection: close\r\n\r\n"));
    responses.add(
        raw(
            "POST http://x/mcp HTTP/1.1\r\n"
                + "Host: x\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n"));
    responses.add(
        raw(
            "POST /mcp HTTP/1.1\r\nHost: elsewhere.example:"
                + server.port()
                + "\r\nAuthorization: Bearer "
                + TOKEN
                + "\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"));

    for (String response : responses) {
      assertNamesNoProduct(response);

      assertFalse(
          response.contains("Exception"), "the response names an exception: " + head(response));
      assertFalse(
          response.contains("<h1>"), "the JDK's server answered this by itself: " + head(response));
    }

    assertTrue(responses.get(0).startsWith("HTTP/1.1 401"), head(responses.get(0)));
    assertTrue(responses.get(1).startsWith("HTTP/1.1 400"), head(responses.get(1)));
    assertTrue(responses.get(2).startsWith("HTTP/1.1 405"), head(responses.get(2)));
    assertTrue(responses.get(3).startsWith("HTTP/1.1 404"), head(responses.get(3)));

    for (String withoutToken : responses.subList(4, 8)) {
      assertTrue(withoutToken.startsWith("HTTP/1.1 401"), head(withoutToken));
    }

    assertTrue(responses.get(8).startsWith("HTTP/1.1 400"), head(responses.get(8)));
    assertTrue(responses.get(8).contains("the Host header"), head(responses.get(8)));
    assertTrue(responses.get(1).contains("and a method"), head(responses.get(1)));
  }

  // The JDK's server answers some requests before the endpoint, and so before any token; two of
  // those named an exception.
  @Test
  void whatTheJdksServerAnswersByItselfIsKnownAndNamesNoProduct() throws Exception {
    // None of these has a token, and none is asked for one: the endpoint never sees them. What each
    // is
    // answered with is the JDK's to say and changes with its updates, so it is held for the updates
    // it was
    // measured on. On any other, what is held is what holds on every one: no answer names a
    // product.
    String update = System.getProperty("java.version");

    Map<String, String> known = JdksOwnAnswers.on(update);

    if (known == null) {
      System.err.println(
          "[swing-agent] NOT HELD ON JAVA "
              + update
              + ": what the JDK's server answers by"
              + " itself. The list is held for "
              + JdksOwnAnswers.updatesHeld()
              + ".");
    }

    for (String request : JdksOwnAnswers.requests()) {
      String response = raw(request);

      assertNamesNoProduct(response);

      if (known == null) {
        continue;
      }

      String expected = known.get(request);

      if (expected == null) {
        // Not the JDK's to answer on this update: passed on, and asked for the token.
        assertTrue(
            response.startsWith("HTTP/1.1 401"), request + " was answered " + head(response));

        continue;
      }

      assertTrue(
          response.startsWith("HTTP/1.1 " + expected.substring(4, 7)),
          request + " was answered " + head(response));
      assertEquals(
          expected,
          response.substring(response.indexOf("\r\n\r\n") + 4),
          request + " was answered " + head(response));
    }

    // And one thing it says before the endpoint has asked for the token: go on, to a client that
    // asked whether
    // it may send its body.
    String expecting =
        raw(
            "POST /mcp HTTP/1.1\r\nHost: x\r\nExpect: 100-continue\r\nContent-Length: 2\r\n"
                + "Connection: close\r\n\r\n{}");

    assertTrue(expecting.startsWith("HTTP/1.1 100 Continue\r\n"), head(expecting));
    assertTrue(expecting.contains("\r\n\r\nHTTP/1.1 401 "), head(expecting));
    assertNamesNoProduct(expecting.substring(expecting.indexOf("HTTP/1.1 401")));
  }

  /**
   * No Server header, nothing that says what runs here, and no name of the software or of what it
   * is built on.
   */
  private static void assertNamesNoProduct(String response) {
    assertTrue(response.startsWith("HTTP/1.1 "), "no HTTP response: " + head(response));

    String lower = response.toLowerCase(Locale.ROOT);

    assertFalse(lower.contains("\nserver:"), "the response has a Server header: " + head(response));
    assertFalse(
        lower.contains("x-powered-by"), "the response says what powers it: " + head(response));

    for (String name :
        List.of("java", "jdk", "openjdk", "temurin", "httpserver", "sun.", "swing", "agent")) {
      assertFalse(lower.contains(name), "the response names " + name + ": " + head(response));
    }
  }

  // Discovery is answered to any token holder: a JVM's arguments can hold secrets, and are never
  // said.
  @Test
  void discoverySaysWhichJvmTheAgentIsInAndNothingOfItsArgumentsOrItsWindows() {
    JsonNode jvm = agent.discovered().get("_meta").get("com.digitalpetri.swingagent/jvm");

    assertEquals(ProcessHandle.current().pid(), jvm.get("pid").asLong());

    // What this JVM was started with, up to its first argument.
    String command = System.getProperty("sun.java.command");

    assertEquals(command.substring(0, command.indexOf(' ')), jvm.get("main").asText());
    assertTrue(jvm.get("startedAtEpochMs").asLong() <= System.currentTimeMillis(), jvm.toString());

    for (String field : names(jvm)) {
      assertTrue(
          List.of("pid", "main", "executable", "startedAtEpochMs", "java", "os", "display")
              .contains(field),
          jvm.toString());
    }

    // What the JVM is, and whose its display is: this server was started with no word of that.
    assertEquals(System.getProperty("java.version"), jvm.get("java").asText());
    assertFalse(jvm.get("display").get("own").asBoolean(), jvm.toString());
  }

  private static List<String> names(JsonNode object) {
    List<String> names = new ArrayList<>();

    object.fieldNames().forEachRemaining(names::add);

    return names;
  }

  /** Sends bytes to the server as they are and returns everything it answers, headers and all. */
  private String raw(String request) throws IOException {
    try (Socket socket = new Socket("127.0.0.1", server.port())) {
      socket.setSoTimeout(5000);

      OutputStream out = socket.getOutputStream();
      out.write(request.getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
      socket.shutdownOutput();

      InputStream in = socket.getInputStream();
      byte[] answer = new byte[1 << 16];
      int length = 0;

      try {
        for (int read = in.read(answer);
            read > 0 && length < answer.length;
            read = in.read(answer, length, answer.length - length)) {
          length += read;
        }
      } catch (IOException e) {
        // The server stopped talking or closed the connection: what came so far is the answer.
      }

      return new String(answer, 0, length, StandardCharsets.ISO_8859_1);
    }
  }

  private static String head(String response) {
    return response.substring(0, Math.min(response.length(), 300));
  }
}
