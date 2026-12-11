package com.digitalpetri.mcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.mcp.json.JsonException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The endpoint as a server on it is called, against MCP's stateless revision, 2026-07-28: through
 * the JDK's HTTP client, and a socket where a request must say what that client won't let it.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class McpServerTest {

  private static final Map<String, Object> NO_ARGUMENTS =
      Map.of("type", "object", "properties", Map.of());

  private final HttpClient http =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(Duration.ofSeconds(5))
          .build();

  private final AtomicReference<@Nullable ToolCall> lastCall = new AtomicReference<>();

  private McpServer server;

  @BeforeAll
  void start() throws IOException {
    server = McpServer.builder("mcp-test").served(() -> served(tools())).start();
  }

  @AfterAll
  void stop() {
    server.close();
  }

  // A supplier can itself join a failed future. Expose its exception unchanged to the caller.
  @Test
  void propagatesTheSuppliersCompletionException() {
    var failure = new CompletionException(new IOException("unavailable"));
    var builder =
        McpServer.builder("mcp-test-failure")
            .served(() -> {
              throw failure;
            });

    assertSame(failure, assertThrows(CompletionException.class, builder::start));
  }

  // The supplier runs on the builder thread. If the caller leaves before it returns, nobody
  // receives the server to close it, so startup itself must release the server and its service.
  @Test
  void anInterruptedStartClosesTheServerWhenTheSupplierReturns() throws Exception {
    record Service(String name, String version, String instructions, CountDownLatch closed)
        implements Served {
      @Override
      public List<Tool> tools(Client client) {
        return List.of();
      }

      @Override
      public void close() {
        closed.countDown();
      }
    }

    var caller = Thread.currentThread();
    var service = new CompletableFuture<Served>();
    var closed = new CountDownLatch(1);
    var builder =
        McpServer.builder("mcp-test-interrupted")
            .served(() -> {
              caller.interrupt();
              return service.join();
            });

    try {
      IOException failure = assertThrows(IOException.class, builder::start);
      assertTrue(Thread.interrupted(), "start should preserve the caller's interrupt");
      assertInstanceOf(InterruptedException.class, failure.getCause());
    } finally {
      service.complete(new Service("test", "1", "", closed));
    }

    assertTrue(closed.await(5, TimeUnit.SECONDS), "the abandoned server never closed");
  }

  // The revision has no initialize handshake: a client of an older one is told, in the error
  // itself, the revision it would need. What initialize carried, the instructions among it, is
  // discovery's to say.
  @Test
  void anOlderClientsInitializeIsToldTheRevisionAndDiscoveryCarriesTheInstructions()
      throws Exception {
    Answer refused = post(server, "initialize", Map.of("protocolVersion", "2025-06-18"), null);

    assertEquals(400, refused.status());
    assertEquals(-32022L, refused.json("error", "code"));
    assertEquals(List.of(Mcp.REVISION), refused.json("error", "data", "supported"));
    assertEquals("2025-06-18", refused.json("error", "data", "requested"));

    Answer discovered = call(server, "server/discover", Map.of());

    assertEquals(200, discovered.status());
    assertEquals(List.of(Mcp.REVISION), discovered.json("result", "supportedVersions"));
    assertEquals("Answers tests.", discovered.json("result", "instructions"));
    assertEquals(
        Map.of("tools", Map.of("listChanged", false)),
        discovered.json("result", "capabilities"),
        "a server with no extension names none");
    assertEquals(
        Map.of("name", "test-server", "version", "1.2.3"),
        discovered.json("result", "_meta", Mcp.SERVER_INFO));
  }

  // The revision asks a server to list its tools in a fixed order, so that a client can keep the
  // list. A registry kept in a map would list them in the map's order, which is no order at all.
  @Test
  void toolsAreListedInTheOrderTheServerGaveThemEveryTime() throws Exception {
    List<String> expected = tools().stream().map(Tool::name).toList();

    for (int i = 0; i < 3; i++) {
      Answer listed = call(server, "tools/list", Map.of());

      List<String> names = new ArrayList<>();

      for (Object tool : (List<?>) listed.json("result", "tools")) {
        names.add((String) ((Map<?, ?>) tool).get("name"));
      }

      assertEquals(expected, names);
    }
  }

  // A tool says only the hints it was given: a hint that is not said is the protocol's default,
  // which for destructive and open world is true, so a server that said false for every hint it
  // left out would misstate its tools.
  @Test
  void aToolIsListedWithItsSchemasAndOnlyTheHintsItSays() throws Exception {
    Map<?, ?> listed = listedTool("read_value");

    assertEquals(Map.of("readOnlyHint", true, "openWorldHint", false), listed.get("annotations"));
    assertEquals(VALUE_SCHEMA, listed.get("outputSchema"));
    assertEquals(NO_ARGUMENTS, listed.get("inputSchema"));
  }

  // A handler is given the arguments and who calls; a structured result goes out as structured
  // content and as its JSON text, for a client that reads only text.
  @Test
  void aCallGetsItsArgumentsAndItsClientAndAnswersWithStructuredContent() throws Exception {
    Answer answer = call(server, "tools/call", Map.of("name", "echo", "arguments", Map.of("n", 7)));

    assertEquals(200, answer.status());

    ToolCall call = lastCall.get();

    assertEquals(Map.of("n", 7L), call.arguments());
    assertEquals("test-client", call.client().name());
    assertEquals("9.9", call.client().version());

    assertEquals(false, answer.json("result", "isError"));
    assertEquals(Map.of("echoed", Map.of("n", 7L)), answer.json("result", "structuredContent"));
    assertEquals(
        List.of(Map.of("type", "text", "text", "{\"echoed\":{\"n\":7}}")),
        answer.json("result", "content"));
  }

  // A picture is written as Base64 a piece at a time, and the pieces must join into the picture: a
  // picture whose length is no multiple of a piece ends in a piece of its own.
  @Test
  void aPictureIsSentWholeBesideItsText() throws Exception {
    Answer answer = call(server, "tools/call", Map.of("name", "picture"));

    List<?> content = (List<?>) answer.json("result", "content");

    assertEquals(Map.of("type", "text", "text", "a picture"), content.get(0));

    Map<?, ?> image = (Map<?, ?>) content.get(1);

    assertEquals("image/png", image.get("mimeType"));
    assertArrayEquals(PICTURE, Base64.getDecoder().decode((String) image.get("data")));
  }

  // A tool's failure is a result, which a model reads and can act on; a fault in the request is
  // the protocol's error. A handler that throws has failed as a tool, and its caller is answered.
  @Test
  void aFailureOfTheToolIsAResultAndAToolThereIsNotIsAnError() throws Exception {
    Answer failed = call(server, "tools/call", Map.of("name", "fails"));

    assertEquals(200, failed.status());
    assertEquals(true, failed.json("result", "isError"));
    assertEquals(
        List.of(Map.of("type", "text", "text", "no such value")), failed.json("result", "content"));

    Answer thrown = call(server, "tools/call", Map.of("name", "throws"));

    assertEquals(200, thrown.status());
    assertEquals(true, thrown.json("result", "isError"));
    assertEquals(
        List.of(Map.of("type", "text", "text", "The tool failed: broken")),
        thrown.json("result", "content"));

    Answer unknown = call(server, "tools/call", Map.of("name", "nothing"));

    assertEquals(400, unknown.status());
    assertEquals(-32602L, unknown.json("error", "code"));
    assertEquals("Unknown tool: nothing", unknown.json("error", "message"));
  }

  // A request may be so large, and hold so many values, and no more: a megabyte of empty objects
  // is twenty once it is read.
  @Test
  void aRequestLargerOrFullerThanARequestMayBeIsRefused() throws Exception {
    Answer large =
        call(
            server,
            "tools/call",
            Map.of(
                "name",
                "echo",
                "arguments",
                Map.of("text", "x".repeat(McpEndpoint.MAX_REQUEST_BYTES))));

    assertEquals(413, large.status());
    assertEquals(
        "Invalid request: its body is larger than " + McpEndpoint.MAX_REQUEST_BYTES + " bytes",
        large.json("error", "message"));

    List<Object> values = new ArrayList<>();

    for (int i = 0; i < McpEndpoint.MAX_REQUEST_VALUES; i++) {
      values.add(i);
    }

    Answer full =
        call(server, "tools/call", Map.of("name", "echo", "arguments", Map.of("values", values)));

    assertEquals(413, full.status());
    assertEquals(
        "Invalid request: it holds more than " + McpEndpoint.MAX_REQUEST_VALUES + " values",
        full.json("error", "message"));
  }

  // A server whose calls carry many things at once, as adding two hundred servers does, takes more
  // values than a request may hold by default, and still refuses one past its own limit.
  @Test
  void aServerMayTakeMoreValuesThanTheDefault() throws Exception {
    try (McpServer roomier =
        McpServer.builder("mcp-test-roomier")
            .served(() -> served(tools()))
            .maxValues(2 * McpEndpoint.MAX_REQUEST_VALUES)
            .start()) {

      List<Object> values = new ArrayList<>();

      for (int i = 0; i < McpEndpoint.MAX_REQUEST_VALUES; i++) {
        values.add(i);
      }

      Answer taken =
          call(
              roomier, "tools/call", Map.of("name", "echo", "arguments", Map.of("values", values)));

      assertEquals(200, taken.status());

      for (int i = 0; i < McpEndpoint.MAX_REQUEST_VALUES; i++) {
        values.add(i);
      }

      Answer full =
          call(
              roomier, "tools/call", Map.of("name", "echo", "arguments", Map.of("values", values)));

      assertEquals(413, full.status());
      assertEquals(
          "Invalid request: it holds more than " + 2 * McpEndpoint.MAX_REQUEST_VALUES + " values",
          full.json("error", "message"));
    }
  }

  // A server that drains as it stops answers the calls under way before its socket closes: an
  // application that denies a waiting call as it stops, such as a call that waits for a person,
  // has its denial reach the client, and not a connection cut under it. The call is let go only
  // once the server has stopped listening, so that its answer comes after the stop began. It fails
  // when a stop closes the calls' connections at once.
  @Test
  void aServerThatDrainsAnswersTheCallsUnderWayAsItStops() throws Exception {
    var entered = new CountDownLatch(1);
    var released = new CountDownLatch(1);
    Tool held =
        new Tool(
            "held",
            "Answers once the test lets it.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call -> {
              entered.countDown();
              try {
                released.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ToolResult.error("interrupted");
              }
              return ToolResult.text("answered");
            });

    McpServer stopping =
        McpServer.builder("mcp-test-drain")
            .served(() -> served(List.of(held)))
            .drain(Duration.ofSeconds(5))
            .start();
    int port = stopping.port();

    CompletableFuture<Answer> answer =
        CompletableFuture.supplyAsync(() -> {
          try {
            return call(stopping, "tools/call", Map.of("name", "held", "arguments", Map.of()));
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        });
    assertTrue(entered.await(10, TimeUnit.SECONDS), "the call did not come");

    Thread closing = new Thread(stopping::close, "mcp-test-close");
    closing.setDaemon(true);
    closing.start();
    awaitNotListening(port);
    released.countDown();

    Answer answered = answer.get(10, TimeUnit.SECONDS);
    assertEquals(200, answered.status());
    assertEquals(
        "answered",
        ((Map<?, ?>) ((List<?>) answered.json("result", "content")).get(0)).get("text"));
    closing.join(TimeUnit.SECONDS.toMillis(10));
    assertFalse(closing.isAlive(), "the server did not stop");
  }

  // A page from elsewhere whose name was made to resolve to this machine reaches the server from
  // the person's own browser. Its browser names the page's origin, and only a page of this
  // machine's may call.
  @Test
  void aRequestFromAPageOfElsewhereIsRefused() throws Exception {
    assertEquals(
        403, post(server, "server/discover", meta(Map.of()), "https://elsewhere.example").status());
    assertEquals(
        200, post(server, "server/discover", meta(Map.of()), "http://localhost:3000").status());
  }

  // The same page, from a browser that names no origin, still names its own host in the request:
  // a server on this machine answers only to the names of this machine, at its own port.
  @Test
  void aRequestThatNamesAnotherHostOrPortIsRefused() throws Exception {
    int port = server.port();

    for (String host :
        List.of(
            "elsewhere.example:" + port,
            "localhost.elsewhere.example:" + port,
            "localhost:" + (port + 1),
            "localhost",
            "127.0.0.2:" + port)) {
      String answer = raw(port, host);

      assertTrue(answer.startsWith("HTTP/1.1 400"), host + ": " + answer);
      assertTrue(answer.contains("the Host header must be"), host + ": " + answer);
    }

    assertTrue(raw(port, null).startsWith("HTTP/1.1 400"), "no Host at all");

    for (String host :
        List.of("localhost:" + port, "LocalHost:" + port, "127.0.0.1:" + port, "[::1]:" + port)) {
      String answer = raw(port, host);

      assertTrue(answer.startsWith("HTTP/1.1 200"), host + ": " + answer);
    }
  }

  // Whether a request needs a token is the server's choice. Where it wants one, a request without
  // it is told so and told nothing else; where it wants none, a request needs none.
  @Test
  void aServerThatWantsATokenAnswersOnlyARequestThatShowsIt() throws Exception {
    try (McpServer guarded =
        McpServer.builder("mcp-test-guarded")
            .served(() -> served(tools()))
            .token("the-token")
            .start()) {

      Answer without = post(guarded, "server/discover", meta(Map.of()), null);

      assertEquals(401, without.status());
      assertEquals("Bearer", without.headers().firstValue("WWW-Authenticate").orElse(null));
      assertEquals("{\"error\":\"unauthorized\"}", without.body());

      assertEquals(401, post(guarded, "server/discover", meta(Map.of()), null, "other").status());
      assertEquals(
          200, post(guarded, "server/discover", meta(Map.of()), null, "the-token").status());
    }

    assertEquals(200, post(server, "server/discover", meta(Map.of()), null).status());
  }

  // ---- the server's tools

  private static final Map<String, Object> VALUE_SCHEMA =
      Map.of("type", "object", "properties", Map.of("value", Map.of("type", "number")));

  /** A picture of more than one piece, that ends in a piece shorter than the rest. */
  private static final byte[] PICTURE = new byte[10_000];

  static {
    for (int i = 0; i < PICTURE.length; i++) {
      PICTURE[i] = (byte) (i * 31);
    }
  }

  private List<Tool> tools() {
    return List.of(
        new Tool(
            "zeta",
            "Listed first, whatever its name.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call -> ToolResult.text("zeta")),
        new Tool(
                "read_value",
                "Reads a value.",
                NO_ARGUMENTS,
                Tool.Hints.NONE.withReadOnly(true).withOpenWorld(false),
                call -> ToolResult.structured(Map.of("value", 1)))
            .withOutputSchema(VALUE_SCHEMA),
        new Tool(
            "echo",
            "Answers with its arguments.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call -> {
              lastCall.set(call);

              return ToolResult.structured(Map.of("echoed", call.arguments()));
            }),
        new Tool(
            "picture",
            "Answers with a picture.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call ->
                new ToolResult(
                    List.of(Content.text("a picture"), Content.png(Picture.of(PICTURE))),
                    null,
                    false)),
        new Tool(
            "fails",
            "Fails.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call -> ToolResult.error("no such value")),
        new Tool(
            "throws",
            "Throws.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call -> {
              throw new IllegalStateException("broken");
            }),
        new Tool(
            "alpha",
            "Listed last, whatever its name.",
            NO_ARGUMENTS,
            Tool.Hints.NONE,
            call -> ToolResult.text("alpha")));
  }

  private static Served served(List<Tool> tools) {
    return Served.of("test-server", "1.2.3", "Answers tests.", tools);
  }

  // ---- a client

  /** An answer: its status, its headers, its body, and the body as JSON. */
  private record Answer(int status, HttpHeaders headers, String body) {

    @Nullable Object json(String... path) throws JsonException {
      Object at = Json.parse(body);

      for (String key : path) {
        at = ((Map<?, ?>) at).get(key);
      }

      return at;
    }
  }

  private Map<?, ?> listedTool(String name) throws Exception {
    for (Object tool : (List<?>) call(server, "tools/list", Map.of()).json("result", "tools")) {
      if (name.equals(((Map<?, ?>) tool).get("name"))) {
        return (Map<?, ?>) tool;
      }
    }

    throw new AssertionError(name + " is not listed");
  }

  /** A request as the revision says it is made, from a client that names itself. */
  private Answer call(McpServer to, String method, Map<String, Object> params) throws Exception {
    return post(to, method, meta(params), null);
  }

  /** The params of a request, with the {@code _meta} the revision asks of every request. */
  private static Map<String, Object> meta(Map<String, Object> params) {
    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put(Mcp.PROTOCOL_VERSION, Mcp.REVISION);
    meta.put(Mcp.CLIENT_CAPABILITIES, Map.of());
    meta.put(Mcp.CLIENT_INFO, Map.of("name", "test-client", "version", "9.9"));

    Map<String, Object> withMeta = new LinkedHashMap<>(params);
    withMeta.put(Mcp.META, meta);

    return withMeta;
  }

  private Answer post(
      McpServer to, String method, Map<String, Object> params, @Nullable String origin)
      throws Exception {
    return post(to, method, params, origin, null);
  }

  private Answer post(
      McpServer to,
      String method,
      Map<String, Object> params,
      @Nullable String origin,
      @Nullable String token)
      throws Exception {

    Map<String, Object> message = new LinkedHashMap<>();
    message.put("jsonrpc", "2.0");
    message.put("id", 1);
    message.put("method", method);
    message.put("params", params);

    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + to.port() + McpServer.PATH))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .header(Mcp.PROTOCOL_VERSION_HEADER, Mcp.REVISION)
            .header(Mcp.METHOD_HEADER, method)
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(message)));

    if (params.get("name") instanceof String name) {
      request.header(Mcp.NAME_HEADER, name);
    }

    if (origin != null) {
      request.header("Origin", origin);
    }

    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }

    HttpResponse<String> response =
        http.send(request.build(), HttpResponse.BodyHandlers.ofString());

    return new Answer(response.statusCode(), response.headers(), response.body());
  }

  /** Waits, a bounded while, until nothing listens on {@code port}. */
  private static void awaitNotListening(int port) throws IOException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < until) {
      try (var probe = new Socket(InetAddress.getLoopbackAddress(), port)) {
        // Still listening.
      } catch (ConnectException e) {
        return;
      }
    }
    throw new AssertionError("port " + port + " is listened on still");
  }

  /**
   * Asks for discovery through a socket, with a {@code Host} header of the test's choosing, or
   * none: the JDK's client writes its own.
   *
   * @return the whole answer, as text.
   */
  private static String raw(int port, @Nullable String host) throws IOException {
    byte[] body =
        Json.write(
                Map.of(
                    "jsonrpc",
                    "2.0",
                    "id",
                    1,
                    "method",
                    "server/discover",
                    "params",
                    meta(Map.of())))
            .getBytes(StandardCharsets.UTF_8);

    String head =
        "POST /mcp HTTP/1.1\r\n"
            + (host != null ? "Host: " + host + "\r\n" : "")
            + "Content-Type: application/json\r\n"
            + "MCP-Protocol-Version: "
            + Mcp.REVISION
            + "\r\nMcp-Method: server/discover\r\nContent-Length: "
            + body.length
            + "\r\nConnection: close\r\n\r\n";

    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(10_000);

      OutputStream out = socket.getOutputStream();
      out.write(head.getBytes(StandardCharsets.US_ASCII));
      out.write(body);
      out.flush();

      InputStream in = socket.getInputStream();

      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
