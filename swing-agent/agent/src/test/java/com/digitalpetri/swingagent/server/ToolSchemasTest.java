package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.protocol.Tools;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ToolSchemasTest {

  private static ToolSchemaFile.Written written;

  @BeforeAll
  static void readFromServer() throws Exception {
    written = ToolSchemaFile.fromRunningServer();
  }

  // docs/tool-schemas.json is the wire format written down, which clients are built against: the
  // running server must match it.
  @Test
  void theSchemaFileIsWhatARunningServerReports() throws Exception {
    Path file = Path.of(System.getProperty("swingagent.toolSchemas"));

    assertEquals(
        written.schemas(),
        Files.readString(file, StandardCharsets.UTF_8),
        file + " is out of date; run ./gradlew :swing-agent:agent:generateToolSchemas");
  }

  // docs/tool-descriptions.json holds the descriptions that clients serve before the agent starts:
  // the running server must match it so copied descriptions cannot drift from SwingTools.
  @Test
  void theDescriptionsFileIsWhatARunningServerReports() throws Exception {
    Path file = Path.of(System.getProperty("swingagent.toolDescriptions"));

    assertEquals(
        written.descriptions(),
        Files.readString(file, StandardCharsets.UTF_8),
        file + " is out of date; run ./gradlew :swing-agent:agent:generateToolSchemas");
  }

  // The protocol's module is the one home of the names the agent and its clients share. A tool or a
  // field the schemas name, and the protocol does not, would be written as text somewhere again.
  @Test
  void everyToolAndFieldTheSchemasNameIsTheProtocols() throws Exception {
    JsonNode schemas = new ObjectMapper().readTree(written.schemas());

    Set<String> tools = new TreeSet<>();
    Set<String> fields = new TreeSet<>();

    schemas.fieldNames().forEachRemaining(tools::add);
    schemas.forEach(schema -> propertiesIn(schema, fields));

    tools.removeAll(Tools.BUILT_IN);
    fields.removeAll(namesIn(Fields.class));

    assertEquals(Set.of(), tools, "tools the protocol's Tools does not name");
    assertEquals(Set.of(), fields, "fields the protocol's Fields does not name");
  }

  /** The name of every property a schema has, at any depth. */
  private static void propertiesIn(JsonNode schema, Set<String> names) {
    schema.path("properties").fieldNames().forEachRemaining(names::add);
    schema.forEach(inner -> propertiesIn(inner, names));
  }

  private static Set<String> namesIn(Class<?> constants) throws IllegalAccessException {
    Set<String> names = new TreeSet<>();

    for (Field field : constants.getFields()) {
      if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
        names.add((String) field.get(null));
      }
    }

    return names;
  }
}
