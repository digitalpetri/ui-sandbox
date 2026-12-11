package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.McpEndpoint;
import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import com.digitalpetri.swingagent.server.plugin.PluginHost;
import com.digitalpetri.swingagent.testing.McpClient;
import com.digitalpetri.swingagent.testing.McpException;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A plugin's tool that is for fixtures alone, over the wire: who is listed it, who has it carried
 * out, and what anyone else is told.
 *
 * <p>Two clients ask the same agent. One names the extension among its capabilities, as a client
 * does that knows a tool's audience and keeps a tool from whoever it is not for. The other names
 * nothing, as a client from before the extension does, and as any client does that a model may be
 * behind. To the second there is no such tool. The agent is in this JVM, which shows no window.
 */
class ToolsForFixturesTest {

  private static final String TOKEN = "audience-test-token";

  private static final String AUDIENCE = "com.digitalpetri.swingagent/audience";
  private static final String TOOLS = "com.digitalpetri.swingagent/tools";
  private static final String PLUGINS = "com.digitalpetri.swingagent/plugins";

  private static final List<String> BUILT_IN =
      List.of("observe", "locate", "describe", "perform", "settle", "read", "screenshot");

  private static final ObjectMapper JSON = new ObjectMapper();

  /** A valve that nothing shows, which one tool reads and another sets. */
  private final AtomicBoolean open = new AtomicBoolean();

  private final AtomicInteger set = new AtomicInteger();

  private HttpServer http;
  private PluginHost host;

  /** Names nothing among its capabilities. */
  private McpClient anyone;

  /** Names the extension among its capabilities, in every request. */
  private McpClient knowing;

  @BeforeEach
  void serve() throws IOException {
    SwingDriver driver = new SwingDriver();

    host = new PluginHost(driver, null, SwingTools.BUILT_IN);

    http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    http.createContext(
        "/",
        new McpEndpoint(
            "/mcp",
            TOKEN,
            new SwingServed(new SwingTools(driver, host), "swing-agent", "dev", "", Map::of)));
    http.start();

    anyone =
        new McpClient(
            URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp"),
            TOKEN,
            Duration.ofSeconds(20),
            "test",
            "0");
    knowing = anyone.supporting(AUDIENCE);

    host.takeIn(
        plugin(
            "sample",
            new Reads("valve", arguments -> Map.of("open", open.get())),
            new Acts(
                "set_valve",
                5000,
                arguments -> {
                  set.incrementAndGet();
                  open.set(Boolean.TRUE.equals(arguments.get("open")));

                  return Map.of("open", open.get());
                })),
        "registered");
  }

  @AfterEach
  void stop() {
    http.stop(0);
    host.close();
  }

  // A model may be behind any caller that does not say otherwise: a tool for fixtures must not be
  // listed to it.
  @Test
  void aToolForFixturesIsListedOnlyToACallerThatSaysItKnowsAToolsAudience() {
    JsonNode toAnyone = anyone.request("tools/list", JSON.createObjectNode());
    JsonNode toTheKnowing = knowing.request("tools/list", JSON.createObjectNode());

    // To a caller that says nothing, the list is what it was before there was such a tool.
    assertEquals(with(BUILT_IN, "sample_valve"), names(toAnyone.get("tools")));

    // To one that says it knows, the tool is there, after the agent's own and in its plugin's
    // order.
    assertEquals(
        with(BUILT_IN, "sample_valve", "sample_set_valve"), names(toTheKnowing.get("tools")));

    // It says who it is for, where the revision gives a tool room for what is not the protocol's:
    // in its `_meta`, under the extension's own name.
    JsonNode forFixtures = toTheKnowing.get("tools").get(8);

    assertEquals(
        List.of("name", "description", "inputSchema", "annotations", "_meta"), fields(forFixtures));
    assertEquals("{\"" + AUDIENCE + "\":\"fixtures\"}", forFixtures.get("_meta").toString());
    assertFalse(forFixtures.at("/annotations/readOnlyHint").asBoolean(), "the tool acts");

    // A tool for every caller is listed as it always was, to both: it has no `_meta` at all.
    assertEquals(toAnyone.get("tools").get(7), toTheKnowing.get("tools").get(7));
    assertEquals(
        List.of("name", "description", "inputSchema", "annotations"),
        fields(toAnyone.get("tools").get(7)));

    // One plugin's tools arrived, so the list has changed once, whoever asks.
    assertEquals(2, toAnyone.at("/_meta/" + TOOLS.replace("/", "~1") + "/revision").asInt());
    assertEquals(2, toTheKnowing.at("/_meta/" + TOOLS.replace("/", "~1") + "/revision").asInt());
  }

