package com.digitalpetri.swingagent.server;

import com.digitalpetri.mcp.McpServer;
import com.digitalpetri.mcp.Workers;
import com.digitalpetri.swingagent.ui.SwingDriver;
import org.jspecify.annotations.Nullable;

/**
 * The Swing agent's MCP server: its tools, served by the shared endpoint on the JDK's own HTTP
 * server.
 *
 * <p>The bootstrap {@code Agent} calls {@link #start(String, int, int, String, String, boolean,
 * String)} reflectively, from inside the agent's own class loader, once the application's event
 * thread exists.
 *
 * <p>The server is a guest in the application's JVM. It is made of the JDK and the agent's own code
 * and nothing else, so it brings no library that could settle something of the application's. It
 * names no software in what it answers. Every thread it has is a daemon and carries the agent's
 * name. A start that fails leaves no thread behind.
 */
public final class AgentServer implements AutoCloseable {

  static final String NAME = "swing-agent";
  static final String ENDPOINT = McpServer.PATH;

  /** What the version is called where no jar says: in a test, and in a build from an IDE. */
  static final String UNRELEASED = "dev";

  private static final String INSTRUCTIONS =
      """
      Inspects and drives the Swing UI of the JVM this server runs in.

      Call observe for a tree of showing windows; every node carries a ref. Target a component by ref, or by a \
      query (name, role plus label, text) scoped to a window or a named ancestor. A query must match exactly \
      one component, or say which match it means with nth: perform, read, describe and screenshot fail with \
      a typed error rather than pick one. describe returns a component with its ancestors, which is how to \
      find the named panel that tells it apart. Call settle after an action before reading its effect. Every \
      perform result says whether it acted through the component, through synthesized AWT events, or through \
      java.awt.Robot. An argument that does not apply to a call is refused, never ignored.
      """;

  /** How many requests are read, worked on or answered at once. More than that wait their turn. */
  static final int WORKERS = 8;

  private final McpServer mcp;

  private AgentServer(McpServer mcp) {
    this.mcp = mcp;
  }

  /**
   * Starts the server, and says on stderr where it listens. The agent's entry point calls this by
   * name, with the settings it read from the environment and has already checked.
   *
   * @param host the interface to bind.
   * @param firstPort the first TCP port to try.
   * @param lastPort the last TCP port to try.
   * @param token the bearer token every request must present.
   * @param version the agent's version, as the server reports it.
   * @param ownDisplay whether the display is the application's own, and not a person's.
   * @param pluginDirectory the directory to find plugins' jars in, or null if none was named.
   * @throws Exception if no port of the range can be bound.
   */
  public static void start(
      String host,
      int firstPort,
      int lastPort,
      String token,
      String version,
      boolean ownDisplay,
      @Nullable String pluginDirectory)
      throws Exception {

    AgentConfig config = new AgentConfig(host, firstPort, lastPort, token, pluginDirectory);
    AgentServer server = open(config, new SwingDriver(ownDisplay), version);

    // Put together by hand. Formatted, the port would be written in the digits of the application's
    // locale, and formatting anything is what first asks the JDK for its locale data.
    System.err.println(
        "[swing-agent] MCP server listening on http://"
            + config.host()
            + ":"
            + server.port()
            + ENDPOINT);
  }

  /**
   * Starts a server that reports no version of its own.
   *
   * @param driver what the tools drive.
   */
  static AgentServer open(AgentConfig config, SwingDriver driver) throws Exception {
    return open(config, driver, UNRELEASED);
  }

  /**
   * Starts a server. Every thread it creates is a daemon, in the agent's thread group and named for
   * it: the agent must never keep an application's JVM alive. See {@link McpServer.Builder#start}.
   *
   * @param driver what the tools drive.
   * @param version the agent's version, as the server reports it.
   */
  static AgentServer open(AgentConfig config, SwingDriver driver, String version) throws Exception {
    return open(config, driver, version, Workers.READ_LIMIT_MS, Workers.WRITE_LIMIT_MS);
  }

  /**
   * Starts a server with time limits of a test's choosing.
   *
   * @param readLimitMs how long a client has to send a whole request.
   * @param writeLimitMs how long a client has to take the whole of an answer.
   */
  static AgentServer open(
      AgentConfig config, SwingDriver driver, String version, long readLimitMs, long writeLimitMs)
      throws Exception {

    McpServer mcp =
        McpServer.builder(NAME)
            .served(() -> served(config, driver, version))
            .host(config.host())
            .ports(config.firstPort(), config.lastPort())
            .token(config.token())
            .workers(WORKERS)
            .timeLimits(readLimitMs, writeLimitMs)
            .start();

    return new AgentServer(mcp);
  }

  /**
   * What the agent serves. It is made once the port is bound, before anything of the agent's that
   * owns a thread exists: if no port is free, the start fails and nothing is left behind.
   */
  private static SwingServed served(AgentConfig config, SwingDriver driver, String version) {
    // Who this JVM is, read once. What it is on is asked whenever a caller asks.
    Jvm identity = Jvm.current();

    PluginPoint plugins = PluginPoint.of(driver, config.pluginDirectory(), SwingTools.BUILT_IN);

    return new SwingServed(
        new SwingTools(driver, plugins),
        NAME,
        version,
        INSTRUCTIONS,
        () -> identity.described(driver.ownsDisplay()));
  }

  /**
   * The port the server listens on, which is the operating system's choice if the configuration
   * asked for 0.
   */
  int port() {
    return mcp.port();
  }

  /** How many requests are being read, worked on or answered at this moment. */
  int busy() {
    return mcp.busy();
  }

  /** Stops serving. Only tests stop a server; inside an application it lives as long as the JVM. */
  @Override
  public void close() {
    mcp.close();
  }
}
