package com.digitalpetri.swingagent.plugin;

/**
 * Why a plugin's tool could not do what it was asked. The caller gets it as it gets a failure of
 * one of the agent's own tools: an error with a code and a message.
 */
public final class AgentToolException extends Exception {

  private static final long serialVersionUID = 1L;

  private final String code;

  /**
   * @param code one of the agent's error codes, such as {@code not_found}, {@code invalid_argument}
   *     or {@code unsupported}. A code the agent does not have is reported as {@code internal}.
   * @param message what went wrong, for whoever called the tool.
   */
  public AgentToolException(String code, String message) {
    super(message);

    this.code = code;
  }

  /** The error code. */
  public String code() {
    return code;
  }
}
