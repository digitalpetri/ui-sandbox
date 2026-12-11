package com.digitalpetri.swingagent.server;

import com.digitalpetri.mcp.Client;
import com.digitalpetri.mcp.Content;
import com.digitalpetri.mcp.Served;
import com.digitalpetri.mcp.Tool;
import com.digitalpetri.mcp.ToolResult;
import com.digitalpetri.swingagent.ui.Blocks;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What the Swing agent serves through the endpoint: its tools and its plugins' tools, and in every
 * answer the revision of their list, so that a client knows when to list them again.
 *
 * <p>A tool that is for fixtures alone is there only for a caller that says, in the request, that
 * it knows a tool's audience: see {@link PluginPoint#AUDIENCE_KEY}. To any other it is neither
 * listed nor found by its name.
 */
final class SwingServed implements Served {

  private final SwingTools tools;
  private final String name;
  private final String version;
  private final String instructions;
  private final Supplier<Map<String, Object>> jvm;

  /**
   * @param name the server's name, and {@code version} its version, as it tells every caller.
   * @param instructions what a model should know about the server as a whole.
   * @param jvm which JVM this is and what it is on, as discovery tells a caller: asked each time,
   *     since a display can change.
   */
  SwingServed(
      SwingTools tools,
      String name,
      String version,
      String instructions,
      Supplier<Map<String, Object>> jvm) {
    this.tools = tools;
    this.name = name;
    this.version = version;
    this.instructions = instructions;
    this.jvm = jvm;
  }

  @Override
  public String name() {
    return name;
  }

  @Override
  public String version() {
    return version;
  }

  @Override
  public String instructions() {
    return instructions;
  }

  /** The built-in tools first, then the plugins' tools that are there for the caller. */
  @Override
  public List<Tool> tools(Client client) {
    List<Tool> served = new ArrayList<>();

    for (SwingTools.Tool tool : tools.all(knowsAudiences(client))) {
      served.add(served(tool));
    }

    return served;
  }

  /** A tool can be for some callers alone. An extension has settings, and this one has none. */
  @Override
  public Map<String, Object> extensions() {
    return Map.of(PluginPoint.AUDIENCE_KEY, Map.of());
  }

  /**
   * Once the application has a window, its plugin directory is read: asked here, so that nothing of
   * the agent's watches the application for it.
   */
  @Override
  public void beforeAnswering() {
    tools.plugins().lookForTheDirectory();
  }

  @Override
  public Map<String, Object> meta() {
    return Map.of(PluginPoint.TOOLS_KEY, tools.plugins().revisionAsMeta());
  }

  @Override
  public Map<String, Object> discovered(Client client) {
    Map<String, Object> discovered = new LinkedHashMap<>();
    discovered.put(Jvm.META_KEY, jvm.get());
    discovered.put(PluginPoint.PLUGINS_KEY, tools.plugins().described(knowsAudiences(client)));

    return discovered;
  }

  /** With the revision of the list, so that a client whose list is older knows to ask again. */
  @Override
  public Map<String, Object> unknownTool() {
    return Map.of("tools", tools.plugins().revisionAsMeta());
  }

  /** The plugins stop being taken in once the server has stopped. */
  @Override
  public void close() {
    tools.plugins().close();
  }

  /**
   * Whether a caller says that it knows a tool's audience, and keeps a tool from whoever it is not
   * for: it names the extension among its capabilities, with settings that are an object, as an
   * extension's are.
   *
   * <p>Only to such a caller is a tool that is for fixtures alone there at all. A client that names
   * no such extension is the one a model may be behind: a client from before the extension, or
   * anyone's.
   */
  private static boolean knowsAudiences(Client client) {
    return client.declares(PluginPoint.AUDIENCE_KEY);
  }

  /**
   * A tool of the agent's as the endpoint serves it. It says whether it is read-only, and that it
   * reaches nothing outside the application. One that is for fixtures alone says so in its {@code
   * _meta}; a tool for every caller has none, and is listed as it always was.
   */
  private Tool served(SwingTools.Tool tool) {
    Tool served =
        new Tool(
            tool.name(),
            tool.description(),
            tool.inputSchema(),
            Tool.Hints.NONE.withReadOnly(tool.readOnly()).withOpenWorld(false),
            call -> result(tools.call(tool, call.arguments())));

    return tool.forFixtures()
        ? served.withMeta(Map.of(PluginPoint.AUDIENCE_KEY, PluginPoint.FOR_FIXTURES))
        : served;
  }

  /** What became of a call, as the endpoint sends it: its text, and a picture where it has one. */
  private static ToolResult result(SwingTools.Outcome outcome) {
    Blocks png = outcome.png();

    List<Content> content =
        png != null
            ? List.of(Content.text(outcome.text()), Content.png(png))
            : List.of(Content.text(outcome.text()));

    return new ToolResult(content, null, outcome.isError(), outcome.taken());
  }
}
