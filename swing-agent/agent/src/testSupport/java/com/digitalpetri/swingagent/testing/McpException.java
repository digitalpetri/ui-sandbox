package com.digitalpetri.swingagent.testing;

import com.fasterxml.jackson.databind.JsonNode;
import org.jspecify.annotations.Nullable;

/**
 * A request that an MCP server did not answer with a result: it refused it, or what came back could
 * not be read.
 *
 * <p>A tool that fails is not one of these. That is a result, with {@code isError} set.
 */
public final class McpException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final int status;
  private final @Nullable Integer code;
  private final transient @Nullable JsonNode data;

  McpException(String message, int status, @Nullable Integer code, @Nullable JsonNode data) {
    super(message);

    this.status = status;
    this.code = code;
    this.data = data;
  }

  McpException(String message, Throwable cause) {
    super(message, cause);

    this.status = 0;
    this.code = null;
    this.data = null;
  }

  /** The HTTP status of the answer, or 0 if there was no answer. */
  public int status() {
    return status;
  }

  /** The JSON-RPC error code, or null if the answer carried no JSON-RPC error. */
  public @Nullable Integer code() {
    return code;
  }

  /** The JSON-RPC error's {@code data}, or null if it had none. */
  public @Nullable JsonNode data() {
    return data;
  }
}
