package com.digitalpetri.swingagent.testing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/**
 * A small MCP client for the protocol's stateless revision, 2026-07-28, over Streamable HTTP.
 *
 * <p>It is made of the JDK's HTTP client and a JSON library, and of no MCP library. There is no
 * handshake and no session to keep: every request says which revision it speaks, in its {@code
 * _meta} and in its headers, and stands by itself. So a client is nothing but where to send a
 * request and what to send with each one, and it needs no closing.
 *
 * <p>What it does: {@code server/discover}, {@code tools/list}, {@code tools/call}, and any other
 * request by name. What it does not: resources, prompts, subscriptions, the multi-round results a
 * server may ask input with, and any revision but its own.
 */
public final class McpClient {

  /** The revision of MCP this client speaks, and the only one. */
  public static final String REVISION = "2026-07-28";

  private static final String META = "_meta";
  private static final String PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion";
  private static final String CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";
  private static final String CLIENT_INFO = "io.modelcontextprotocol/clientInfo";

  private static final ObjectMapper JSON = new ObjectMapper();

  private final HttpClient http;
  private final URI endpoint;
  private final @Nullable String token;
  private final Duration requestTimeout;
  private final ObjectNode clientInfo;

  /** What the client says it can do, in every request: nothing, unless it was told otherwise. */
  private final ObjectNode capabilities;

  private final AtomicLong ids = new AtomicLong();

  /**
   * @param endpoint the server's MCP endpoint, such as {@code http://127.0.0.1:7800/mcp}.
   * @param token the bearer token to present with every request, or null to present none.
   * @param requestTimeout how long to wait for the answer to one request.
   * @param name what the client calls itself to the server, and {@code version} its version.
   */
  public McpClient(
      URI endpoint, @Nullable String token, Duration requestTimeout, String name, String version) {
    this(
        // HTTP/1.1, so that the first request carries no offer to upgrade the connection.
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build(),
        endpoint,
        token,
        requestTimeout,
        JSON.createObjectNode().put("name", name).put("version", version),
        JSON.createObjectNode());
  }

  private McpClient(
      HttpClient http,
      URI endpoint,
      @Nullable String token,
      Duration requestTimeout,
      ObjectNode clientInfo,
      ObjectNode capabilities) {
    this.http = http;
    this.endpoint = endpoint;
    this.token = token;
    this.requestTimeout = requestTimeout;
    this.clientInfo = clientInfo;
    this.capabilities = capabilities;
  }

  /**
   * A client like this one that also names an extension among its capabilities, in every request,
   * with no settings: the revision's way for a client to say that it supports something beyond the
   * core protocol. This client is left as it was.
   *
   * @param extension the extension's identifier, such as {@code com.example/my-extension}.
   */
  public McpClient supporting(String extension) {
    ObjectNode more = capabilities.deepCopy();

    more.withObjectProperty("extensions").putObject(extension);

    return new McpClient(http, endpoint, token, requestTimeout, clientInfo, more);
  }

  /**
   * What a tool call came to.
   *
   * @param isError whether the tool reported a failure.
   * @param text the text the tool returned: the last text content, or empty if there was none.
   * @param image the decoded bytes of the image the tool returned, or null if there was none.
   * @param result the whole result, as the server sent it.
   */
  public record ToolResult(
      boolean isError, String text, byte @Nullable [] image, JsonNode result) {}

  /**
   * Asks the server what it is: the revisions it speaks, what it can do, its name and version.
   *
   * @return the result of {@code server/discover}.
   * @throws McpException if the server refuses the request or can't be reached.
   */
  public JsonNode discover() {
    return request("server/discover", JSON.createObjectNode());
  }