  // To any other caller the tool does not exist: its refusal must not even say that the name is a
  // tool's.
  @Test
  void aCallOfOneByAnyOtherCallerIsAnsweredAsACallOfAToolThereIsNot() {
    McpException ofTheTool =
        assertThrows(
            McpException.class, () -> anyone.callTool("sample_set_valve", Map.of("open", true)));
    McpException ofNoTool =
        assertThrows(
            McpException.class, () -> anyone.callTool("sample_set_pump", Map.of("open", true)));

    // The same refusal, word for word but for the name the caller gave: nothing in it says that
    // one of the two names is a tool's.
    assertEquals(400, ofTheTool.status());
    assertEquals(-32602, ofTheTool.code());
    assertEquals(ofNoTool.status(), ofTheTool.status());
    assertEquals(ofNoTool.code(), ofTheTool.code());
    assertEquals(ofNoTool.data(), ofTheTool.data());
    assertEquals("{\"tools\":{\"revision\":2}}", String.valueOf(ofTheTool.data()));
    assertEquals(
        ofNoTool.getMessage().replace("sample_set_pump", "sample_set_valve"),
        ofTheTool.getMessage());
    assertTrue(
        ofTheTool.getMessage().contains("Unknown tool: sample_set_valve"), ofTheTool.getMessage());

    // And nothing was carried out.
    assertEquals(0, set.get());
    assertFalse(open.get());
  }

  // Saying so is each request's own: the agent keeps nothing of a caller from one request to the
  // next.
  @Test
  void aCallerThatSaysItKnowsAToolsAudienceHasItCarriedOut() {
    McpClient.ToolResult carriedOut = knowing.callTool("sample_set_valve", Map.of("open", true));

    assertFalse(carriedOut.isError(), carriedOut.text());
    assertEquals("{\"open\":true}", carriedOut.text());
    assertEquals(1, set.get());

    // What it did is there for every caller's tool to read.
    assertEquals("{\"open\":true}", anyone.callTool("sample_valve", Map.of()).text());

    // Saying so is each request's own to do: the agent keeps nothing of a caller between two.
    assertThrows(McpException.class, () -> anyone.callTool("sample_set_valve", Map.of()));
    assertEquals(1, set.get());
  }

  // Discovery says of a plugin's tools only what the same caller is listed.
  @Test
  void discoveryNamesTheExtensionAndTellsOnlySuchACallerOfTheTool() {
    JsonNode toAnyone = anyone.discover();
    JsonNode toTheKnowing = knowing.discover();

    // The agent says that its tools may have an audience, to whoever asks: an extension, with no
    // settings.
    assertEquals(
        "{\"tools\":{\"listChanged\":false},\"extensions\":{\"" + AUDIENCE + "\":{}}}",
        toAnyone.get("capabilities").toString());
    assertEquals(toAnyone.get("capabilities"), toTheKnowing.get("capabilities"));

    // What it says of a plugin's tools is what the same caller is listed.
    assertEquals(List.of("sample_valve"), texts(loaded(toAnyone).get("tools")));
    assertEquals(
        List.of("sample_valve", "sample_set_valve"), texts(loaded(toTheKnowing).get("tools")));
  }

  // Only the extension, named where the revision names extensions, opens the tool: a near miss is
  // no word.
  @Test
  void onlyTheExtensionNamedAsAnExtensionIsSaysSo() {
    // Each of these is a client's capabilities that do not name the extension as one is named: the
    // name under another member, a value that is no settings object, another extension.
    for (String capabilities :
        List.of(
            "{}",
            "{\"" + AUDIENCE + "\":{}}",
            "{\"experimental\":{\"" + AUDIENCE + "\":{}}}",
            "{\"extensions\":{\"" + AUDIENCE + "\":true}}",
            "{\"extensions\":{\"" + AUDIENCE + "\":\"fixtures\"}}",
            "{\"extensions\":{\"" + AUDIENCE + "\":null}}",
            "{\"extensions\":[\"" + AUDIENCE + "\"]}",
            "{\"extensions\":{\"com.example/audience\":{}}}")) {

      assertEquals(
          with(BUILT_IN, "sample_valve"),
          names(listedTo(capabilities).at("/result/tools")),
          capabilities);
    }

    // As an extension is named, with settings of any kind: the agent's has none, and reads none.
    for (String capabilities :
        List.of(
            "{\"extensions\":{\"" + AUDIENCE + "\":{}}}",
            "{\"extensions\":{\"" + AUDIENCE + "\":{\"anything\":1},\"com.example/other\":{}}}")) {

      assertEquals(
          with(BUILT_IN, "sample_valve", "sample_set_valve"),
          names(listedTo(capabilities).at("/result/tools")),
          capabilities);
    }
  }

