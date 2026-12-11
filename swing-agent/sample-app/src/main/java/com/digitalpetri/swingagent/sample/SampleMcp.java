package com.digitalpetri.swingagent.sample;

import com.digitalpetri.mcp.McpServer;
import com.digitalpetri.mcp.Served;
import com.digitalpetri.mcp.Tool;
import com.digitalpetri.mcp.ToolCall;
import com.digitalpetri.mcp.ToolResult;
import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.mcp.json.JsonException;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/**
 * The sample application's own MCP server, built on {@code :mcp} and listening on {@code 127.0.0.1}
 * when {@code SAMPLE_MCP_PORT} or a rendered {@code mcp.json} in {@code SAMPLE_DATA_DIR} asks for
 * it.
 */
final class SampleMcp implements AutoCloseable {

  /** The rendered MCP settings file name copied into {@code SAMPLE_DATA_DIR}. */
  static final String SETTINGS_FILE = "mcp.json";

  private final McpServer server;

  private SampleMcp(McpServer server) {
    this.server = server;
  }

  /**
   * Resolves the port to serve on: {@code SAMPLE_MCP_PORT} wins, falling back to an enabled {@code
   * mcp.json} inside {@code SAMPLE_DATA_DIR}.
   */
  static OptionalInt configuredPort(OptionalInt explicitPort, Optional<Path> dataDir) {
    if (explicitPort.isPresent()) {
      return explicitPort;
    }

    Map<String, Object> rendered = readSettings(dataDir);
    if (rendered == null || !Boolean.TRUE.equals(rendered.get("enabled"))) {
      return OptionalInt.empty();
    }

    Object portObj = rendered.get("port");
    if (portObj instanceof Number number) {
      long value = number.longValue();
      if (value == number.doubleValue() && value >= 1 && value <= 65_535) {
        return OptionalInt.of((int) value);
      }
    }

    return OptionalInt.empty();
  }

  /** Starts the MCP server on {@code 127.0.0.1:<port>/mcp}. */
  static SampleMcp start(Model model, int port, Optional<Path> dataDir) throws IOException {
    Published published = model.published();

    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    schema.put("properties", Map.of());
    schema.put("additionalProperties", false);

    Tool stateTool =
        new Tool(
            "sample_state",
            "Returns the sample application's current items, setpoint, valve state, Java version,"
                + " and any rendered MCP settings loaded from SAMPLE_DATA_DIR.",
            schema,
            Tool.Hints.NONE.withReadOnly(true).withIdempotent(true).withOpenWorld(false),
            call -> handleState(call, published, dataDir));

    McpServer server =
        McpServer.builder("sample-mcp")
            .host("127.0.0.1")
            .port(port)
            .served(() ->
                Served.of(
                    "sample-app",
                    "1.0",
                    "Inspects the running ui-sandbox sample application.",
                    List.of(stateTool)))
            .start();

    return new SampleMcp(server);
  }

  int port() {
    return server.port();
  }

  URI address() {
    return URI.create("http://127.0.0.1:" + server.port() + McpServer.PATH);
  }

  @Override
  public void close() {
    server.close();
  }

  private static ToolResult handleState(
      ToolCall call, Published published, Optional<Path> dataDir) {
    if (!call.arguments().isEmpty()) {
      return ToolResult.error("sample_state takes no arguments");
    }

    Published.State snapshot = published.latest().state();

    List<Map<String, Object>> items = new ArrayList<>();
    for (Item item : snapshot.items()) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("name", item.name());
      entry.put("type", item.type());
      entry.put("value", item.value());
      entry.put("enabled", item.enabled());
      items.add(entry);
    }

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("java", System.getProperty("java.version"));
    result.put("setpoint", snapshot.setpoint());
    result.put("valveOpen", snapshot.valveOpen());
    result.put("items", items);

    dataDir.ifPresent(dir -> result.put("dataDir", dir.toString()));

    Map<String, Object> rendered = readSettings(dataDir);
    if (rendered != null) {
      result.put("mcpSettings", rendered);
    }

    return ToolResult.structured(result);
  }

  @SuppressWarnings("unchecked")
  static @Nullable Map<String, Object> readSettings(Optional<Path> dataDir) {
    if (dataDir.isEmpty()) {
      return null;
    }

    Path file = dataDir.get().resolve(SETTINGS_FILE);
    if (!Files.isRegularFile(file)) {
      return null;
    }

    try {
      byte[] bytes = Files.readAllBytes(file);
      Object parsed = Json.parse(bytes);
      if (parsed instanceof Map<?, ?> map) {
        return (Map<String, Object>) map;
      }
    } catch (IOException | JsonException e) {
      // Unreadable or non-JSON settings file is ignored here.
    }

    return null;
  }
}
