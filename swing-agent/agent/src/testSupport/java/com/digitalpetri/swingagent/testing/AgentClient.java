package com.digitalpetri.swingagent.testing;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/**
 * A client connected to an agent, with the assertions a test makes about every call.
 *
 * <p>It knows the agent only by its contract: the endpoint, the bearer token, and tools that return
 * one JSON object as text. The MCP it speaks is {@link McpClient}'s.
 */
public final class AgentClient implements AutoCloseable {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final String ENDPOINT = "/mcp";

  private final McpClient client;
  private final JsonNode discovered;

  private AgentClient(McpClient client, JsonNode discovered) {
    this.client = client;
    this.discovered = discovered;
  }

  /**
   * A tool call's outcome.
   *
   * @param isError whether the tool reported a failure.
   * @param text the text the tool returned.
   * @param body the text as JSON; null if it is not JSON.
   * @param image the decoded image, for screenshots; otherwise null.
   */
  public record Result(
      boolean isError, String text, @Nullable JsonNode body, byte @Nullable [] image) {}

  /**
   * What a server says it is.
   *
   * @param name the server's name.
   * @param version the server's version.
   */
  public record ServerInfo(String name, String version) {}

  /**
   * Connects to an agent on this machine and asks it what it is.
   *
   * @param port the agent's port.
   * @param token the agent's bearer token.
   * @return the connected client.
   * @throws McpException if the agent does not answer, or refuses.
   */
  public static AgentClient connect(int port, String token) {
    McpClient client =
        new McpClient(endpoint(port), token, Duration.ofSeconds(150), "swing-agent-tests", "0");

    return new AgentClient(client, client.discover());
  }

  /**
   * A client of the same agent that also names an extension among its capabilities, in every
   * request. This client is left as it was.
   *
   * @param extension the extension's identifier.
   * @return the client, with what the agent answers such a client when it is asked what it is.
   */
  public AgentClient supporting(String extension) {
    McpClient supporting = client.supporting(extension);

    return new AgentClient(supporting, supporting.discover());
  }

  private static URI endpoint(int port) {
    return URI.create("http://127.0.0.1:" + port + ENDPOINT);
  }

  /**
   * Posts a well-formed {@code tools/list} request straight to an agent's endpoint.
   *
   * @param port the agent's port.
   * @param authorization the {@code Authorization} header to send, or null to send none.
   * @return the HTTP response. An agent answers 401 to anything but its token.
   * @throws IOException if nothing listens on the port, or what does gives no whole answer within
   *     five seconds.
   * @throws InterruptedException if the calling thread is interrupted.
   */
  public static HttpResponse<String> post(int port, @Nullable String authorization)
      throws IOException, InterruptedException {

    McpClient unused =
        new McpClient(endpoint(port), null, Duration.ofSeconds(5), "swing-agent-tests", "0");
    ObjectNode params = JSON.createObjectNode();

    HttpRequest.Builder request =
        HttpRequest.newBuilder(endpoint(port))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .timeout(Duration.ofSeconds(5))
            .POST(HttpRequest.BodyPublishers.ofString(unused.body(1, "tools/list", params)));

    List<String> headers = unused.headers("tools/list", params);

    for (int i = 0; i + 1 < headers.size(); i += 2) {
      request.header(headers.get(i), headers.get(i + 1));
    }

    if (authorization != null) {
      request.header("Authorization", authorization);
    }

    // Bounded as a whole. A port that an agent was given and never bound can be bound by anything
    // else on the
    // machine in the meantime, and whatever that is may accept a request and never finish answering
    // it.
    CompletableFuture<HttpResponse<String>> exchange =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build()
            .sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());

    try {
      return exchange.get(5, TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      exchange.cancel(true);

      throw new HttpTimeoutException("no whole answer from port " + port + " within 5 s");
    } catch (ExecutionException e) {
      if (e.getCause() instanceof IOException failed) {
        throw failed;
      }

      throw new IOException(e.getCause());
    }
  }

  /** The MCP client underneath, for a test that sends a request of its own. */
  public McpClient mcp() {
    return client;
  }