  // An agent from before the kind serves every tool in tools() to every caller: one put there by a
  // cast is refused.
  @Test
  void aToolPutAmongThoseOfTheOtherKindByAnUncheckedCastRefusesItsPluginWhole() {
    // The compiler lets a plugin give neither kind for the other: see the next test. A list's type
    // is the compiler's word and no more, so an unchecked cast still puts one there.
    host.takeIn(
        plugin(
            "misplaced",
            List.of(
                new Reads("reads", arguments -> Map.of()),
                new Acts("acts", 5000, arguments -> Map.of())),
            List.of()),
        "registered");

    host.takeIn(
        plugin(
            "mistyped",
            List.of(),
            List.of(
                new Acts("acts", 5000, arguments -> Map.of()),
                new Reads("reads", arguments -> Map.of()))),
        "registered");

    // And what is no tool at all.
    host.takeIn(plugin("neither", List.of("a text"), List.of()), "registered");

    List<?> refused = (List<?>) host.described(true).get("refused");

    assertEquals(3, refused.size(), refused.toString());
    assertEquals(
        "its tool misplaced_acts is for fixtures alone, and was given among its tools for every"
            + " caller",
        ((Map<?, ?>) refused.get(0)).get("why"));
    assertEquals(
        "its tool mistyped_reads was given among its tools for fixtures alone, and is not of that"
            + " kind",
        ((Map<?, ?>) refused.get(1)).get("why"));
    assertEquals(
        "one of the tools it gave is no tool of either kind",
        ((Map<?, ?>) refused.get(2)).get("why"));

    // Refused whole: nothing of any of them is served to anyone, the well-placed tools included.
    assertEquals(
        with(BUILT_IN, "sample_valve", "sample_set_valve"),
        names(knowing.request("tools/list", JSON.createObjectNode()).get("tools")));
    assertEquals(
        with(BUILT_IN, "sample_valve"),
        names(anyone.request("tools/list", JSON.createObjectNode()).get("tools")));
    assertEquals(2, host.revision(), "and the list has not changed");
  }

  // A tool for fixtures that was also an AgentTool could be given among the tools for every caller.
  @Test
  void theCompilerTakesNoToolForFixturesAmongTheToolsForEveryCallerAndNoClassThatIsBoth(
      @TempDir Path classes) {

    String tool =
        """
          public String name() { return "acts"; }
          public String description() { return "A tool."; }
          public Map<String, Object> inputSchema() { return Map.of("type", "object"); }
          public boolean readOnly() { return false; }
          public Map<String, Object> call(Map<String, Object> arguments) { return Map.of(); }
        """;

    String wellPlaced =
        """
        import com.digitalpetri.swingagent.plugin.*;
        import java.util.*;

        class Acts implements AgentTool.ForFixtures {
        %s
        }

        class Reads implements AgentTool {
        %s
        }

        class Plugin implements AgentPlugin {
          public String id() { return "p"; }
          public List<AgentTool> tools(AgentContext context) { return List.of(%s); }
          public List<AgentTool.ForFixtures> toolsForFixtures(AgentContext context) { return List.of(%s); }
        }
        """;

    // As a plugin is written: each kind given by the method that is for it.
    assertEquals(
        List.of(), errors(wellPlaced.formatted(tool, tool, "new Reads()", "new Acts()"), classes));

    // A tool for fixtures alone among the tools for every caller, which an agent that does not
    // know the kind serves to every caller: it is no AgentTool, and that is an error.
    List<String> misplaced =
        errors(wellPlaced.formatted(tool, tool, "new Reads(), new Acts()", ""), classes);

    assertEquals(1, misplaced.size(), misplaced.toString());
    assertTrue(misplaced.get(0).contains("incompatible types"), misplaced.toString());

    // And the other way round.
    assertEquals(
        1, errors(wellPlaced.formatted(tool, tool, "", "new Acts(), new Reads()"), classes).size());

    // A class of both kinds would be an AgentTool, and could be given among the tools for every
    // caller. There is none: the two interfaces give one method two return types.
    String both =
        """
        import com.digitalpetri.swingagent.plugin.*;
        import java.util.*;

        class Both implements AgentTool, AgentTool.ForFixtures {
        %s
          public %s timeoutMillis() { return 5_000; }
        }
        """;

    for (String returned : List.of("long", "int")) {
      List<String> ofBoth = errors(both.formatted(tool, returned), classes);

      assertFalse(ofBoth.isEmpty(), "a class of both kinds compiled, giving " + returned);
      assertTrue(
          ofBoth.stream().allMatch(error -> error.contains("timeoutMillis")), ofBoth.toString());
    }

    // Nor an interface of both, for a class to implement in their place.
    assertFalse(
        errors(
                """
                import com.digitalpetri.swingagent.plugin.*;

                interface Both extends AgentTool, AgentTool.ForFixtures {}
                """,
                classes)
            .isEmpty());
  }