  /**
   * Lists the server's tools.
   *
   * @return each tool, with its {@code name}, {@code description} and {@code inputSchema}, in the
   *     server's order.
   * @throws McpException if the server refuses the request or can't be reached.
   */
  public List<JsonNode> listTools() {
    List<JsonNode> tools = new ArrayList<>();
    String cursor = null;

    do {
      ObjectNode params = JSON.createObjectNode();

      if (cursor != null) {
        params.put("cursor", cursor);
      }

      JsonNode page = request("tools/list", params);

      page.path("tools").forEach(tools::add);

      cursor = page.path("nextCursor").asText(null);
    } while (cursor != null);

    return tools;
  }

  /**
   * Calls a tool.
   *
   * @param name the tool's name.
   * @param arguments the tool's arguments.
   * @return what the call came to, a failure of the tool included.
   * @throws McpException if the server refuses the request, as for a tool it does not have, or
   *     can't be reached.
   */
  public ToolResult callTool(String name, Map<String, ?> arguments) {
    ObjectNode params = JSON.createObjectNode().put("name", name);
    params.set("arguments", JSON.valueToTree(arguments));

    JsonNode result = request("tools/call", params);

    String text = "";
    byte[] image = null;

    for (JsonNode content : result.path("content")) {
      switch (content.path("type").asText()) {
        case "text" -> text = content.path("text").asText();
        case "image" -> image = Base64.getDecoder().decode(content.path("data").asText());
        default -> {
          // A kind of content this client has no use for.
        }
      }
    }

    return new ToolResult(result.path("isError").asBoolean(false), text, image, result);
  }

  /**
   * Sends one request and returns its result.
   *
   * @param method the request's method, such as {@code tools/list}.
   * @param params the request's parameters. What every request must carry in {@code _meta} is added
   *     to them.
   * @return the result.
   * @throws McpException if the server answers with an error, with something that is no JSON-RPC
   *     response, or with a result that is not complete; or if it can't be reached.
   */
  public JsonNode request(String method, ObjectNode params) {
    long id = ids.incrementAndGet();

    HttpResponse<String> response = send(body(id, method, params), headers(method, params));

    JsonNode message = answerTo(id, response);

    if (message == null) {
      throw new McpException(
          method
              + " was answered with HTTP "
              + response.statusCode()
              + " and no JSON-RPC response: "
              + abbreviated(response.body()),
          response.statusCode(),
          null,
          null);
    }

    JsonNode error = message.get("error");

    if (error != null) {
      throw new McpException(
          method
              + " was refused: "
              + error.path("message").asText()
              + " ("
              + error.path("code").asInt()
              + ", HTTP "
              + response.statusCode()
              + ")",
          response.statusCode(),
          error.path("code").asInt(),
          error.get("data"));
    }

    JsonNode result = message.path("result");

    // A result of another kind asks the client for input before the server goes on, which this
    // client can't
    // give.
    if (!"complete".equals(result.path("resultType").asText())) {
      throw new McpException(
          method
              + " was answered with a result that is not complete: "
              + abbreviated(result.toString()),
          response.statusCode(),
          null,
          null);
    }

    return result;
  }

  /**
   * The body of a request, with what the revision requires in {@code _meta}.
   *
   * @return the JSON text.
   */
  public String body(long id, String method, ObjectNode params) {
    ObjectNode meta = JSON.createObjectNode().put(PROTOCOL_VERSION, REVISION);
    meta.set(CLIENT_INFO, clientInfo);
    meta.set(CLIENT_CAPABILITIES, capabilities.deepCopy());

    ObjectNode withMeta = params.deepCopy();
    withMeta.set(META, meta);

    ObjectNode request =
        JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
    request.set("params", withMeta);

    return request.toString();
  }

  /**
   * The headers the revision requires with a request: its version, its method, and for a tool call
   * the tool's name.
   *
   * @return the headers, as name and value by turns.
   */
  public List<String> headers(String method, JsonNode params) {
    List<String> headers =
        new ArrayList<>(List.of("MCP-Protocol-Version", REVISION, "Mcp-Method", method));

    if (method.equals("tools/call") && params.path("name").isTextual()) {
      headers.add("Mcp-Name");
      headers.add(headerValue(params.path("name").asText()));
    }

    return headers;
  }

