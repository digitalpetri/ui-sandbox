package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.McpEndpoint;
import com.digitalpetri.swingagent.testing.McpClient;
import com.digitalpetri.swingagent.testing.McpException;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The endpoint against the stateless revision of MCP, 2026-07-28: what it answers a request that is
 * as the revision says, and what it answers one that is not. The server is in this JVM, which shows
 * no window.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class McpEndpointTest {

  private static final String TOKEN = "endpoint-test-token";
  private static final String REVISION = "2026-07-28";

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final List<String> VERSION = List.of("MCP-Protocol-Version", REVISION);

  private AgentServer server;
  private McpClient client;

  @BeforeAll
  void startServer() throws Exception {
    server = AgentServer.open(new AgentConfig("127.0.0.1", 0, TOKEN), new SwingDriver(), "1.2.3");
    client = client(TOKEN);
  }

  @AfterAll
  void stopServer() {
    server.close();
  }

  // The stateless revision of MCP: server/discover, and an answer no client may keep or share.
  @Test
  void saysWhatItIsWhenAsked() {
    JsonNode discovered = client.discover();

    assertEquals("complete", discovered.get("resultType").asText());
    assertEquals(List.of(REVISION), texts(discovered.get("supportedVersions")));
    assertEquals(
        "{\"tools\":{\"listChanged\":false},"
            + "\"extensions\":{\"com.digitalpetri.swingagent/audience\":{}}}",
        discovered.get("capabilities").toString());
    assertTrue(
        discovered.get("instructions").asText().startsWith("Inspects and drives the Swing UI"));

    JsonNode info = discovered.at("/_meta/io.modelcontextprotocol~1serverInfo");

    assertEquals("{\"name\":\"swing-agent\",\"version\":\"1.2.3\"}", info.toString());

    // How long a client may keep the answer, and whether it may share it: not at all, and with
    // nobody.
    assertEquals(0, discovered.get("ttlMs").asInt());
    assertEquals("private", discovered.get("cacheScope").asText());
  }

  // The revision: one page, and a cursor this server never gave out is refused.
  @Test
  void listsItsToolsInOnePage() {
    JsonNode listed = client.request("tools/list", JSON.createObjectNode());

    assertEquals("complete", listed.get("resultType").asText());
    assertEquals(7, listed.get("tools").size());
    assertFalse(listed.has("nextCursor"), "there is no second page");
    assertEquals(0, listed.get("ttlMs").asInt());
    assertEquals("private", listed.get("cacheScope").asText());

    for (JsonNode tool : listed.get("tools")) {
      assertEquals(
          List.of("name", "description", "inputSchema", "annotations"),
          names(tool),
          tool.toString());
      assertEquals("object", tool.at("/inputSchema/type").asText());
      assertFalse(
          tool.at("/annotations/openWorldHint").asBoolean(),
          "the tools reach nothing but this JVM");
    }

    // No cursor was ever given out, so any cursor is one this server did not give.
    McpException refused =
        refusal(() -> client.request("tools/list", JSON.createObjectNode().put("cursor", "next")));

    assertEquals(400, refused.status());
    assertEquals(-32602, refused.code());
  }

  // The revision: a tool's result is its content and isError, a failure included.
  @Test
  void aToolsResultIsItsTextAndWhetherItFailed() {
    JsonNode result = client.callTool("observe", Map.of()).result();

    assertEquals(List.of("resultType", "content", "isError", "_meta"), names(result));
    assertEquals("complete", result.get("resultType").asText());
    assertFalse(result.get("isError").asBoolean());
    assertEquals(1, result.get("content").size());
    assertEquals("text", result.at("/content/0/type").asText());
    assertEquals("{\"windows\":[],\"nodeCount\":0}", result.at("/content/0/text").asText());
    assertEquals(
        "swing-agent", result.at("/_meta/io.modelcontextprotocol~1serverInfo/name").asText());

    // A tool that fails is a result too, with the agent's error in its text.
    McpClient.ToolResult failed = client.callTool("describe", Map.of("ref", "c999"));

    assertTrue(failed.isError());
    assertTrue(failed.text().startsWith("{\"error\":{\"code\":\"stale_ref\""), failed.text());
  }

  // Arguments that break the schema are the tool's failure in the agent's own shape, not a protocol
  // error.
  @Test
  void argumentsThatBreakTheSchemaAreAFailureOfTheToolInTheAgentsOwnShape() throws Exception {
    McpClient.ToolResult refused =
        client.callTool("locate", Map.of("query", Map.of("role", "x"), "limit", 501));

    assertTrue(refused.isError());
    assertEquals(
        "{\"error\":{\"code\":\"invalid_argument\",\"message\":\"limit must be at most 500, and is"
            + " 501\"}}",
        refused.text());

    assertEquals(
        "query is required",
        JSON.readTree(client.callTool("locate", Map.of()).text()).at("/error/message").asText());
  }

  // JSON-RPC: a request that is wrong in itself is a protocol error with the code the specification
  // gives.
  @Test
  void aFaultInTheRequestItselfIsAProtocolError() {
    McpException unknownTool = refusal(() -> client.callTool("explode", Map.of()));

    assertEquals(400, unknownTool.status());
    assertEquals(-32602, unknownTool.code());
    assertTrue(
        unknownTool.getMessage().contains("Unknown tool: explode"), unknownTool.getMessage());

    ObjectNode params = JSON.createObjectNode().put("name", "observe");
    params.set("arguments", JSON.createArrayNode());

    assertEquals(-32602, refusal(() -> client.request("tools/call", params)).code());
    assertEquals(
        -32602, refusal(() -> client.request("tools/call", JSON.createObjectNode())).code());
  }

  // JSON-RPC: a method the server does not have is -32601.
  @Test
  void aMethodItDoesNotHaveIsNotFound() {
    for (String method :
        List.of("resources/list", "prompts/list", "ping", "logging/setLevel", "no/such")) {
      McpException refused = refusal(() -> client.request(method, JSON.createObjectNode()));

      assertEquals(404, refused.status(), method);
      assertEquals(-32601, refused.code(), method);
    }
  }

  // JSON-RPC: an id comes back exactly as sent, a string as a string and a number as that number.
  @Test
  void anIdComesBackAsItWasSent() throws Exception {
    for (String id :
        List.of("7", "\"seven\"", "\"\"", "0", "-3", "123456789012345678901234567890")) {
      HttpResponse<String> response = client.send(discover(id), headers("server/discover"));

      assertEquals(200, response.statusCode(), id);
      assertEquals(id, JSON.readTree(response.body()).get("id").toString(), response.body());
    }
  }

  // JSON-RPC: what is not JSON is -32700.
  @Test
  void whatIsNotJsonIsAParseError() throws Exception {
    for (String body :
        List.of("", "not json", "{", "{\"jsonrpc\":\"2.0\",}", "{\"a\":1,\"a\":2}", "﻿{}")) {
      HttpResponse<String> response = client.send(body, headers("server/discover"));

      assertEquals(400, response.statusCode(), body);
      assertEquals(-32700, code(response), body);
      assertFalse(JSON.readTree(response.body()).has("id"), "no id could be read");
    }

    // Deeper than any request goes, and deep enough to run a reader that follows it out of stack.
    HttpResponse<String> deep = client.send("[".repeat(200_000), headers("server/discover"));

    assertEquals(400, deep.statusCode());
    assertEquals(-32700, code(deep));
  }

  // JSON-RPC and the revision: a batch, a response, an id that is no id are each an invalid
  // request.
  @Test
  void whatIsJsonAndNoRequestIsAnInvalidRequest() throws Exception {
    List<String> bodies =
        List.of(
            "{}",
            "[]",
            "1",
            "\"tools/list\"",
            // A batch, which the revision does not have.
            "[" + discover("1") + "]",
            "{\"jsonrpc\":\"1.0\",\"id\":1,\"method\":\"tools/list\"}",
            "{\"id\":1,\"method\":\"tools/list\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":7}",
            // A response, which a client must not send.
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}",
            // Ids that are no id.
            "{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"tools/list\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1.5,\"method\":\"tools/list\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":[1],\"method\":\"tools/list\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":true,\"method\":\"tools/list\"}");

    for (String body : bodies) {
      HttpResponse<String> response = client.send(body, headers("tools/list"));

      assertEquals(400, response.statusCode(), body);
      assertEquals(-32600, code(response), body);
    }
  }

  // JSON-RPC: a notification has no id and gets no answer.
  @Test
  void aNotificationIsTakenAndNotAnswered() {
    HttpResponse<String> response =
        client.send(
            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{}}",
            headers("notifications/cancelled"));

    assertEquals(202, response.statusCode());
    assertEquals("", response.body());
  }

  // A client of an older revision has no way on from an error, so the error must say which revision
  // is spoken.
  @Test
  void aRequestOfAnOlderRevisionIsToldWhichRevisionIsSpoken() throws Exception {
    // What a client of an older revision opens with. It has no way on from an error, so the error
    // has to
    // say what it would take.
    String initialize =
        "{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":"
            + "\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"old\",\"version\":\"1\"}}}";

    for (List<String> headers :
        List.of(List.<String>of(), List.of("MCP-Protocol-Version", "2025-11-25"))) {
      HttpResponse<String> response = client.send(initialize, headers);
      JsonNode error = JSON.readTree(response.body()).get("error");

      assertEquals(400, response.statusCode());
      assertEquals(-32022, error.get("code").asInt());
      assertEquals(List.of(REVISION), texts(error.at("/data/supported")));
      assertEquals("2025-11-25", error.at("/data/requested").asText());
      assertTrue(error.get("message").asText().contains(REVISION), error.toString());
      assertEquals(0, JSON.readTree(response.body()).get("id").asInt());
    }

    // Any other request that says it is of another revision, older or newer.
    for (String other : List.of("2025-11-25", "2025-06-18", "2024-11-05", "2027-01-01", "latest")) {
      HttpResponse<String> response =
          client.send(
              discover("1").replace(REVISION, other),
              List.of("MCP-Protocol-Version", other, "Mcp-Method", "server/discover"));

      assertEquals(400, response.statusCode(), other);
      assertEquals(-32022, code(response), other);
      assertEquals(other, JSON.readTree(response.body()).at("/error/data/requested").asText());
    }

    // And what an older revision's client sends once it thinks it has a session: its session's id,
    // which the
    // revision says to take no notice of.
    List<String> withSession = new ArrayList<>(headers("server/discover"));
    withSession.addAll(List.of("Mcp-Session-Id", "abc", "Last-Event-ID", "9"));

    assertEquals(200, client.send(discover("1"), withSession).statusCode());
  }

  // The revision: a request says its revision in its headers and in its body.
  @Test
  void aRequestMustSayItsRevisionInItsHeadersAndInItsBody() throws Exception {
    // No version header at all.
    HttpResponse<String> noHeader =
        client.send(discover("1"), List.of("Mcp-Method", "server/discover"));

    assertEquals(400, noHeader.statusCode());
    assertEquals(-32020, code(noHeader));

    // The header and the body disagree.
    HttpResponse<String> disagree =
        client.send(discover("1").replace(REVISION, "2025-11-25"), headers("server/discover"));

    assertEquals(400, disagree.statusCode());
    assertEquals(-32020, code(disagree));

    // The body does not say, or says only half of what it must.
    List<String> incomplete =
        List.of(
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{}}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{\"_meta\":{}}}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{\"_meta\":"
                + "{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\"}}}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{\"_meta\":"
                + "{\"io.modelcontextprotocol/clientCapabilities\":{}}}}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":[]}");

    for (String body : incomplete) {
      HttpResponse<String> response = client.send(body, headers("server/discover"));

      assertEquals(400, response.statusCode(), body);
      assertEquals(-32602, code(response), body);
      assertEquals(1, JSON.readTree(response.body()).get("id").asInt());
    }
  }

  // The revision: headers that repeat the body must agree with it, or a proxy and the server read
  // two requests.
  @Test
  void theHeadersThatRepeatTheBodyMustAgreeWithIt() throws Exception {
    // The method.
    for (List<String> headers : List.of(VERSION, withVersion("Mcp-Method", "tools/list"))) {
      HttpResponse<String> response = client.send(discover("1"), headers);

      assertEquals(400, response.statusCode(), headers.toString());
      assertEquals(-32020, code(response), headers.toString());
    }

    // A tool's name.
    String call = client.body(1, "tools/call", JSON.createObjectNode().put("name", "observe"));

    for (List<String> headers :
        List.of(
            headers("tools/call"),
            withVersion("Mcp-Method", "tools/call", "Mcp-Name", "perform"))) {
      HttpResponse<String> response = client.send(call, headers);

      assertEquals(400, response.statusCode(), headers.toString());
      assertEquals(-32020, code(response), headers.toString());
    }

    // The name as it is, and in the form the revision gives for a name a header can't carry.
    for (String name : List.of("observe", "=?base64?b2JzZXJ2ZQ==?=")) {
      HttpResponse<String> response =
          client.send(call, withVersion("Mcp-Method", "tools/call", "Mcp-Name", name));

      assertEquals(200, response.statusCode(), name + ": " + response.body());
    }
  }

  // The revision: a request to listen is acknowledged and ended where there is nothing to listen
  // for.
  @Test
  void listeningForChangesIsAcknowledgedWithNothingToListenForAndEnded() throws Exception {
    ObjectNode params = JSON.createObjectNode();
    params.set("notifications", JSON.createObjectNode().put("toolsListChanged", true));

    HttpResponse<String> response =
        client.send(
            client.body(41, "subscriptions/listen", params), headers("subscriptions/listen"));

    assertEquals(200, response.statusCode());
    assertEquals("text/event-stream", response.headers().firstValue("Content-Type").orElse(""));

    List<JsonNode> messages = McpClient.messages(response);

    assertEquals(2, messages.size(), response.body());

    // First, which of the kinds asked for will be sent: none. The tools here never change.
    assertEquals(
        "notifications/subscriptions/acknowledged", messages.get(0).get("method").asText());
    assertEquals("{}", messages.get(0).at("/params/notifications").toString());
    assertEquals(
        41, messages.get(0).at("/params/_meta/io.modelcontextprotocol~1subscriptionId").asInt());

    // Then the response, which ends the subscription. The stream is over: the whole answer was
    // read.
    assertEquals(41, messages.get(1).get("id").asInt());
    assertEquals("complete", messages.get(1).at("/result/resultType").asText());
    assertEquals(
        41, messages.get(1).at("/result/_meta/io.modelcontextprotocol~1subscriptionId").asInt());

    assertEquals(
        -32602,
        refusal(() -> client.request("subscriptions/listen", JSON.createObjectNode())).code());
  }

  // Without the token nothing of a request is looked at, so nothing about the endpoint can be
  // learned from its answers.
  @Test
  void aTokenIsAskedForBeforeAnythingElseIsLookedAt() throws Exception {
    McpClient stranger = client(null);
    McpClient mistaken = client("not-the-token");

    // Whatever is wrong with a request, one without the token learns only that it has none.
    List<HttpResponse<String>> answers = new ArrayList<>();

    for (McpClient unauthorized : List.of(stranger, mistaken)) {
      answers.add(unauthorized.send(discover("1"), headers("server/discover")));
      answers.add(unauthorized.send("not json", List.of()));
      answers.add(unauthorized.send("{}", List.of("MCP-Protocol-Version", "1999-01-01")));
      answers.add(unauthorized.send(discover("1"), List.of("Origin", "https://elsewhere.example")));
    }

    for (HttpResponse<String> answer : answers) {
      assertEquals(401, answer.statusCode());
      assertEquals("{\"error\":\"unauthorized\"}", answer.body());
      assertEquals("Bearer", answer.headers().firstValue("WWW-Authenticate").orElse(""));
    }

    // The same for a body larger than a request may be, of which not a byte is sent: it is the
    // token that is
    // asked for, not the length, and the answer waits for no body.
    for (String authorization : List.of("", "Authorization: Bearer not-the-token\r\n")) {
      Wire.Answer answer = Wire.sendHeadOnly(server.port(), tooLarge(authorization));

      assertEquals(401, answer.status(), authorization);
      assertEquals("{\"error\":\"unauthorized\"}", answer.body(), authorization);
      assertEquals("Bearer", answer.headers().get("www-authenticate"), authorization);
    }

    // The same for a path that is not the endpoint and for a method the endpoint does not take.
    for (String request :
        List.of(
            "GET /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
            "DELETE /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
            "POST /elsewhere HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Length: 0\r\n\r\n",
            "GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")) {

      Wire.Answer answer = Wire.send(server.port(), request);

      assertEquals(401, answer.status(), request);
      assertEquals("{\"error\":\"unauthorized\"}", answer.body(), request);
    }

    // A HEAD is answered with the status alone, as a HEAD is.
    Wire.Answer head =
        Wire.send(server.port(), "HEAD /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");

    assertEquals(401, head.status());
    assertEquals("", head.body());
  }

  // The revision: the endpoint takes a POST to its own path, and a token does not open any other.
  @Test
  void withTheTokenOnlyAPostToTheEndpointIsTaken() throws Exception {
    String authorized = "Host: x\r\nConnection: close\r\nAuthorization: Bearer " + TOKEN + "\r\n";

    // The stream an older revision opened with a GET, and the session it ended with a DELETE.
    for (String method : List.of("GET", "DELETE", "PUT", "HEAD", "OPTIONS")) {
      Wire.Answer answer =
          Wire.send(server.port(), method + " /mcp HTTP/1.1\r\n" + authorized + "\r\n");

      assertEquals(405, answer.status(), method);
      assertEquals("POST", answer.headers().get("allow"), method);
      assertEquals("", answer.body(), method);
    }

    for (String path : List.of("/", "/mcp/", "/mcp/x", "/MCP", "/sse", "/elsewhere")) {
      Wire.Answer answer =
          Wire.send(
              server.port(),
              "POST " + path + " HTTP/1.1\r\n" + authorized + "Content-Length: 0\r\n\r\n");

      assertEquals(404, answer.status(), path);
      assertEquals("", answer.body(), path);
    }

    // A query is no part of the path.
    assertEquals(
        400,
        Wire.send(
                server.port(),
                "POST /mcp?x=1 HTTP/1.1\r\n" + authorized + "Content-Length: 0\r\n\r\n")
            .status());
  }

  // A page a person has open could call a server on loopback: an origin that is not this machine is
  // refused.
  @Test
  void aPageFromAnotherMachineMayNotCallEvenWithTheToken() {
    for (String origin :
        List.of(
            "https://elsewhere.example",
            "http://192.168.1.10:7800",
            "null",
            "http://localhost.example")) {
      List<String> headers = new ArrayList<>(headers("server/discover"));
      headers.addAll(List.of("Origin", origin));

      HttpResponse<String> response = client.send(discover("1"), headers);

      assertEquals(403, response.statusCode(), origin);
      assertEquals("", response.body(), origin);
    }

    for (String origin :
        List.of("http://localhost:3000", "http://127.0.0.1:6274", "http://[::1]:8080")) {
      List<String> headers = new ArrayList<>(headers("server/discover"));
      headers.addAll(List.of("Origin", origin));

      assertEquals(200, client.send(discover("1"), headers).statusCode(), origin);
    }
  }

  // A body over the bound is refused from its head, before any of it is held.
  @Test
  void aBodyLargerThanARequestMayBeIsRefusedUnread() throws Exception {
    // A request that says how long it is has said enough: the answer comes with not a byte of the
    // body sent.
    Wire.Answer announced =
        Wire.sendHeadOnly(server.port(), tooLarge("Authorization: Bearer " + TOKEN + "\r\n"));

    assertEquals(413, announced.status());
    assertEquals(-32600, JSON.readTree(announced.body()).path("error").path("code").asInt());

    // The same when the request does not say how long it is, and so has to be read to be measured.
    String chunk = "x".repeat(65_536);
    StringBuilder chunked =
        new StringBuilder(
            "POST /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\nAuthorization: "
                + "Bearer "
                + TOKEN
                + "\r\nTransfer-Encoding: chunked\r\n\r\n");

    // One chunk more than a request may be. Past the limit by less than the JDK's server will read
    // on by
    // itself, so the whole of it is taken and the connection is not closed on a client that is
    // still sending.
    for (int i = 0; i < McpEndpoint.MAX_REQUEST_BYTES / chunk.length() + 1; i++) {
      chunked.append("10000\r\n").append(chunk).append("\r\n");
    }

    chunked.append("0\r\n\r\n");

    assertEquals(413, Wire.send(server.port(), chunked.toString()).status());

    // And one just inside the limit is read, and found to be no request.
    String inside = "{\"pad\":\"" + "x".repeat(McpEndpoint.MAX_REQUEST_BYTES - 100) + "\"}";

    assertEquals(-32600, code(client.send(inside, headers("server/discover"))));
  }

  // A megabyte of empty objects read as 20 MB of values; eight at once ended an application in a 96
  // MB heap.
  @Test
  void aRequestThatHoldsMoreValuesThanARealCallIsRefusedBeforeItIsHeld() throws Exception {
    // A request of a megabyte of empty objects, which read as twenty megabytes of values. It is
    // longer than a request may be, and is refused for that.
    String megabyte = padded("{}", 349_001);

    assertTrue(
        megabyte.length() > 1_000_000 && megabyte.length() < 1_100_000,
        megabyte.length() + " bytes");

    HttpResponse<String> tooLong = client.send(megabyte, headers("server/discover"));

    assertEquals(413, tooLong.statusCode());
    assertEquals(-32600, code(tooLong));

    // A request that is short enough and holds too much is refused for that, at the value that is
    // one too
    // many. The request holds a few values itself, the padding is one, and what the padding holds
    // is the rest.
    int room = McpEndpoint.MAX_REQUEST_VALUES - values(JSON.readTree(discover("1"))) - 1;

    for (String value : List.of("{}", "[]", "0", "\"\"", "null")) {
      HttpResponse<String> full = client.send(padded(value, room), headers("server/discover"));

      assertEquals(200, full.statusCode(), value + ": " + full.body());

      HttpResponse<String> tooMuch =
          client.send(padded(value, room + 1), headers("server/discover"));

      assertEquals(413, tooMuch.statusCode(), value);
      assertEquals(-32600, code(tooMuch), value);
      assertEquals(
          "Invalid request: it holds more than 1000 values",
          JSON.readTree(tooMuch.body()).at("/error/message").asText());
    }
  }

  /**
   * How many values a JSON text holds: every object, array, string, number, true, false and null in
   * it.
   */
  private static int values(JsonNode node) {
    int values = 1;

    for (JsonNode inside : node) {
      values += values(inside);
    }

    return values;
  }

  /**
   * A request to discover the server, whose params hold an array of so many of one value besides.
   */
  private String padded(String value, int count) {
    String request = discover("1");
    String padding = "\"pad\":[" + (value + ",").repeat(count - 1) + value + "],";

    return request.replaceFirst(
        "\"params\":\\{", "\"params\":{" + java.util.regex.Matcher.quoteReplacement(padding));
  }

  // A chunk that says it is ffffffff bytes long was answered 500, and the connection could not go
  // on.
  @Test
  void aBodyInChunksThatAreNoChunksIsTheRequestsFaultAndItsConnectionIsLetGo() throws Exception {
    String head =
        "POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer "
            + TOKEN
            + "\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n";

    // A chunk that says it is longer than a chunk can be: older JDKs (such as 17.0.20 and 25.0.3)
    // overflow int in ChunkedInputStream and throw a RuntimeException, which McpEndpoint refuses
    // with HTTP 400 and JSON-RPC -32600 rather than 500; newer JDKs (17.0.21+, 25.0.5+) detect the
    // overflow as an IOException and drop the connection (status 0), matching EndpointIT's
    // cross-Java contract.
    for (String size : List.of("ffffffff", "80000000", "fffffffe")) {
      long sent = System.nanoTime();

      Wire.Answer answer = Wire.send(server.port(), head + size + "\r\nabc\r\n0\r\n\r\n");

      long heldMs = (System.nanoTime() - sent) / 1_000_000;

      assertTrue(answer.status() == 0 || answer.status() == 400, size + ": " + answer.everything());
      if (answer.status() == 400) {
        assertEquals(-32600, JSON.readTree(answer.body()).path("error").path("code").asInt(), size);
      }

      // And the connection is closed. It used to be left open for good, with nobody at either end
      // of it.
      assertTrue(heldMs < 5000, size + ": the connection was still open after " + heldMs + " ms");
    }

    // Chunks that are wrong in the ways the JDK's server knows of are not answered: the connection
    // is closed.
    for (String body :
        List.of(
            "zz\r\nabc\r\n0\r\n\r\n",
            "-5\r\nhello\r\n0\r\n\r\n",
            "5\r\nhelloXX0\r\n\r\n",
            "5\r\nhel")) {
      Wire.Answer answer = Wire.sendHeadOnly(server.port(), head + body);

      assertTrue(answer.status() == 0 || answer.status() == 400, body + ": " + answer.everything());
    }

    // No thread is left with any of them, and the server goes on serving.
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

    while (server.busy() > 0 && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }

    assertEquals(0, server.busy());
    assertEquals("complete", client.discover().get("resultType").asText());
  }

  // The JDK's server warns, in the application's logging, of a HEAD answered with a body.
  @Test
  void aHeadIsAnsweredWithNoBodySoThatTheJdksServerHasNothingToWarnOf() throws Exception {
    // The JDK's server answers a HEAD without a body whatever it is given, and says so in a warning
    // if it
    // was given one. In an application that warning lands in the application's own logging.
    java.util.logging.Logger servers = java.util.logging.Logger.getLogger("com.sun.net.httpserver");
    List<String> warnings = new java.util.concurrent.CopyOnWriteArrayList<>();

    java.util.logging.Handler listening =
        new java.util.logging.Handler() {
          @Override
          public void publish(java.util.logging.LogRecord record) {
            if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
              warnings.add(record.getMessage());
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };

    servers.addHandler(listening);

    try {
      String authorized = "Host: x\r\nConnection: close\r\nAuthorization: Bearer " + TOKEN + "\r\n";

      // Refused for want of the token, for its method, and for its path: each an answer that has a
      // body
      // when it is not a HEAD that asks.
      Wire.Answer noToken =
          Wire.send(server.port(), "HEAD /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");
      Wire.Answer noPost = Wire.send(server.port(), "HEAD /mcp HTTP/1.1\r\n" + authorized + "\r\n");
      Wire.Answer noPath =
          Wire.send(server.port(), "HEAD /elsewhere HTTP/1.1\r\n" + authorized + "\r\n");

      assertEquals(
          List.of(401, 405, 404), List.of(noToken.status(), noPost.status(), noPath.status()));
      assertEquals(List.of("", "", ""), List.of(noToken.body(), noPost.body(), noPath.body()));

      assertEquals(List.of(), warnings);
    } finally {
      servers.removeHandler(listening);
    }
  }

  // Whether a browser's page may call is decided by its Origin, which a page can't forge.
  @Test
  void whoMayCallIsDecidedByWhereAPageCameFrom() {
    assertTrue(McpEndpoint.isOriginAllowed(null), "a client that is no browser names no origin");
    assertTrue(McpEndpoint.isOriginAllowed("http://localhost"));
    assertTrue(McpEndpoint.isOriginAllowed("https://LOCALHOST:8443"));
    assertTrue(McpEndpoint.isOriginAllowed("http://127.0.0.1:7800"));
    assertTrue(McpEndpoint.isOriginAllowed("http://127.1.2.3"));
    assertTrue(McpEndpoint.isOriginAllowed("http://[::1]:7800"));

    assertFalse(McpEndpoint.isOriginAllowed(""));
    assertFalse(McpEndpoint.isOriginAllowed("null"));
    assertFalse(McpEndpoint.isOriginAllowed("localhost"));
    assertFalse(McpEndpoint.isOriginAllowed("http://localhost.example"));
    assertFalse(McpEndpoint.isOriginAllowed("http://example.localhost.example"));
    assertFalse(McpEndpoint.isOriginAllowed("http://127.0.0.1.example"));
    assertFalse(McpEndpoint.isOriginAllowed("http://10.0.0.1"));
    assertFalse(McpEndpoint.isOriginAllowed("not a url"));
  }

  /**
   * The head of a request to the endpoint that announces a body one byte larger than a request may
   * be.
   */
  private static String tooLarge(String authorization) {
    return "POST /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n"
        + authorization
        + "Content-Type: application/json\r\nContent-Length: "
        + (McpEndpoint.MAX_REQUEST_BYTES + 1)
        + "\r\n\r\n";
  }

  private McpClient client(String token) {
    return new McpClient(
        URI.create("http://127.0.0.1:" + server.port() + "/mcp"),
        token,
        Duration.ofSeconds(20),
        "test",
        "0");
  }

  /** A {@code server/discover} request as the revision has it, with an id given as JSON text. */
  private String discover(String id) {
    return client
        .body(0, "server/discover", JSON.createObjectNode())
        .replaceFirst("\"id\":0", "\"id\":" + id);
  }

  /** The headers the revision requires with a request for a method. */
  private static List<String> headers(String method) {
    return withVersion("Mcp-Method", method);
  }

  private static List<String> withVersion(String... more) {
    List<String> headers = new ArrayList<>(VERSION);
    headers.addAll(List.of(more));

    return headers;
  }

  private static int code(HttpResponse<String> response) throws Exception {
    return JSON.readTree(response.body()).at("/error/code").asInt();
  }

  private static McpException refusal(Runnable request) {
    try {
      request.run();
    } catch (McpException refused) {
      assertNull(refused.getCause(), "the server answered: " + refused);

      return refused;
    }

    throw new AssertionError("the request was not refused");
  }

  private static List<String> names(JsonNode object) {
    List<String> names = new ArrayList<>();

    object.fieldNames().forEachRemaining(names::add);

    return names;
  }

  private static List<String> texts(JsonNode array) {
    List<String> texts = new ArrayList<>();

    array.forEach(element -> texts.add(element.asText()));

    return texts;
  }
}
