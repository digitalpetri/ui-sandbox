package com.digitalpetri.swingagent.integration;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentPlugins;
import com.digitalpetri.swingagent.plugin.AgentTool;
import com.digitalpetri.swingagent.plugin.AgentToolException;
import java.util.List;
import java.util.Map;

/**
 * A plugin the probe registers, as an application's own code would: from the application's class
 * loader, which the agent can't guess, through the one class the two share.
 *
 * <p>It has one tool, for every caller, which says who called it.
 *
 * <p>It is a class of its own so that the probe loads it only when it is told to register. A probe
 * whose JVM has no plugin API could not load it at all.
 */
final class ProbePlugin implements AgentPlugin {

  private final String id;

  private ProbePlugin(String id) {
    this.id = id;
  }

  /** Hands the agent a plugin by that id, with one tool that says who called it. */
  static void register(String id) {
    AgentPlugins.register(new ProbePlugin(id));
  }

  @Override
  public String id() {
    return id;
  }

  @Override
  public String version() {
    return "7";
  }

  @Override
  public List<AgentTool> tools(AgentContext context) {
    return List.of(
        new AgentTool() {
          @Override
          public String name() {
            return "whoami";
          }

          @Override
          public String description() {
            return "Says which class loader the probe's plugin is in, and what it was given.";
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
          public Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException {
            if (arguments.containsKey("fail")) {
              throw new AgentToolException("not_found", String.valueOf(arguments.get("fail")));
            }

            // On the event thread, through the agent's hop: the probe has one, and no window.
            String thread = context.onEventThread(() -> Thread.currentThread().getName(), 5_000);

            return Map.of(
                "plugin", id,
                "loader",
                    String.valueOf(
                        ProbePlugin.class.getClassLoader() == Probe.class.getClassLoader()),
                "api", String.valueOf(AgentPlugins.class.getClassLoader()),
                "eventThread", thread,
                "given", arguments);
          }
        });
  }
}
