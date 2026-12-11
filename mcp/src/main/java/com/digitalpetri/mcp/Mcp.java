package com.digitalpetri.mcp;

/**
 * The words of MCP as the endpoint speaks it and its clients call it: the revision, the headers
 * that repeat a request's body, and the keys of {@code _meta}.
 */
public final class Mcp {

  /** The revision of MCP spoken here, and the only one. */
  public static final String REVISION = "2026-07-28";

  // ---- the headers a request carries beside its body

  /** The revision a request speaks. */
  public static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";

  /** The request's method. */
  public static final String METHOD_HEADER = "Mcp-Method";

  /** A tool call's tool. */
  public static final String NAME_HEADER = "Mcp-Name";

  // ---- the keys of _meta

  /** Where a request and a result carry what is not the protocol's own. */
  public static final String META = "_meta";

  /** The revision a request speaks, in its {@code _meta}. */
  public static final String PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion";

  /** Who calls, in a request's {@code _meta}. */
  public static final String CLIENT_INFO = "io.modelcontextprotocol/clientInfo";

  /** What the caller supports, in a request's {@code _meta}. */
  public static final String CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";

  /** Who answers, in a result's {@code _meta}. */
  public static final String SERVER_INFO = "io.modelcontextprotocol/serverInfo";

  /** The subscription a stream answers, in its {@code _meta}. */
  public static final String SUBSCRIPTION_ID = "io.modelcontextprotocol/subscriptionId";

  /** Where capabilities name the extensions their side supports, each by its identifier. */
  public static final String EXTENSIONS = "extensions";

  private Mcp() {}
}
