package com.digitalpetri.swingagent.server.plugin;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import com.digitalpetri.swingagent.plugin.AgentToolException;
import com.digitalpetri.swingagent.protocol.Tools;
import com.digitalpetri.swingagent.server.SwingTools;
import com.digitalpetri.swingagent.server.plugin.PluginSchemas.Refused;
import com.digitalpetri.swingagent.ui.Bounds;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.digitalpetri.swingagent.ui.ToolException;
import java.awt.Component;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;

/**
 * Validates, hosts, and invokes plugin-contributed tools (both general and fixture-only) and
 * provides the {@link AgentContext} bridge to {@link SwingDriver}.
 */
final class PluginToolHost {

  private final SwingDriver driver;
  private final Set<String> builtInTools;
  private final List<SwingTools.Tool> tools = new CopyOnWriteArrayList<>();
  private final AgentContext context = new Context();

  PluginToolHost(SwingDriver driver, List<String> builtInTools) {
    this.driver = driver;
    this.builtInTools = Set.copyOf(builtInTools);
  }

  List<SwingTools.Tool> tools() {
    return tools;
  }

  void addAll(List<SwingTools.Tool> itsTools) {
    tools.addAll(itsTools);
  }

  /**
   * A plugin's tools as they are served: those for every caller, and after them those for fixtures
   * alone.
   *
   * <p>The two kinds share no type, so the compiler lets a plugin give neither for the other. A
   * list's type is the compiler's word and no more, though: an unchecked cast puts anything in it.
   * So each tool is looked at as what it is, and a plugin that gave one among the tools of the
   * other kind is refused whole.
   */
  List<SwingTools.Tool> toolsOf(AgentPlugin plugin, String id) throws Refused {
    List<AgentTool> forEveryCaller = plugin.tools(context);

    if (forEveryCaller == null) {
      throw new Refused("it gave no list of tools");
    }

    List<AgentTool.ForFixtures> forFixtures = plugin.toolsForFixtures(context);

    if (forFixtures == null) {
      throw new Refused("it gave no list of tools for fixtures");
    }

    long offered = (long) forEveryCaller.size() + forFixtures.size();

    if (offered > PluginHost.MAX_TOOLS) {
      throw new Refused(
          "it has " + offered + " tools; at most " + PluginHost.MAX_TOOLS + " are served");
    }

    List<SwingTools.Tool> served = new ArrayList<>();
    Set<String> names = new HashSet<>();

    // Each as whatever it is, and not as its list says: taken out as the list's type, a tool of
    // the other kind would fail here with no word of why.
    for (Object given : forEveryCaller) {
      served.add(served(plugin, id, given, false, names));
    }

    for (Object given : forFixtures) {
      served.add(served(plugin, id, given, true, names));
    }

    return served;
  }

  /**
   * One tool of a plugin's as it is served, held to the rules.
   *
   * @param given what the plugin gave: a tool of either kind, or by an unchecked cast anything.
   * @param givenForFixtures whether the plugin gave it among its tools for fixtures alone.
   * @param names the served names of the plugin's tools so far, which gains this one.
   */
  private SwingTools.Tool served(
      AgentPlugin plugin,
      String id,
      @Nullable Object given,
      boolean givenForFixtures,
      Set<String> names)
      throws Refused {

    boolean isForFixtures = given instanceof AgentTool.ForFixtures;

    AgentTool tool =
        given instanceof AgentTool.ForFixtures forFixtures
            ? asHeld(forFixtures)
            : given instanceof AgentTool forEveryCaller ? forEveryCaller : null;

    if (given != null && tool == null) {
      throw new Refused("one of the tools it gave is no tool of either kind");
    }

    String name = tool != null ? tool.name() : null;

    if (!PluginSchemas.isValidName(name)) {
      throw new Refused(
          "a tool's name is not a lower-case letter followed by letters, digits and "
              + "underscores, 32 characters at most");
    }

    String servedAs = Tools.servedAs(id, name);

    if (!names.add(servedAs) || builtInTools.contains(servedAs)) {
      throw new Refused("its tool " + servedAs + " has the name of a tool that is served already");
    }

    SwingTools.Tool hasTheName = served(servedAs);

    if (hasTheName != null) {
      String why = "its tool " + servedAs + " has the name of a tool that is served already";

      // What is said of a refusal is said to every caller. Where the tool that has the name is for
      // fixtures alone, most of them have no tool of that name, and are not told that there is one.
      throw hasTheName.forFixtures()
          ? new Refused(why, "one of its tools has the name of a tool that is served already")
          : new Refused(why);
    }

    if (isForFixtures != givenForFixtures) {
      throw new Refused(
          "its tool "
              + servedAs
              + (givenForFixtures
                  ? " was given among its tools for fixtures alone, and is not of that kind"
                  : " is for fixtures alone, and was given among its tools for every caller"));
    }

    String description = tool.description();
    long timeoutMs = tool.timeoutMillis();

    if (description == null || description.isBlank()) {
      throw new Refused("its tool " + servedAs + " has no description");
    }

    if (timeoutMs < 1 || timeoutMs > Bounds.TIMEOUT_MS.maximum()) {
      throw new Refused(
          "its tool "
              + servedAs
              + " may take "
              + timeoutMs
              + " ms; a call takes from 1 to "
              + Bounds.TIMEOUT_MS.maximum());
    }

    Map<String, Object> published = PluginSchemas.sanitizeSchema(tool.inputSchema(), servedAs);
    boolean readOnly = tool.readOnly();

    // What a tool's thread carries while the tool runs: the loader the plugin's own class came
    // from.
    ClassLoader pluginsOwn = plugin.getClass().getClassLoader();

    return new SwingTools.Tool(
        servedAs,
        PluginSchemas.cut(description, PluginSchemas.MAX_DESCRIPTION_CHARS),
        published,
        readOnly,
        false,
        givenForFixtures,
        arguments ->
            new SwingTools.Answer(
                call(tool, servedAs, timeoutMs, pluginsOwn, givenForFixtures, arguments.asGiven()),
                null));
  }