  // The bound on a plugin's tools is of both kinds together, so splitting them can't double it.
  @Test
  void aPluginHasSixtyFourToolsAtMostOfBothKindsTogether() {
    // 34 and 30 are 64.
    host.takeIn(plugin("full", reading(34), acting(30)), "registered");

    // One more of either kind is too many, and so are 65 of one kind alone.
    host.takeIn(plugin("more_acting", reading(34), acting(31)), "registered");
    host.takeIn(plugin("more_reading", reading(35), acting(30)), "registered");
    host.takeIn(plugin("all_acting", List.of(), acting(65)), "registered");
    host.takeIn(plugin("all_reading", reading(65), List.of()), "registered");

    List<?> loaded = (List<?>) host.described(true).get("loaded");
    List<?> refused = (List<?>) host.described(true).get("refused");

    assertEquals(2, loaded.size(), loaded.toString());
    assertEquals(64, ((List<?>) ((Map<?, ?>) loaded.get(1)).get("tools")).size());
    assertEquals(
        34,
        ((List<?>) ((Map<?, ?>) ((List<?>) host.described().get("loaded")).get(1)).get("tools"))
            .size(),
        "and a caller that names nothing is told of those for every caller");

    assertEquals(4, refused.size(), refused.toString());

    for (Object plugin : refused) {
      assertEquals(
          "it has 65 tools; at most 64 are served",
          ((Map<?, ?>) plugin).get("why"),
          plugin.toString());
    }
  }

  // A refusal that discovery tells every caller named a tool for fixtures to callers that have no
  // such tool.
  @Test
  void aRefusalForANameThatAToolForFixturesHasDoesNotSayTheNameToAnyCaller() {
    // The plugin "only" has two tools, both for fixtures alone: only_set and only_set_again.
    host.takeIn(
        plugin(
            "only",
            new Acts("set", 5000, arguments -> Map.of()),
            new Acts("set_again", 5000, arguments -> Map.of())),
        "registered");

    // Then a plugin whose id and tool come to the second name: only_set and again. It is refused,
    // and why is said to every caller.
    host.takeIn(plugin("only_set", new Reads("again", arguments -> Map.of())), "registered");

    for (McpClient caller : List.of(anyone, knowing)) {
      JsonNode refused = caller.discover().at("/_meta/" + PLUGINS.replace("/", "~1") + "/refused");

      assertEquals(1, refused.size(), refused.toString());
      assertEquals("only_set", refused.get(0).get("id").asText());
      assertEquals(
          "one of its tools has the name of a tool that is served already",
          refused.get(0).get("why").asText());
    }

    // Nothing in what a caller that names nothing is answered says that the name is a tool's.
    String discovered = anyone.discover().toString();
    String listed = anyone.request("tools/list", JSON.createObjectNode()).toString();

    assertFalse(discovered.contains("set_again"), discovered);
    assertFalse(listed.contains("only_"), listed);
    assertThrows(McpException.class, () -> anyone.callTool("only_set_again", Map.of()));

    // Where the tool that has the name is for every caller, every caller is listed it, and the
    // refusal names it as it always did.
    host.takeIn(plugin("open", new Reads("a_b", arguments -> Map.of())), "registered");
    host.takeIn(plugin("open_a", new Reads("b", arguments -> Map.of())), "registered");

    List<?> refused = (List<?>) host.described().get("refused");

    assertEquals(2, refused.size(), refused.toString());
    assertEquals(
        "its tool open_a_b has the name of a tool that is served already",
        ((Map<?, ?>) refused.get(1)).get("why"));
  }

  // What the tests are made of.

  /**
   * The answer to {@code tools/list} from a client whose capabilities are these, as JSON text: the
   * whole message.
   */
  private JsonNode listedTo(String capabilities) {
    try {
      ObjectNode request =
          (ObjectNode) JSON.readTree(anyone.body(1, "tools/list", JSON.createObjectNode()));

      ((ObjectNode) request.at("/params/_meta"))
          .set("io.modelcontextprotocol/clientCapabilities", JSON.readTree(capabilities));

      JsonNode answer =
          JSON.readTree(
              anyone
                  .send(request.toString(), anyone.headers("tools/list", request.get("params")))
                  .body());

      assertTrue(answer.has("result"), answer.toString());

      return answer;
    } catch (IOException e) {
      throw new AssertionError(e);
    }
  }

