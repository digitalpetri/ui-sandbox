package com.digitalpetri.swingagent.server;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.protocol.Mcp;
import com.digitalpetri.swingagent.ui.SwingDriver;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The plugin point as the server sees it: the tools plugins have added, the number that says the
 * list has changed, and what discovery says of the plugins.
 *
 * <p>Nothing here names the plugin API. The API's jar sits beside the agent's and is on the
 * bootstrap class path when it is there; when it is not, the agent serves without plugins, and no
 * class that needs the API is loaded.
 */
public interface PluginPoint {

  /** Under this key the {@code _meta} of every result says the revision of the tool list. */
  String TOOLS_KEY = Mcp.TOOLS_REVISION;

  /** Under this key the answer to {@code server/discover} says which plugins are loaded. */
  String PLUGINS_KEY = Mcp.PLUGINS;

  /**
   * The extension by which a tool can be for some callers alone, as the protocol's revision has
   * extensions: an identifier with the agent's own prefix.
   *
   * <p>It is in three places. The agent names it among its capabilities, in the answer to {@code
   * server/discover}. A client that knows a tool's audience, and keeps a tool from whoever it is
   * not for, names it among its own capabilities, in every request. And a tool that is for some
   * callers alone says which under this key, in the {@code _meta} of its entry in {@code
   * tools/list}.
   */
  String AUDIENCE_KEY = Mcp.AUDIENCE;

  /**
   * The one audience there is: the tools that may change the application's state, which are there
   * only for a client that declares the extension. A tool with no audience is for every caller.
   */
  String FOR_FIXTURES = Mcp.FOR_FIXTURES;

  /** The class of the API that says whether the API is there. */
  String API_CLASS = "com.digitalpetri.swingagent.plugin.AgentPlugins";

  /**
   * The tools plugins have added, in the order in which they came. A tool is never taken away or
   * changed.
   */
  List<SwingTools.Tool> tools();

  /** A number that starts at 1 and goes up whenever tools are added. */
  int revision();

  /**
   * What discovery says of plugins.
   *
   * @param forFixturesToo whether the caller is told of the tools that are for fixtures alone: it
   *     said that it knows a tool's audience.
   */
  Map<String, Object> described(boolean forFixturesToo);

  /** What discovery says of plugins to a caller that says nothing of a tool's audience. */
  default Map<String, Object> described() {
    return described(false);
  }

  /**
   * Called with every request: reads the plugin directory once the application has a window, and
   * only once, and after that looks, now and then, for the classes that jars of the directory wait
   * for.
   */
  void lookForTheDirectory();

  /** Stops taking plugins. Only tests stop a server. */
  void close();

  /** The revision as a result's {@code _meta} carries it. */
  default Map<String, Object> revisionAsMeta() {
    return Map.of("revision", revision());
  }

  /**
   * The plugin point of this JVM: the real one where the API is there, and otherwise one that says
   * it is not.
   *
   * @param directory the directory to find plugins in, or null if none was named.
   */
  static PluginPoint of(SwingDriver driver, @Nullable String directory, List<String> builtInTools) {
    try {
      // Asked of the agent's own class loader, whose parent is the platform's: it finds the API
      // only where
      // the JVM put the API's jar on the bootstrap class path, which is where the application finds
      // it too.
      Class.forName(API_CLASS, false, PluginPoint.class.getClassLoader());
    } catch (ClassNotFoundException | LinkageError e) {
      return absent(directory);
    }

    try {
      // By name, so that nothing above this line needs the API to load.
      return (PluginPoint)
          Class.forName("com.digitalpetri.swingagent.server.plugin.PluginHost")
              .getDeclaredConstructor(SwingDriver.class, String.class, List.class)
              .newInstance(driver, directory, builtInTools);
    } catch (ReflectiveOperationException | LinkageError e) {
      System.err.println("[swing-agent] the plugin point is off: " + e);

      return absent(directory);
    }
  }

  /** No plugin point: the API's jar is not beside the agent's. */
  static PluginPoint absent(@Nullable String directory) {
    return new PluginPoint() {
      @Override
      public List<SwingTools.Tool> tools() {
        return List.of();
      }

      @Override
      public int revision() {
        return 1;
      }

      @Override
      public Map<String, Object> described(boolean forFixturesToo) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put(Fields.API, false);
        json.put(
            Fields.DIRECTORY, directory == null ? "none" : "not read: the plugin API is not there");
        json.put(Fields.LOADED, List.of());
        json.put("waiting", List.of());
        json.put(Fields.REFUSED, List.of());

        return json;
      }

      @Override
      public void lookForTheDirectory() {}

      @Override
      public void close() {}
    };
  }
}