  /** The name and version the server gave when it was asked what it is. */
  public ServerInfo serverInfo() {
    JsonNode info = discovered.path("_meta").path("io.modelcontextprotocol/serverInfo");

    return new ServerInfo(info.path("name").asText(), info.path("version").asText());
  }

  /**
   * What the server answered when it was asked what it is: the result of {@code server/discover}.
   */
  public JsonNode discovered() {
    return discovered;
  }

  /** The tools the server lists, in its order. */
  public List<JsonNode> tools() {
    return client.listTools();
  }

  /** The names of the tools the server lists, in its order. */
  public List<String> toolNames() {
    return tools().stream().map(tool -> tool.path("name").asText()).toList();
  }

  /**
   * The input schema of every tool the server lists, keyed by the tool's name, in the server's
   * order. This is the shape of {@code swing-agent/docs/tool-schemas.json}.
   */
  public JsonNode toolSchemas() {
    ObjectNode schemas = JSON.createObjectNode();

    for (JsonNode tool : tools()) {
      schemas.set(tool.path("name").asText(), tool.path("inputSchema"));
    }

    return schemas;
  }

  /**
   * The description of every tool the server lists, keyed by the tool's name, in the server's
   * order. This is the shape of {@code swing-agent/docs/tool-descriptions.json}.
   */
  public JsonNode toolDescriptions() {
    ObjectNode descriptions = JSON.createObjectNode();

    for (JsonNode tool : tools()) {
      descriptions.put(tool.path("name").asText(), tool.path("description").asText());
    }

    return descriptions;
  }

  /**
   * Calls a tool and returns whatever came back, failure or not.
   *
   * @param tool the tool's name.
   * @param arguments the tool's arguments.
   * @return the outcome.
   */
  public Result call(String tool, Map<String, Object> arguments) {
    McpClient.ToolResult result = client.callTool(tool, arguments);

    return new Result(result.isError(), result.text(), parse(result.text()), result.image());
  }

  /**
   * Calls a tool with no arguments and asserts that it succeeded.
   *
   * @param tool the tool's name.
   * @return the JSON object the tool returned.
   */
  public JsonNode ok(String tool) {
    return ok(tool, Map.of());
  }

  /**
   * Calls a tool and asserts that it succeeded.
   *
   * @param tool the tool's name.
   * @param arguments the tool's arguments.
   * @return the JSON object the tool returned.
   */
  public JsonNode ok(String tool, Map<String, Object> arguments) {
    Result result = call(tool, arguments);

    assertFalse(result.isError(), () -> tool + " " + arguments + " failed: " + result.text());

    return body(tool, arguments, result);
  }

  /**
   * Calls a tool and asserts that it failed with one of the agent's typed errors.
   *
   * @param tool the tool's name.
   * @param arguments the tool's arguments.
   * @return the error object: its {@code code}, {@code message} and details.
   */
  public JsonNode error(String tool, Map<String, Object> arguments) {
    Result result = call(tool, arguments);

    assertTrue(
        result.isError(), () -> tool + " " + arguments + " should have failed: " + result.text());

    JsonNode error = body(tool, arguments, result).get("error");

    assertNotNull(
        error, () -> tool + " " + arguments + " failed without an error object: " + result.text());

    return error;
  }

  /**
   * Calls a tool and asserts that it failed.
   *
   * @param tool the tool's name.
   * @param arguments the tool's arguments.
   * @return the error's code.
   */
  public String errorCode(String tool, Map<String, Object> arguments) {
    return error(tool, arguments).get("code").asText();
  }

  /**
   * Reads a component's value through the {@code read} tool.
   *
   * @param query describes the component.
   * @return the JSON object the tool returned.
   */
  public JsonNode read(Map<String, Object> query) {
    return ok("read", Map.of("query", query));
  }

  /**
   * Nothing to close: the client holds no session. It is closeable so that a test can say where its
   * use ends.
   */
  @Override
  public void close() {}

  private static JsonNode body(String tool, Map<String, Object> arguments, Result result) {
    JsonNode body = result.body();

    assertNotNull(body, () -> tool + " " + arguments + " did not return JSON: " + result.text());

    return body;
  }

  private static @Nullable JsonNode parse(String text) {
    try {
      return JSON.readTree(text);
    } catch (JsonProcessingException e) {
      return null;
    }
  }
}
