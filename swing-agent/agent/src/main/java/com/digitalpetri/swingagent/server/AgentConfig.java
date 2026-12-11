package com.digitalpetri.swingagent.server;

import org.jspecify.annotations.Nullable;

/**
 * Where the MCP server listens and what it demands from callers. The agent's entry point reads
 * these from the environment and checks them before anything else starts.
 *
 * <p>The port is one of a range, the first that is free: where every JVM of a container is given
 * the agent, each one with a UI needs a port of its own, and all of them are given the same
 * settings.
 *
 * @param host the interface to bind; {@code 0.0.0.0} binds all of them.
 * @param firstPort the first TCP port to try; 0, with a last port of 0, lets the operating system
 *     choose one.
 * @param lastPort the last TCP port to try, which is the first again where one port is meant.
 * @param token the bearer token every request must present.
 * @param pluginDirectory the directory to find plugins' jars in; null if none was named.
 */
record AgentConfig(
    String host, int firstPort, int lastPort, String token, @Nullable String pluginDirectory) {

  /** A range of ports, and no plugin directory. */
  AgentConfig(String host, int firstPort, int lastPort, String token) {
    this(host, firstPort, lastPort, token, null);
  }

  /** One port and no other. */
  AgentConfig(String host, int port, String token) {
    this(host, port, port, token);
  }
}
