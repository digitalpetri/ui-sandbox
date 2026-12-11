package com.digitalpetri.swingagent.sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.Mcp;
import com.digitalpetri.mcp.json.Json;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Headless checks for {@link SampleMcp} and echo ID extraction. */
class SampleMcpTest {

  // Guards that SampleMcp serves a real stateless :mcp endpoint on 127.0.0.1 and exposes the
  // rendered mcp.json from SAMPLE_DATA_DIR, and that configuredPort falls back to mcp.json when
  // SAMPLE_MCP_PORT is absent.
  @Test
  @SuppressWarnings("unchecked")
  void mcpServerAnswersDiscoverAndReportsRenderedSettings(@TempDir Path dataDir) throws Exception {
    Files.writeString(
        dataDir.resolve(SampleMcp.SETTINGS_FILE),
        "{\"enabled\": true, \"port\": 41234}\n",
        StandardCharsets.UTF_8);

    assertEquals(
        OptionalInt.of(41234), SampleMcp.configuredPort(OptionalInt.empty(), Optional.of(dataDir)));
    assertEquals(
        OptionalInt.of(9999), SampleMcp.configuredPort(OptionalInt.of(9999), Optional.of(dataDir)));

    Model model = new Model();
    model.inventory().add("Temperature", "Analog", "21.5", true);

    try (SampleMcp mcp = SampleMcp.start(model, 0, Optional.of(dataDir))) {
      Map<String, Object> discovered = postMcp(mcp.address(), "server/discover", null, Map.of());
      Map<String, Object> discoverResult = (Map<String, Object>) discovered.get("result");
      Map<String, Object> discoverMeta = (Map<String, Object>) discoverResult.get(Mcp.META);
      Map<String, Object> serverInfo = (Map<String, Object>) discoverMeta.get(Mcp.SERVER_INFO);
      assertEquals("sample-app", serverInfo.get("name"));

      Map<String, Object> called =
          postMcp(
              mcp.address(),
              "tools/call",
              "sample_state",
              Map.of("name", "sample_state", "arguments", Map.of()));
      Map<String, Object> callResult = (Map<String, Object>) called.get("result");
      assertEquals(Boolean.FALSE, callResult.get("isError"));

      Map<String, Object> structured = (Map<String, Object>) callResult.get("structuredContent");
      assertEquals(System.getProperty("java.version"), structured.get("java"));
      assertEquals(dataDir.toString(), structured.get("dataDir"));

      Map<String, Object> rendered = (Map<String, Object>) structured.get("mcpSettings");
      assertEquals(Boolean.TRUE, rendered.get("enabled"));
      assertEquals(41234L, rendered.get("port"));
    }
  }

  // Guards that echo responses in JSON format extract the "id" field rather than raw JSON text,
  // while plain-text responses keep their first trimmed line and empty bodies fail.
  @Test
  void extractEchoIdReadsJsonFieldAndPlainTextFallback() throws Exception {
    assertEquals(
        "abc-123",
        SampleApp.extractEchoId(
            "{\"id\":\"abc-123\",\"method\":\"GET\"}".getBytes(StandardCharsets.UTF_8)));
    assertEquals(
        "plain-456",
        SampleApp.extractEchoId("  plain-456 \nsecond line".getBytes(StandardCharsets.UTF_8)));
    assertThrows(
        IOException.class, () -> SampleApp.extractEchoId("   \n".getBytes(StandardCharsets.UTF_8)));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> postMcp(
      URI uri, String method, String toolName, Map<String, Object> params) throws Exception {
    Map<String, Object> meta = new java.util.LinkedHashMap<>();
    meta.put(Mcp.PROTOCOL_VERSION, Mcp.REVISION);
    meta.put(Mcp.CLIENT_CAPABILITIES, Map.of());
    meta.put(Mcp.CLIENT_INFO, Map.of("name", "sample-test", "version", "1.0"));
    Map<String, Object> paramsWithMeta = new java.util.LinkedHashMap<>(params);
    paramsWithMeta.put(Mcp.META, meta);

    Map<String, Object> request =
        Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", paramsWithMeta);
    byte[] payload = Json.write(request).getBytes(StandardCharsets.UTF_8);

    HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
    conn.setRequestMethod("POST");
    conn.setDoOutput(true);
    conn.setRequestProperty("Content-Type", "application/json");
    conn.setRequestProperty("Accept", "application/json, text/event-stream");
    conn.setRequestProperty(Mcp.PROTOCOL_VERSION_HEADER, Mcp.REVISION);
    conn.setRequestProperty(Mcp.METHOD_HEADER, method);
    if (toolName != null) {
      conn.setRequestProperty(Mcp.NAME_HEADER, toolName);
    }

    try (OutputStream out = conn.getOutputStream()) {
      out.write(payload);
    }

    int status = conn.getResponseCode();
    assertTrue(status >= 200 && status < 300, "unexpected HTTP status: " + status);
    byte[] body = conn.getInputStream().readAllBytes();
    return (Map<String, Object>) Json.parse(body);
  }
}
