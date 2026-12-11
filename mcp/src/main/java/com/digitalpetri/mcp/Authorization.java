package com.digitalpetri.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.jspecify.annotations.Nullable;

/** Says whether a request carries {@code Authorization: Bearer <token>}. */
final class Authorization {

  private static final String SCHEME = "Bearer ";

  private final byte[] token;

  Authorization(String token) {
    this.token = token.getBytes(StandardCharsets.UTF_8);
  }

  /** Whether an {@code Authorization} header carries the token. */
  boolean permits(@Nullable String header) {
    if (header == null || !header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      return false;
    }

    byte[] presented = header.substring(SCHEME.length()).trim().getBytes(StandardCharsets.UTF_8);

    // Constant-time, so response timing doesn't leak how much of the token matched.
    return MessageDigest.isEqual(presented, token);
  }
}
