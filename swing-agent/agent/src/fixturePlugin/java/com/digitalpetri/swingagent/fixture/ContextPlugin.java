package com.digitalpetri.swingagent.fixture;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A plugin whose one tool says what the thread it runs on carries as its context class loader, and
 * what that loader finds: a file of the plugin's own jar, and a class of the application's.
 *
 * <p>A library a plugin uses looks through the loader the thread carries: a resource bundle, a
 * service, a class by its name. In an application that a launcher loads in a class loader of its
 * own, the launcher's loader has neither the plugin's jar nor the application.
 */
public final class ContextPlugin implements AgentPlugin {

  /** For {@code ServiceLoader}. */
  public ContextPlugin() {}

  @Override
  public String id() {
    return "fixture";
  }

  @Override
  public List<AgentTool> tools(AgentContext context) {
    return List.of(new Context());
  }

  private static final class Context implements AgentTool {

    @Override
    public String name() {
      return "context";
    }

    @Override
    public String description() {
      return "Says what the class loader this tool's thread carries finds: a resource and a class,"
          + " by name.";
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
      String resource = String.valueOf(arguments.get("resource"));
      String className = String.valueOf(arguments.get("class"));

      ClassLoader carried = Thread.currentThread().getContextClassLoader();
      ClassLoader launchers = ClassLoader.getSystemClassLoader();

      Map<String, Object> said = new LinkedHashMap<>();
      said.put("carriesThePluginsOwn", carried == ContextPlugin.class.getClassLoader());
      said.put("resource", read(carried, resource));
      said.put("class", loads(carried, className));

      // What launched the application has neither, or the two above would say nothing.
      said.put("launcherHasTheResource", launchers.getResource(resource) != null);
      said.put(
          "launcherHasTheClass",
          launchers.getResource(className.replace('.', '/') + ".class") != null);

      return said;
    }

    /** The text of a resource as that class loader finds it, or nothing where it finds none. */
    private static String read(ClassLoader loader, String resource) {
      try (InputStream found = loader.getResourceAsStream(resource)) {
        return found == null ? "" : new String(found.readAllBytes(), StandardCharsets.UTF_8).trim();
      } catch (IOException e) {
        return "";
      }
    }

    /** Whether that class loader loads a class by its name. The class is not initialized. */
    private static boolean loads(ClassLoader loader, String className) {
      try {
        Class.forName(className, false, loader);

        return true;
      } catch (ClassNotFoundException | LinkageError e) {
        return false;
      }
    }
  }
}
