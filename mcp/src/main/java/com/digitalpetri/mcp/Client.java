package com.digitalpetri.mcp;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Who calls, as a request says in its {@code _meta}. Every request says it anew: there is no
 * session to keep it in.
 *
 * <p>All of it is what the client says of itself, and none of it is checked.
 *
 * @param name the name in the client's {@code clientInfo}, or null if it gave none.
 * @param version the version in the client's {@code clientInfo}, or null if it gave none.
 * @param capabilities what the client says it supports.
 */
public record Client(
    @Nullable String name, @Nullable String version, Map<String, Object> capabilities) {

  /**
   * Whether the client names an extension among its capabilities, with settings that are an object,
   * as an extension's are.
   *
   * @param extension the extension's identifier.
   */
  public boolean declares(String extension) {
    return capabilities.get(Mcp.EXTENSIONS) instanceof Map<?, ?> extensions
        && extensions.get(extension) instanceof Map;
  }
}
