package com.digitalpetri.swingagent.protocol;

/**
 * The Swing agent's own words in MCP: its extension, and the keys of {@code _meta} it adds. The
 * words of MCP itself, its revision, its headers and its own keys, are the endpoint's, in {@code
 * com.digitalpetri.mcp.Mcp}.
 */
public final class Mcp {

  /**
   * The extension by which a caller says that it knows a tool's audience, and a tool says who it is
   * for. A tool that is for fixtures alone is there only for a caller that names it.
   */
  public static final String AUDIENCE = "com.digitalpetri.swingagent/audience";

  /**
   * The one audience there is besides everyone: the tools that may change the application's state,
   * which are there only for a client that declares the audience extension.
   */
  public static final String FOR_FIXTURES = "fixtures";

  /** Under this key every result of the Swing agent's says the revision of its list of tools. */
  public static final String TOOLS_REVISION = "com.digitalpetri.swingagent/tools";

  /** Under this key discovery says what the Swing agent's plugins are. */
  public static final String PLUGINS = "com.digitalpetri.swingagent/plugins";

  /** Under this key discovery says which JVM the Swing agent is in, and what it is on. */
  public static final String JVM = "com.digitalpetri.swingagent/jvm";

  private Mcp() {}
}