  private static JsonNode loaded(JsonNode discovered) {
    return discovered.at("/_meta/" + PLUGINS.replace("/", "~1") + "/loaded/0");
  }

  private static List<String> with(List<String> names, String... more) {
    List<String> all = new ArrayList<>(names);

    all.addAll(List.of(more));

    return all;
  }

  private static List<String> names(JsonNode tools) {
    List<String> names = new ArrayList<>();

    tools.forEach(tool -> names.add(tool.get("name").asText()));

    return names;
  }

  private static List<String> fields(JsonNode object) {
    List<String> names = new ArrayList<>();

    object.fieldNames().forEachRemaining(names::add);

    return names;
  }

  private static List<String> texts(JsonNode array) {
    List<String> texts = new ArrayList<>();

    array.forEach(element -> texts.add(element.asText()));

    return texts;
  }

  @FunctionalInterface
  private interface Work {
    Map<String, Object> call(Map<String, Object> arguments) throws Exception;
  }

  /** A tool for every caller: it looks. */
  private record Reads(String name, Work work) implements AgentTool {

    @Override
    public String description() {
      return "A tool of a test's, for every caller.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      return Map.of("type", "object");
    }

    @Override
    public boolean readOnly() {
      return true;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) {
      return done(work, arguments);
    }
  }

  /** A tool for fixtures alone: it acts. */
  private record Acts(String name, int timeoutMillis, Work work) implements AgentTool.ForFixtures {

    @Override
    public String description() {
      return "A tool of a test's, for fixtures alone.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      return Map.of("type", "object");
    }

    @Override
    public boolean readOnly() {
      return false;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) {
      return done(work, arguments);
    }
  }

  private static Map<String, Object> done(Work work, Map<String, Object> arguments) {
    try {
      return work.call(arguments);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * A plugin that gives each of its tools by the method that is for its kind.
   *
   * @param tools tools of either kind: a {@link Reads} or an {@link Acts}.
   */
  private static AgentPlugin plugin(String id, Object... tools) {
    return plugin(
        id,
        Stream.of(tools).filter(tool -> tool instanceof AgentTool).toList(),
        Stream.of(tools).filter(tool -> tool instanceof AgentTool.ForFixtures).toList());
  }

  /**
   * A plugin that gives these as its tools for every caller and those as its tools for fixtures
   * alone, whatever each is: by an unchecked cast, as a plugin that got round the compiler would.
   */
  @SuppressWarnings("unchecked")
  private static AgentPlugin plugin(String id, List<?> forEveryCaller, List<?> forFixtures) {
    return new AgentPlugin() {
      @Override
      public String id() {
        return id;
      }

      @Override
      public List<AgentTool> tools(AgentContext context) {
        return (List<AgentTool>) forEveryCaller;
      }

      @Override
      public List<AgentTool.ForFixtures> toolsForFixtures(AgentContext context) {
        return (List<AgentTool.ForFixtures>) forFixtures;
      }
    };
  }

  /** So many tools for every caller, each with a name of its own. */
  private static List<Object> reading(int count) {
    List<Object> tools = new ArrayList<>();

    for (int index = 0; index < count; index++) {
      tools.add(new Reads("reads_" + index, arguments -> Map.of()));
    }

    return tools;
  }

  /** So many tools for fixtures alone, each with a name of its own. */
  private static List<Object> acting(int count) {
    List<Object> tools = new ArrayList<>();

    for (int index = 0; index < count; index++) {
      tools.add(new Acts("acts_" + index, 5000, arguments -> Map.of()));
    }

    return tools;
  }

  /**
   * The errors the compiler finds in a source, against the plugin API this test runs with. The
   * classes it makes of a source that has none go to a directory of the test's own.
   */
  private static List<String> errors(String source, Path classes) {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

    assertNotNull(compiler, "these tests run on a JDK, which has a compiler");

    DiagnosticCollector<JavaFileObject> found = new DiagnosticCollector<>();

    JavaFileObject file =
        new SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE) {
          @Override
          public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
          }
        };

    compiler
        .getTask(
            null,
            null,
            found,
            List.of(
                "-classpath",
                System.getProperty("java.class.path"),
                "-d",
                classes.toString(),
                "-proc:none"),
            null,
            List.of(file))
        .call();

    return found.getDiagnostics().stream()
        .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
        .map(diagnostic -> diagnostic.getMessage(Locale.ROOT))
        .toList();
  }
}