  /**
   * Posts a body to the endpoint, with the token and the headers every request carries, and returns
   * the answer whatever it is.
   *
   * @param body the body, which is JSON if it is to be understood.
   * @param headers further headers, as name and value by turns.
   * @return the HTTP response.
   * @throws McpException if the server can't be reached or does not answer in time.
   */
  public HttpResponse<String> send(String body, List<String> headers) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(endpoint)
            .timeout(requestTimeout)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));

    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }

    for (int i = 0; i + 1 < headers.size(); i += 2) {
      request.header(headers.get(i), headers.get(i + 1));
    }

    // The request's own time limit ends when the answer's first line arrives. A server that then
    // stalls would
    // hold the caller for ever, so the whole exchange, body included, has the same limit again.
    CompletableFuture<HttpResponse<String>> exchange =
        http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

    try {
      return exchange.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      exchange.cancel(true);

      throw new McpException("no whole answer from " + endpoint + " within " + requestTimeout, e);
    } catch (ExecutionException e) {
      throw new McpException("no answer from " + endpoint + ": " + e.getCause(), e.getCause());
    } catch (InterruptedException e) {
      exchange.cancel(true);
      Thread.currentThread().interrupt();

      throw new McpException("interrupted while waiting for " + endpoint, e);
    }
  }

  /**
   * The JSON-RPC messages in an answer: the one a JSON answer is, or each event of an event stream.
   *
   * @return the messages in the order they were sent; none if the answer holds no JSON.
   */
  public static List<JsonNode> messages(HttpResponse<String> response) {
    String type = response.headers().firstValue("Content-Type").orElse("");
    List<JsonNode> messages = new ArrayList<>();

    if (!type.startsWith("text/event-stream")) {
      JsonNode message = parsed(response.body());

      if (message != null) {
        messages.add(message);
      }

      return messages;
    }

    // An event ends at an empty line, and its data is what follows "data:" on each of its lines.
    StringBuilder data = new StringBuilder();

    for (String line : (response.body() + "\n\n").split("\r\n|\r|\n", -1)) {
      if (line.startsWith("data:")) {
        data.append(data.length() > 0 ? "\n" : "")
            .append(line.startsWith("data: ") ? line.substring(6) : line.substring(5));
      } else if (line.isEmpty() && data.length() > 0) {
        JsonNode message = parsed(data.toString());

        if (message != null) {
          messages.add(message);
        }

        data.setLength(0);
      }
    }

    return messages;
  }

  /**
   * The response to the request with an id among an answer's messages, or null if there is none.
   */
  private static @Nullable JsonNode answerTo(long id, HttpResponse<String> response) {
    JsonNode withoutId = null;

    for (JsonNode message : messages(response)) {
      boolean isResponse = message.has("result") || message.has("error");

      if (isResponse && message.path("id").asLong(-1) == id) {
        return message;
      }

      // An error for a request whose id the server could not read carries none.
      if (isResponse && !message.has("id")) {
        withoutId = message;
      }
    }

    return withoutId;
  }

  /**
   * A value as a header may carry it: itself if it is plain, visible ASCII, and otherwise the
   * Base64 of its UTF-8 between the marks the revision gives for that.
   */
  static String headerValue(String value) {
    boolean plain =
        !value.isEmpty()
            && value.chars().allMatch(c -> c >= 0x20 && c <= 0x7E)
            && value.equals(value.strip())
            && !(value.startsWith("=?base64?") && value.endsWith("?="));

    return plain
        ? value
        : "=?base64?"
            + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8))
            + "?=";
  }

  private static @Nullable JsonNode parsed(@Nullable String text) {
    if (text == null || text.isBlank()) {
      return null;
    }

    try {
      return JSON.readTree(text);
    } catch (JsonProcessingException e) {
      return null;
    }
  }

  private static String abbreviated(@Nullable String text) {
    String given = text != null ? text : "";

    return given.length() <= 300 ? given : given.substring(0, 300) + "...";
  }
}
