package com.digitalpetri.swingagent.server;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import java.util.List;
import java.util.Map;

/**
 * A plugin whose tool says whether its thread carries the class loader this class came from.
 *
 * <p>A file of its own, and no test: a test makes this class a second time, in a class loader of
 * the test's own, as an application's module has its plugin in a class loader of its own.
 */
public final class CarriedPlugin implements AgentPlugin {

  /** For a class loader of a test's to make one with. */
  public CarriedPlugin() {}

  @Override
  public String id() {
    return "carried";
  }

  @Override
  public List<AgentTool> tools(AgentContext context) {
    return List.of(new Says());
  }

  /** Says what its thread carries while it runs. */
  public static final class Says implements AgentTool {

    @Override
    public String name() {
      return "loader";
    }

    @Override
    public String description() {
      return "Says whether this tool's thread carries the class loader of the plugin's own class.";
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
      return Map.of(
          "own",
          Thread.currentThread().getContextClassLoader() == CarriedPlugin.class.getClassLoader());
    }
  }
}
