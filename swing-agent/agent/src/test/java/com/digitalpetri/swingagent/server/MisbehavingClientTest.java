package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.McpEndpoint;
import com.digitalpetri.mcp.Workers;
import com.digitalpetri.swingagent.testing.AgentClient;
import com.digitalpetri.swingagent.testing.McpClient;
import com.digitalpetri.swingagent.ui.Stage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.BindException;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The server by itself against clients that do not behave: ones that stop halfway, send a byte at a
 * time, never read what they asked for, or cut the connection. Whatever a client does, it holds one
 * of the server's threads no longer than the server's own limits allow, and the server goes on
 * serving.
 *
 * <p>The server here has limits a test can wait out: 400 ms to send a request, 1500 ms to take an
 * answer.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MisbehavingClientTest {

  private static final String TOKEN = "misbehaving-test-token";

  private static final long READ_LIMIT_MS = 300;
  private static final long WRITE_LIMIT_MS = 500;

  /**
   * How much later than a limit the server may let go: its watch looks every quarter of a second.
   */
  private static final long SLACK_MS = 1000;

  /**
   * How much later than the moment given to the rest of a refused request the server may let go.
   * Together they are less than the time a client has to send a request, so a test can tell the two
   * apart.
   */
  private static final long MOMENT_SLACK_MS = 180;

  private static final ObjectMapper JSON = new ObjectMapper();

  private Stage stage;
  private AgentServer server;
  private McpClient client;

  /**
   * A canvas of random pixels: its picture is as large as a picture may be, since none of it
   * compresses.
   */
  private static final class Noise extends JComponent {

    private static final long serialVersionUID = 1L;

    private final transient SplittableRandom random = new SplittableRandom(7);

    Noise(int side) {
      setName("noise");
      setPreferredSize(new Dimension(side, side));
    }

    @Override
    protected void paintComponent(Graphics g) {
      Rectangle clip = g.getClipBounds();
      BufferedImage image = new BufferedImage(clip.width, clip.height, BufferedImage.TYPE_INT_RGB);
      int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();

      for (int i = 0; i < pixels.length; i++) {
        pixels[i] = random.nextInt();
      }

      g.drawImage(image, clip.x, clip.y, null);
    }
  }

  @BeforeAll
  void startServer() throws Exception {
    stage = Stage.open();

    // 1150 by 1150 random pixels are a PNG of just under 4 MiB, and an answer of more than 5 MB.
    stage.window("Noise", content -> content.add(new JScrollPane(new Noise(1150))));

    server =
        AgentServer.open(
            new AgentConfig("127.0.0.1", 0, TOKEN),
            stage.driver(),
            "dev",
            READ_LIMIT_MS,
            WRITE_LIMIT_MS);

    client =
        new McpClient(
            URI.create("http://127.0.0.1:" + server.port() + "/mcp"),
            TOKEN,
            Duration.ofSeconds(30),
            "test",
            "0");
  }

  @AfterAll
  void stopServer() {
    server.close();
    stage.close();
  }

  // The JDK's server waits on a half-sent request for good: a client that stops halfway would hold
  // a thread for ever.
  @Test
  void aClientThatStopsHalfwayThroughARequestIsLetGoOfWhenItsTimeIsUp() throws Exception {
    String whole = conforming("server/discover", "{}");
    int headEnd = whole.indexOf("\r\n\r\n") + 4;

    Map<String, String> halves =
        Map.of(
            "half a request line", "POST /mc",
            "the request line and half the headers", whole.substring(0, headEnd - 20),
            "the headers and no body", whole.substring(0, headEnd),
            "the headers and half the body", whole.substring(0, headEnd + 10));

    List<CompletableFuture<Void>> checks = new ArrayList<>();

    for (Map.Entry<String, String> half : halves.entrySet()) {
      checks.add(
          CompletableFuture.runAsync(() -> {
            try (Socket socket = Wire.open(server.port())) {
              long sent = System.nanoTime();

              socket.getOutputStream().write(half.getValue().getBytes(StandardCharsets.UTF_8));
              socket.getOutputStream().flush();

              // The server says what it can, if anything, and then closes the connection by itself.
              String answer = Wire.readToEnd(socket);

              long heldMs = (System.nanoTime() - sent) / 1_000_000;

              assertTrue(
                  heldMs >= READ_LIMIT_MS - 100,
                  half.getKey() + ": let go of after only " + heldMs + " ms");
              assertTrue(
                  heldMs < 2 * READ_LIMIT_MS + SLACK_MS,
                  half.getKey() + ": held for " + heldMs + " ms: " + answer);

              assertFalse(
                  answer.contains("resultType"), half.getKey() + " was answered: " + answer);
            } catch (IOException e) {
              throw new AssertionError(half.getKey(), e);
            }
          }));
    }

    for (CompletableFuture<Void> check : checks) {
      check.get(20, TimeUnit.SECONDS);
    }

    assertNoThreadIsHeld("half-sent requests");
    assertServes();
  }

  // Eight clients with no token each promised a body and sent none, and a caller with the token
  // waited 59.6 s.
  @Test
  void aRequestRefusedFromItsHeadIsGivenAMomentForItsBodyAndNoLonger() throws Exception {
    String authorized = "Host: x\r\nAuthorization: Bearer " + TOKEN + "\r\n";
    String promised = "Content-Length: 1000\r\n\r\n";

    // Each is answered from its head, promises a body, and sends none of it.
    Map<String, String> refused =
        Map.of(
            "401 no token", "POST /mcp HTTP/1.1\r\nHost: x\r\n" + promised,
            "401 the wrong token",
                "POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer no\r\n" + promised,
            "401 no token, on a path that is not the endpoint",
                "PUT /elsewhere HTTP/1.1\r\nHost: x\r\n" + promised,
            "413 a length over the limit",
                "POST /mcp HTTP/1.1\r\n"
                    + authorized
                    + "Content-Length: "
                    + (McpEndpoint.MAX_REQUEST_BYTES + 1)
                    + "\r\n\r\n");

    List<CompletableFuture<Void>> checks = new ArrayList<>();

    for (Map.Entry<String, String> request : refused.entrySet()) {
      checks.add(
          CompletableFuture.runAsync(() -> {
            try (Socket socket = Wire.open(server.port())) {
              long sent = System.nanoTime();

              socket.getOutputStream().write(request.getValue().getBytes(StandardCharsets.UTF_8));
              socket.getOutputStream().flush();

              // The answer comes at once. The connection is closed a moment later, by the server:
              // not when the time to send a request is up, and not when the time to take an answer
              // is.
              Wire.Answer answer = Wire.parse(Wire.readToEnd(socket));

              long heldMs = (System.nanoTime() - sent) / 1_000_000;

              assertEquals(
                  request.getKey().substring(0, 3),
                  String.valueOf(answer.status()),
                  request.getKey());
              assertTrue(
                  heldMs < Workers.REST_LIMIT_MS + MOMENT_SLACK_MS,
                  request.getKey() + ": held for " + heldMs + " ms");
            } catch (IOException e) {
              throw new AssertionError(request.getKey(), e);
            }
          }));
    }

    for (CompletableFuture<Void> check : checks) {
      check.get(20, TimeUnit.SECONDS);
    }

    assertNoThreadIsHeld("requests refused from their heads");
  }

  // A HEAD's answer is ended by waiting for the rest of the request: one that promises a body is
  // let go of at once.
  @Test
  void aHeadWithNoTokenThatPromisesABodyIsNotAnsweredAndNotWaitedFor() throws Exception {
    // A HEAD can't be answered with a body, and an answer without one is ended by waiting for the
    // rest of
    // the request. No client sends a HEAD with a body: it is let go of at once, unanswered.
    try (Socket socket = Wire.open(server.port())) {
      long sent = System.nanoTime();

      socket
          .getOutputStream()
          .write(
              "HEAD /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 1000\r\n\r\n"
                  .getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();

      String answer = Wire.readToEnd(socket);

      long heldMs = (System.nanoTime() - sent) / 1_000_000;

      assertEquals("", answer);
      assertTrue(heldMs < MOMENT_SLACK_MS, "held for " + heldMs + " ms");
    }

    // One that promises none is answered as any request with no token is, without a body.
    Wire.Answer plain =
        Wire.send(server.port(), "HEAD /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");

    assertEquals(401, plain.status());
    assertEquals("", plain.body());

    assertNoThreadIsHeld("a HEAD that promised a body");
  }

  // A caller with the token is read whole before it is judged, and has the time any request has.
  @Test
  void withTheTokenARequestIsReadBeforeItIsJudgedSoItsBodyHasTheTimeARequestHas() throws Exception {
    String authorized = "Host: x\r\nAuthorization: Bearer " + TOKEN + "\r\n";

    Map<String, String> requests =
        Map.of(
            "404", "POST /elsewhere HTTP/1.1\r\n" + authorized,
            "405", "PUT /mcp HTTP/1.1\r\n" + authorized,
            "403", "POST /mcp HTTP/1.1\r\n" + authorized + "Origin: https://elsewhere.example\r\n");

    List<CompletableFuture<Void>> stalledChecks = new ArrayList<>();

    for (Map.Entry<String, String> request : requests.entrySet()) {
      // With its body, it is answered: without one in its turn, since the request has been read
      // whole.
      Wire.Answer whole =
          Wire.send(
              server.port(),
              request.getValue() + "Connection: close\r\nContent-Length: 4\r\n\r\nbody");

      assertEquals(request.getKey(), String.valueOf(whole.status()));
      assertEquals("", whole.body(), request.getKey());

      // With a body promised and never sent, it has the time any request has to arrive, and then
      // its connection is closed like any that stops halfway. It holds the token, so that is its
      // due.
      stalledChecks.add(
          CompletableFuture.runAsync(() -> {
            try (Socket socket = Wire.open(server.port())) {
              long sent = System.nanoTime();

              socket
                  .getOutputStream()
                  .write(
                      (request.getValue() + "Content-Length: 1000\r\n\r\n")
                          .getBytes(StandardCharsets.UTF_8));
              socket.getOutputStream().flush();

              String answer = Wire.readToEnd(socket);

              long heldMs = (System.nanoTime() - sent) / 1_000_000;

              assertEquals("", answer, request.getKey());
              assertTrue(
                  heldMs >= READ_LIMIT_MS - 100 && heldMs < 2 * READ_LIMIT_MS + SLACK_MS,
                  request.getKey() + ": held for " + heldMs + " ms");
            } catch (IOException e) {
              throw new AssertionError(request.getKey(), e);
            }
          }));
    }

    for (CompletableFuture<Void> check : stalledChecks) {
      check.get(20, TimeUnit.SECONDS);
    }

    assertNoThreadIsHeld("requests with the token that stopped before their bodies");
  }

  // A caller once waited a minute behind eight clients with no token that promised a body and sent
  // none.
  @Test
  void clientsWithNoTokenThatPromiseABodyHoldAThreadForAMomentOnly() throws Exception {
    List<Socket> strangers = new ArrayList<>();

    try {
      // One for every thread the server has. Each promises a body, sends none, and keeps its
      // connection.
      for (int i = 0; i < AgentServer.WORKERS; i++) {
        Socket socket = Wire.open(server.port());

        socket
            .getOutputStream()
            .write(
                "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Length: 1000\r\n\r\n"
                    .getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();

        strangers.add(socket);
      }

      // A caller who once waited a minute behind eight of these.
      long asked = System.nanoTime();

      assertEquals(7, client.listTools().size());

      long waitedMs = (System.nanoTime() - asked) / 1_000_000;

      assertTrue(
          waitedMs < Workers.REST_LIMIT_MS + MOMENT_SLACK_MS,
          "a caller with the token waited " + waitedMs + " ms");

      for (Socket stranger : strangers) {
        assertEquals(401, Wire.parse(Wire.readToEnd(stranger)).status());
      }
    } finally {
      for (Socket socket : strangers) {
        socket.close();
      }
    }

    assertNoThreadIsHeld("strangers that promised a body");
  }

  // A body on its way is read and thrown away, so the refusal is heard whole and the connection
  // takes the next request.
  @Test
  void aBodyThatIsOnItsWayIsTakenSoTheRefusalIsHeardAndTheConnectionGoesOn() throws Exception {
    String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
    String head =
        "POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer no\r\nContent-Length: "
            + body.length()
            + "\r\n\r\n";

    // The wrong token, and a body as short as a real call's: in one piece with its head, and a
    // little after.
    for (long afterMs : List.of(0L, Workers.REST_LIMIT_MS / 3)) {
      try (Socket socket = Wire.open(server.port())) {
        OutputStream out = socket.getOutputStream();

        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();

        Thread.sleep(afterMs);

        out.write(body.getBytes(StandardCharsets.UTF_8));
        out.flush();

        String first = readThrough(socket, "{\"error\":\"unauthorized\"}");

        assertTrue(first.startsWith("HTTP/1.1 401"), first);

        // Nothing of the first request is left in the way, so the same connection takes the next.
        out.write(conforming("server/discover", "{}").getBytes(StandardCharsets.UTF_8));
        out.flush();

        Wire.Answer second = Wire.parse(Wire.readToEnd(socket));

        assertEquals(
            200, second.status(), "the body came " + afterMs + " ms late: " + second.everything());
        assertTrue(second.body().contains("\"resultType\":\"complete\""), second.body());
      }
    }
  }

  // The JDK's server reads 64 KiB of a refused request and resets the connection on the rest, so
  // its 401 was lost.
  @Test
  void aRefusedRequestFarLargerThanTheJdkWouldReadIsReadToItsEndSoItsRefusalIsHeardWhole()
      throws Exception {
    // A megabyte with the token, which is more than a request may be. And with the wrong token as
    // much as is
    // read and thrown away, to the byte. The JDK's server would read 64 KiB of either, close the
    // connection
    // on the rest, and leave the client with whatever of the answer had reached it by then.
    Map<String, Integer> sent =
        Map.of("Bearer " + TOKEN, 1 << 20, "Bearer no", McpEndpoint.MAX_REST_BYTES);

    Map<String, List<String>> heard =
        Map.of(
            "Bearer " + TOKEN,
            List.of("HTTP/1.1 413", "larger than " + McpEndpoint.MAX_REQUEST_BYTES + " bytes\"}}"),
            "Bearer no",
            List.of("HTTP/1.1 401", "{\"error\":\"unauthorized\"}"));

    for (Map.Entry<String, Integer> request : sent.entrySet()) {
      byte[] body = new byte[request.getValue()];
      Arrays.fill(body, (byte) ' ');

      List<String> expected = heard.get(request.getKey());

      try (Socket socket = Wire.open(server.port())) {
        OutputStream out = socket.getOutputStream();

        out.write(
            ("POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: "
                    + request.getKey()
                    + "\r\nContent-Length: "
                    + body.length
                    + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();

        // The whole refusal, to the last byte of its body.
        String first = readThrough(socket, expected.get(1));

        assertTrue(first.startsWith(expected.get(0)), first);

        // And nothing of the request is left in the way: the same connection takes the next.
        out.write(conforming("server/discover", "{}").getBytes(StandardCharsets.UTF_8));
        out.flush();

        Wire.Answer second = Wire.parse(Wire.readToEnd(socket));

        assertEquals(
            200, second.status(), body.length + " bytes were refused: " + second.everything());
        assertTrue(second.body().contains("\"resultType\":\"complete\""), second.body());
      }
    }

    assertNoThreadIsHeld("refused requests that were read to their end");
  }

  // Eight megabyte requests at once hung on Java 17: what is left of a refused request is read only
  // so far.
  @Test
  void whatIsLeftOfARefusedRequestIsReadOnlySoFarAndThenTheConnectionIsLetGo() throws Exception {
    // Sixteen times what is read and thrown away, sent for as long as anyone takes it: with no
    // token, and
    // with it.
    long promised = 16L * McpEndpoint.MAX_REST_BYTES;

    for (String authorization : List.of("", "Authorization: Bearer " + TOKEN + "\r\n")) {
      long taken = sendUntilRefused(authorization, promised);

      // What was taken is what the server read, and what the two ends of the connection had room
      // for.
      assertTrue(taken < promised / 2, taken + " of " + promised + " bytes were taken");
    }

    assertNoThreadIsHeld("clients that sent more than is thrown away");
  }

  // Large requests read at once ran an application out of memory; one at a time, and small ones go
  // by.
  @Test
  void oneLargeRequestIsReadAtATimeAndSmallOnesAreNotKeptWaiting() throws Exception {
    try (Socket stalled = Wire.open(server.port())) {
      // A request with the token that says it is large, sends a little of itself, and stops.
      stalled
          .getOutputStream()
          .write(
              ("POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer "
                      + TOKEN
                      + "\r\nContent-Length: 100000\r\n\r\n{\"jsonrpc\":")
                  .getBytes(StandardCharsets.UTF_8));
      stalled.getOutputStream().flush();

      Thread.sleep(READ_LIMIT_MS / 2);

      // A small request is read at once, large one or no large one.
      long asked = System.nanoTime();

      assertEquals(7, client.listTools().size());

      assertTrue(
          (System.nanoTime() - asked) / 1_000_000 < READ_LIMIT_MS / 2,
          "a small request waited behind a large one");

      // Another large request waits until the first is let go of, which is when its time to arrive
      // is up,
      // and is then read and answered. A text of 50,000 characters is typed into nothing here.
      long sent = System.nanoTime();

      McpClient.ToolResult typed =
          client.callTool(
              "perform",
              Map.of(
                  "action",
                  "type",
                  "query",
                  Map.of("name", "no-such-field"),
                  "text",
                  "x".repeat(50_000)));

      long waitedMs = (System.nanoTime() - sent) / 1_000_000;

      assertTrue(typed.text().contains("not_found"), typed.text());
      assertTrue(
          waitedMs >= READ_LIMIT_MS / 2 - 100,
          "a second large request was read after " + waitedMs + " ms, beside the first");
      assertTrue(
          waitedMs < READ_LIMIT_MS + SLACK_MS, "a second large request waited " + waitedMs + " ms");
    }

    assertNoThreadIsHeld("a large request that stalled");
  }

  // The limit on reading a request ends when it is read: a long tool call is no slow client.
  @Test
  void aToolCallMayTakeLongerThanAClientHasToSendItsRequest() {
    // Three times as long as a request may take to arrive. The limit on reading ends when the
    // request is read.
    long quietMs = 3 * READ_LIMIT_MS;
    long asked = System.nanoTime();

    McpClient.ToolResult settled =
        client.callTool("settle", Map.of("quiet_ms", quietMs, "timeout_ms", 10_000));

    long tookMs = (System.nanoTime() - asked) / 1_000_000;

    assertFalse(settled.isError(), settled.text());
    assertTrue(tookMs >= quietMs, "settled after only " + tookMs + " ms");
  }

  // A client that trickles a byte at a time must not get round the time a request has to arrive.
  @Test
  void aClientThatSendsAByteAtATimeHasNoMoreTimeThanOneThatStops() throws Exception {
    byte[] request = conforming("server/discover", "{}").getBytes(StandardCharsets.UTF_8);

    try (Socket socket = Wire.open(server.port())) {
      socket.setTcpNoDelay(true);

      OutputStream out = socket.getOutputStream();
      long start = System.nanoTime();

      // A byte every 25 ms: the whole request would take several seconds.
      IOException cutOff =
          assertThrows(
              IOException.class,
              () -> {
                for (byte one : request) {
                  out.write(one);
                  out.flush();

                  Thread.sleep(25);

                  assertTrue(
                      System.nanoTime() - start < Duration.ofSeconds(10).toNanos(),
                      "still being read");
                }
              });

      long heldMs = (System.nanoTime() - start) / 1_000_000;

      assertTrue(heldMs < READ_LIMIT_MS + SLACK_MS, "held for " + heldMs + " ms: " + cutOff);
    }

    assertNoThreadIsHeld("a dribbling client");
    assertServes();
  }

  // The JDK's server waits on a client that never reads for good: the agent's own limit lets it go.
  @Test
  void aClientThatNeverReadsItsAnswerIsLetGoOfWhenItsTimeIsUp() throws Exception {
    try (Socket socket = new Socket()) {
      // As little room as there is, so that the answer can't simply be parked in the socket's
      // buffers.
      socket.setReceiveBufferSize(4096);
      socket.connect(new java.net.InetSocketAddress("127.0.0.1", server.port()));
      socket.setSoTimeout(10_000);

      socket.getOutputStream().write(screenshot().getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();

      // Wait until the server has started writing the answer, then wait for its write limit to let
      // go.
      awaitReadable(socket);

      assertNoThreadIsHeld("a client that reads nothing");

      // What did arrive is the start of the answer, cut short: the server closed the connection on
      // it.
      String received = Wire.readToEnd(socket);

      assertTrue(received.startsWith("HTTP/1.1 200"), head(received));
      assertFalse(
          received.endsWith("0\r\n\r\n"),
          "the whole answer fitted the buffers: " + received.length());
    }

    assertServes();
  }

  // Eight callers that never took their pictures held 32 MB, and an application told to exit when
  // out of memory did.
  @Test
  void whileOneCallerHasNotTakenItsPictureNoOtherPictureIsMade() throws Exception {
    Map<String, Object> noise = Map.of("query", Map.of("name", "noise"));

    try (Socket socket = new Socket()) {
      // A caller that asks for a picture of 4 MiB and reads none of it.
      socket.setReceiveBufferSize(4096);
      socket.connect(new java.net.InetSocketAddress("127.0.0.1", server.port()));

      socket.getOutputStream().write(screenshot().getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();

      awaitReadable(socket);

      // Another caller's picture waits for as long as that caller said, and is then not made.
      long asked = System.nanoTime();

      McpClient.ToolResult waited =
          client.callTool(
              "screenshot", Map.of("query", Map.of("name", "noise"), "timeout_ms", 150));

      long waitedMs = (System.nanoTime() - asked) / 1_000_000;

      assertTrue(waited.isError(), waited.text());
      assertEquals("edt_timeout", JSON.readTree(waited.text()).at("/error/code").asText());
      assertTrue(waited.text().contains("one picture is in hand at a time"), waited.text());
      assertTrue(waitedMs >= 100 && waitedMs < 1200, "it waited " + waitedMs + " ms");

      // Nothing else waits: it is the picture that is held, and no call.
      long looked = System.nanoTime();

      assertFalse(client.callTool("locate", Map.of("query", Map.of("name", "noise"))).isError());
      assertTrue(
          (System.nanoTime() - looked) / 1_000_000 < 300,
          "a caller that only looks was kept waiting");
    }

    // The caller that never read is let go of when its time to take the answer is up, and its
    // picture with it.
    assertNoThreadIsHeld("a picture nobody took");

    McpClient.ToolResult taken = client.callTool("screenshot", noise);

    assertFalse(taken.isError(), taken.text());
    assertTrue(
        taken.image().length > 3_500_000, "the picture is only " + taken.image().length + " bytes");
  }

  // A connection cut by the client must cost the server nothing it does not get back.
  @Test
  void aConnectionCutInTheMiddleOfARequestLeavesTheServerServing() throws Exception {
    String whole = conforming("tools/list", "{}");

    for (int cutAt : List.of(5, 40, whole.indexOf("\r\n\r\n") + 2, whole.length() - 5)) {
      try (Socket socket = Wire.open(server.port())) {
        socket.getOutputStream().write(whole.substring(0, cutAt).getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();

        // Reset, not closed politely: what a client that died looks like.
        socket.setSoLinger(true, 0);
      }
    }

    assertNoThreadIsHeld("requests cut short");
    assertServes();
  }

  // The same, cut while the answer is written.
  @Test
  void aConnectionCutInTheMiddleOfAnAnswerLeavesTheServerServing() throws Exception {
    // Cut before the answer has begun, while the picture is being made.
    try (Socket socket = Wire.open(server.port())) {
      socket.getOutputStream().write(screenshot().getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();
      socket.setSoLinger(true, 0);
    }

    // Cut after its first bytes have been read.
    try (Socket socket = Wire.open(server.port())) {
      socket.getOutputStream().write(screenshot().getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();

      byte[] first = socket.getInputStream().readNBytes(20_000);

      assertTrue(new String(first, StandardCharsets.ISO_8859_1).startsWith("HTTP/1.1 200"));

      socket.setSoLinger(true, 0);
    }

    assertNoThreadIsHeld("answers cut short");
    assertServes();

    // And the same picture, asked for by a client that takes it, arrives whole.
    McpClient.ToolResult picture =
        client.callTool("screenshot", Map.of("query", Map.of("name", "noise")));

    assertFalse(picture.isError(), picture.text());
    assertTrue(
        picture.image().length > 3_500_000,
        "the picture is only " + picture.image().length + " bytes");

    // Whole, and a picture: a decoder that knows nothing of the agent reads all 1150 rows of it.
    BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(picture.image()));

    assertEquals(1150, decoded.getWidth());
    assertEquals(1150, decoded.getHeight());
    assertEquals(1150, JSON.readTree(picture.text()).get("height").asInt());
  }

  // More stalled clients than threads must delay the others only until their own time is up.
  @Test
  void moreStalledClientsThanThereAreThreadsDelayOthersOnlyUntilTheirTimeIsUp() throws Exception {
    List<Socket> stalled = new ArrayList<>();

    try {
      for (int i = 0; i < AgentServer.WORKERS + 4; i++) {
        Socket socket = Wire.open(server.port());

        socket
            .getOutputStream()
            .write("POST /mcp HTTP/1.1\r\nHost: x\r\n".getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();

        stalled.add(socket);
      }

      // Every thread is taken by a client that has shown no token. A caller with one still gets its
      // turn.
      long asked = System.nanoTime();

      assertEquals(7, client.listTools().size());

      long waitedMs = (System.nanoTime() - asked) / 1_000_000;

      assertTrue(
          waitedMs < 2 * READ_LIMIT_MS + SLACK_MS, "a real client waited " + waitedMs + " ms");
    } finally {
      for (Socket socket : stalled) {
        socket.close();
      }
    }

    assertNoThreadIsHeld("stalled clients");
  }

  // Clients at once share the server's threads: each must get its own answer and no other's.
  @Test
  void clientsAtOnceAreEachAnsweredWithTheirOwnAnswer() throws Exception {
    List<CompletableFuture<List<String>>> all = new ArrayList<>();

    for (int c = 0; c < 6; c++) {
      String name = "client-" + c;

      all.add(
          CompletableFuture.supplyAsync(() -> {
            McpClient own =
                new McpClient(
                    URI.create("http://127.0.0.1:" + server.port() + "/mcp"),
                    TOKEN,
                    Duration.ofSeconds(30),
                    name,
                    "0");

            List<String> wrong = new ArrayList<>();

            if (own.listTools().size() != 7) {
              wrong.add("listTools size != 7");
            }

            for (int i = 0; i < 15; i++) {
              // A ref only this client asks for, which the answer repeats in its stale_ref error.
              String ref = name + "-" + i;
              String text = own.callTool("describe", Map.of("ref", ref)).text();

              if (!text.contains("stale_ref") || !text.contains(ref)) {
                wrong.add(ref + ": " + text);
              }
            }

            return wrong;
          }));
    }

    for (CompletableFuture<List<String>> one : all) {
      assertEquals(List.of(), one.get(60, TimeUnit.SECONDS));
    }

    assertNoThreadIsHeld("clients at once");
  }

  // A thread of the agent's that is no daemon keeps the application's JVM from ending.
  @Test
  void everyThreadOfTheServerIsADaemonAndCarriesTheAgentsName() {
    client.discover();

    List<String> wrong = new ArrayList<>();
    int own = 0;

    for (Thread thread : Thread.getAllStackTraces().keySet()) {
      ThreadGroup group = thread.getThreadGroup();

      if (group != null && group.getName().equals("swing-agent")) {
        own++;

        if (!thread.isDaemon() || !thread.getName().startsWith("swing-agent-")) {
          wrong.add(thread.getName() + (thread.isDaemon() ? "" : ", which is no daemon"));
        }
      }

      // What the JDK's server calls its two threads, which the agent renames.
      if (thread.getName().equals("HTTP-Dispatcher")
          || thread.getName().equals("idle-timeout-task")) {
        wrong.add(thread.getName() + ", which the JDK named");
      }
    }

    assertEquals(List.of(), wrong);
    assertTrue(
        own >= 4,
        "found only " + own + " threads of the server: a dispatcher, a timer, a watch, a worker");
  }

  // A failed start must leave no thread in the application's JVM.
  @Test
  void aStartOnAPortThatIsTakenFailsAndLeavesNoThreadBehind() throws Exception {
    int before = serverThreads();

    assertThrows(
        BindException.class,
        () -> AgentServer.open(new AgentConfig("127.0.0.1", server.port(), TOKEN), stage.driver()));

    // The thread that tried is ending or has ended. Nothing else was ever started.
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

    while (serverThreads() > before && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }

    assertTrue(
        serverThreads() <= before,
        "threads of the server: " + before + " before, " + serverThreads() + " after");
    assertServes();
  }

  private static int serverThreads() {
    int count = 0;

    for (Thread thread : Thread.getAllStackTraces().keySet()) {
      ThreadGroup group = thread.getThreadGroup();

      // Workers come and go with the requests. The rest are there for as long as a server is.
      if (group != null
          && group.getName().equals("swing-agent")
          && !thread.getName().matches("swing-agent-http-\\d+")) {
        count++;
      }
    }

    return count;
  }

  /**
   * Sends a request that promises a body of some length, and of the body as much as the server and
   * the connection take.
   *
   * @return how many bytes of the body were taken before the connection was closed, or all of them.
   */
  private long sendUntilRefused(String authorization, long promised) throws IOException {
    byte[] block = new byte[64 * 1024];
    long taken = 0;

    try (Socket socket = Wire.open(server.port())) {
      OutputStream out = socket.getOutputStream();

      out.write(
          ("POST /mcp HTTP/1.1\r\nHost: x\r\n"
                  + authorization
                  + "Content-Length: "
                  + promised
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.UTF_8));

      try {
        while (taken < promised) {
          out.write(block);

          taken += block.length;
        }
      } catch (IOException e) {
        // The connection was closed on it.
      }
    }

    return taken;
  }

  /** A request as the revision has it, with the token, as the text that goes over the wire. */
  private String conforming(String method, String params) throws IOException {
    String body =
        client.body(
            1, method, (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(params));

    StringBuilder headers = new StringBuilder();
    List<String> required = client.headers(method, JSON.readTree(params));

    for (int i = 0; i + 1 < required.size(); i += 2) {
      headers.append(required.get(i)).append(": ").append(required.get(i + 1)).append("\r\n");
    }

    return Wire.post(server.port(), TOKEN, headers.toString(), body);
  }

  /** A request for the picture of noise, whose answer is more than 5 MB. */
  private String screenshot() throws IOException {
    return conforming(
        "tools/call", "{\"name\":\"screenshot\",\"arguments\":{\"query\":{\"name\":\"noise\"}}}");
  }

  /**
   * Waits for the server's threads to let go, and holds the server to its limits where the machine
   * had time for them.
   *
   * <p>The limits are times on a clock, and so is this wait. On a machine with more to do than it
   * has processors, a thread that is ready to let go may not run for seconds, and a wait as long as
   * the limits then ends with a thread still counted that is merely late. So the wait goes on well
   * past the limits. A thread that never lets go fails the test, with where it is. One that lets go
   * late fails it only if this thread's own short sleeps were on time meanwhile, which says the
   * machine was not what kept it.
   */
  private void assertNoThreadIsHeld(String after) throws InterruptedException {
    long limitMs = 2 * READ_LIMIT_MS + WRITE_LIMIT_MS + SLACK_MS;

    long began = System.nanoTime();
    long worstSleepMs = 0;
    String whenTheLimitPassed = null;

    // A thread counts as let go once none has been counted for a while. The count is read once a
    // round, and
    // the verdict is that reading: a cut request the server has not begun on yet is counted a
    // moment later,
    // and a second reading after the loop would find it and call a thread that is only late to
    // start held.
    long quietSince = -1;
    boolean letGo = false;

    while (!letGo && msSince(began) < PATIENCE_MS) {
      if (server.busy() > 0) {
        quietSince = -1;
      } else if (quietSince < 0) {
        quietSince = System.nanoTime();
      } else if (msSince(quietSince) >= QUIET_MS) {
        letGo = true;
        break;
      }

      long slept = System.nanoTime();

      Thread.sleep(10);

      // How much longer than asked this thread was away: what a thread of the server's waits as
      // well.
      worstSleepMs = Math.max(worstSleepMs, msSince(slept) - 10);

      if (!letGo && whenTheLimitPassed == null && msSince(began) > limitMs + QUIET_MS) {
        whenTheLimitPassed = whereTheServersThreadsAre();
      }
    }

    long tookMs = msSince(began);

    assertTrue(
        letGo,
        "threads still held "
            + tookMs
            + " ms after "
            + after
            + ", at: "
            + whereTheServersThreadsAre());

    if (whenTheLimitPassed != null) {
      String late =
          "the server's threads let go "
              + tookMs
              + " ms after "
              + after
              + ", and their limits give"
              + " them "
              + limitMs
              + " ms. This thread's own sleeps of 10 ms were up to "
              + worstSleepMs
              + " ms late meanwhile. When the limits passed the server's threads were at: "
              + whenTheLimitPassed;

      System.out.println("[misbehaving-client-test] " + late);

      assertTrue(worstSleepMs >= STARVED_MS, late);
    }
  }

  /**
   * How long no thread must have been counted before the server's threads are said to have let go.
   */
  private static final long QUIET_MS = 40;

  private static void awaitReadable(Socket socket) throws IOException, InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();

    while (socket.getInputStream().available() == 0 && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }

    assertTrue(
        socket.getInputStream().available() > 0, "the server never began writing the answer");
  }

  /** How long this test waits for a thread that is late, before it calls it held. */
  private static final long PATIENCE_MS = 60_000;

  /**
   * A sleep of 20 ms that ends this much late says the machine keeps threads waiting, the server's
   * among them.
   */
  private static final long STARVED_MS = 200;

  private static long msSince(long nanos) {
    return (System.nanoTime() - nanos) / 1_000_000;
  }

  /** Where each thread of the server's is, in a few frames: what a held thread is held at. */
  private static String whereTheServersThreadsAre() {
    StringBuilder where = new StringBuilder();

    Thread.getAllStackTraces()
        .forEach((thread, frames) -> {
          ThreadGroup group = thread.getThreadGroup();

          if (group != null && group.getName().equals("swing-agent")) {
            where.append(thread.getName()).append(' ').append(thread.getState()).append(':');

            for (int i = 0; i < Math.min(6, frames.length); i++) {
              where.append(' ').append(frames[i]);
            }

            where.append("; ");
          }
        });

    return where.toString();
  }

  private void assertServes() {
    JsonNode discovered = client.discover();

    assertEquals("complete", discovered.get("resultType").asText());

    try (AgentClient agent = AgentClient.connect(server.port(), TOKEN)) {
      assertEquals("Noise", agent.ok("observe").at("/windows/0/text").asText());
    }
  }

  /** Reads from a connection up to and including a text, and no further. */
  private static String readThrough(Socket socket, String text) throws IOException {
    StringBuilder read = new StringBuilder();

    while (!read.toString().endsWith(text)) {
      int next = socket.getInputStream().read();

      assertTrue(next >= 0, "the connection ended after: " + read);

      read.append((char) next);
    }

    return read.toString();
  }

  private static String head(String answer) {
    return answer.substring(0, Math.min(answer.length(), 200));
  }
}