  /**
   * A tool for fixtures alone as the host holds every tool. Past the plugin's two lists, where the
   * kinds must not be taken for each other, both are held to the same rules and carried out the
   * same way. What comes of this never leaves the host.
   */
  private static AgentTool asHeld(AgentTool.ForFixtures tool) {
    return new AgentTool() {

      @Override
      public String name() {
        return tool.name();
      }

      @Override
      public String description() {
        return tool.description();
      }

      @Override
      public Map<String, Object> inputSchema() {
        return tool.inputSchema();
      }

      @Override
      public boolean readOnly() {
        return tool.readOnly();
      }

      @Override
      public long timeoutMillis() {
        return tool.timeoutMillis();
      }

      @Override
      public Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException {
        return tool.call(arguments);
      }
    };
  }

  /** The tool of a plugin's that is served under a name, or null if none is. */
  private SwingTools.@Nullable Tool served(String name) {
    for (SwingTools.Tool tool : tools) {
      if (tool.name().equals(name)) {
        return tool;
      }
    }

    return null;
  }

  /** Calls a plugin's tool, bounded, and holds what it returns to what an answer may be. */
  private Map<String, Object> call(
      AgentTool tool,
      String servedAs,
      long timeoutMs,
      @Nullable ClassLoader pluginsOwn,
      boolean forFixtures,
      Map<String, Object> arguments)
      throws ToolException {

    Map<String, Object> result =
        driver.callPluginTool(
            servedAs,
            timeoutMs,
            pluginsOwn,
            forFixtures,
            () -> {
              try {
                return tool.call(arguments);
              } catch (AgentToolException e) {
                throw asTheAgents(e);
              }
            });

    if (result == null) {
      throw new ToolException(
          ToolException.Code.INTERNAL, "the plugin's tool " + servedAs + " returned nothing");
    }

    return result;
  }

  private static ToolException asTheAgents(AgentToolException e) {
    ToolException.Code code;

    try {
      code = ToolException.Code.valueOf(String.valueOf(e.code()).toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      code = ToolException.Code.INTERNAL;
    }

    return new ToolException(
        code, PluginSchemas.cut(String.valueOf(e.getMessage()), Bounds.TEXT_MAX_CHARS));
  }

  /** What a plugin's tools are offered. */
  private final class Context implements AgentContext {

    @Override
    public @Nullable Component resolve(String ref) {
      return ref != null ? driver.componentOf(ref) : null;
    }

    @Override
    public String refOf(Component component) {
      return driver.refOf(component);
    }

    @Override
    public <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMillis)
        throws AgentToolException {

      try {
        return driver.onEventThread(
            () -> {
              try {
                return work.call();
              } catch (AgentToolException e) {
                throw asTheAgents(e);
              }
            },
            timeoutMillis);
      } catch (ToolException e) {
        throw new AgentToolException(e.code().wire(), String.valueOf(e.getMessage()));
      }
    }
  }
}
