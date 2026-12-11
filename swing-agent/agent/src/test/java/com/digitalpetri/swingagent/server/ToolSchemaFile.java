package com.digitalpetri.swingagent.server;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Produces {@code swing-agent/docs/tool-schemas.json} and {@code
 * swing-agent/docs/tool-descriptions.json}: the input schema and description of every tool, as a
 * running server reports them to a client.
 *
 * <p>{@code ./gradlew :swing-agent:agent:generateToolSchemas} runs {@link #main}. {@link
 * ToolSchemasTest} fails when either file is not what this produces.
 */
final class ToolSchemaFile {

  private static final DefaultIndenter INDENT = new DefaultIndenter("  ", "\n");

  /** The two rendered JSON files produced from one running server. */
  record Written(String schemas, String descriptions) {}

  private ToolSchemaFile() {}

  /**
   * Writes the files.
   *
   * @param args the schema file path, then the descriptions file path.
   */
  public static void main(String[] args) throws Exception {
    Path schemasFile = Path.of(args[0]);
    Path descriptionsFile = Path.of(args[1]);
    Written written = fromRunningServer();

    Files.writeString(schemasFile, written.schemas(), StandardCharsets.UTF_8);
    Files.writeString(descriptionsFile, written.descriptions(), StandardCharsets.UTF_8);

    System.out.println("Wrote " + schemasFile.toAbsolutePath().normalize());
    System.out.println("Wrote " + descriptionsFile.toAbsolutePath().normalize());
  }

  /**
   * Starts a server, asks it for its tools over MCP as any client would, and renders their input
   * schemas and descriptions.
   */
  static Written fromRunningServer() throws Exception {
    String token = "tool-schemas";

    try (AgentServer server =
            AgentServer.open(new AgentConfig("127.0.0.1", 0, token), new SwingDriver());
        AgentClient client = AgentClient.connect(server.port(), token)) {

      return new Written(render(client.toolSchemas()), render(client.toolDescriptions()));
    }
  }

  /**
   * The schemas as the file holds them: two spaces a level, one array element a line, a final
   * newline.
   */
  static String render(JsonNode schemas) throws JsonProcessingException {
    DefaultPrettyPrinter printer =
        new DefaultPrettyPrinter()
            .withSeparators(
                Separators.createDefaultInstance()
                    .withObjectFieldValueSpacing(Separators.Spacing.AFTER));

    printer.indentObjectsWith(INDENT);
    printer.indentArraysWith(INDENT);

    return new ObjectMapper().writer(printer).writeValueAsString(schemas) + "\n";
  }
}
