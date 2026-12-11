package com.digitalpetri.swingagent.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.util.Map;
import org.junit.jupiter.api.function.Executable;

/** Assertions about the typed errors tools fail with. */
final class Failures {

  private Failures() {}

  /**
   * Asserts that a call fails with a code.
   *
   * @return the error object a tool would return, for further assertions on its details.
   */
  static Map<?, ?> assertFails(Code code, Executable call) {
    ToolException failure = assertThrows(ToolException.class, call);

    assertEquals(code, failure.code(), failure.getMessage());

    return (Map<?, ?>) failure.toJson().get("error");
  }
}
