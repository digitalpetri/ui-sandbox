package com.digitalpetri.swingagent.plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * Where code of the application's hands the agent a plugin.
 *
 * <p>This is for a plugin that lives in a class loader the agent can't guess, such as one module's
 * own. A plugin in a jar of the agent's plugin directory needs no call: the agent finds it there.
 *
 * <p>A call costs nothing and waits for nothing. Where no agent is in the JVM the plugin is kept
 * and never asked anything.
 */
public final class AgentPlugins {

  private static final List<AgentPlugin> REGISTERED = new ArrayList<>();

  private static @Nullable Consumer<AgentPlugin> agent;

  private AgentPlugins() {}

  /**
   * Hands the agent a plugin. It may be called from any thread, the event thread included, before
   * the agent has started or after. The agent takes the plugin in on a thread of its own, so this
   * returns at once.
   */
  public static void register(AgentPlugin plugin) {
    if (plugin == null) {
      throw new NullPointerException("plugin");
    }

    Consumer<AgentPlugin> taker;

    synchronized (REGISTERED) {
      REGISTERED.add(plugin);

      taker = agent;
    }

    if (taker != null) {
      taker.accept(plugin);
    }
  }

  /**
   * For the agent, once: says who takes the plugins. Those registered before are handed over in the
   * order in which they came, and each later one as it comes.
   *
   * @param taker takes a plugin. It must return at once and throw nothing.
   * @return ends the connection, for an agent that stops serving. Inside an application none does.
   * @throws IllegalStateException if an agent is connected: there is one agent in a JVM.
   */
  public static Runnable connect(Consumer<AgentPlugin> taker) {
    if (taker == null) {
      throw new NullPointerException("taker");
    }

    List<AgentPlugin> before;

    synchronized (REGISTERED) {
      if (agent != null) {
        throw new IllegalStateException("an agent has taken the plugins of this JVM already");
      }

      agent = taker;
      before = new ArrayList<>(REGISTERED);
    }

    before.forEach(taker);

    return () -> {
      synchronized (REGISTERED) {
        if (agent == taker) {
          agent = null;
        }
      }
    };
  }
}
