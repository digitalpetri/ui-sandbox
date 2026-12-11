package com.digitalpetri.swingagent.integration;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A plugin that is found in a directory, and says what the thread that took it in could see.
 *
 * <p>It is in no jar of its own. A test makes a jar that holds only the line that names it, and the
 * class comes from the class path of whatever launched the application, where the tests' classes
 * are.
 */
public final class ProbePluginOfADirectory implements AgentPlugin {

  private volatile @Nullable ClassLoader carried;

  /** For {@code ServiceLoader}. */
  public ProbePluginOfADirectory() {}

  @Override
  public String id() {
    return "placed";
  }

  @Override
  public List<AgentTool> tools(AgentContext context) {
    // Asked once, on the thread that takes plugins in: what that thread carries is what a library
    // the plugin
    // uses would look through.
    carried = Thread.currentThread().getContextClassLoader();

    return List.of(
        new AgentTool() {
          @Override
          public String name() {
            return "carried";
          }

          @Override
          public String description() {
            return "Says whether the thread that took this plugin in carried a class loader that"
                + " finds a file.";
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
            ClassLoader loader = carried;
            String resource = String.valueOf(arguments.get("resource"));

            return Map.of("found", loader != null && loader.getResource(resource) != null);
          }
        });
  }
}
