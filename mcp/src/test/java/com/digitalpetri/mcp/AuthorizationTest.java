package com.digitalpetri.mcp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AuthorizationTest {

  private final Authorization authorization = new Authorization("s3cret");

  // RFC 7235: an authentication scheme's name is case-insensitive, and padding is no part of the
  // token.
  @Test
  void acceptsTheTokenUnderTheBearerScheme() {
    assertTrue(authorization.permits("Bearer s3cret"));
    assertTrue(authorization.permits("bearer s3cret"), "the scheme's case does not matter");
    assertTrue(authorization.permits("Bearer  s3cret "), "nor does padding around the token");
  }

  // The token is the only thing between a caller and the application: a prefix, a longer token or
  // another case is no token.
  @Test
  void rejectsEverythingElse() {
    assertFalse(authorization.permits(null));
    assertFalse(authorization.permits(""));
    assertFalse(authorization.permits("s3cret"));
    assertFalse(authorization.permits("Basic s3cret"));
    assertFalse(authorization.permits("Bearer"));
    assertFalse(authorization.permits("Bearer S3CRET"));
    assertFalse(authorization.permits("Bearer s3cret-and-more"));
    assertFalse(authorization.permits("Bearer s3cre"));
  }
}
