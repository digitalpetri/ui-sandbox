package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A tool failure with a code a caller can branch on. */
public final class ToolException extends Exception {

  /** The reasons a tool call can fail. The wire form is the lower-case name. */
  public enum Code {
    /** No showing component matches, or the query has fewer matches than {@code nth} asks for. */
    NOT_FOUND,

    /** The query, or an item text, matches more than one and nothing says which is meant. */
    AMBIGUOUS,

    /** The ref is unknown, or its component is gone. */
    STALE_REF,

    /** The target, or the item addressed within it, is disabled. */
    DISABLED,

    /** The target is not showing, or is scrolled entirely out of view. */
    NOT_SHOWING,

    /** A modal dialog blocks the target's window. */
    BLOCKED_BY_MODAL,

    /** Another component covers the point a mouse action would hit. */
    OBSCURED,

    /** The action doesn't apply to this kind of component, or not through the requested method. */
    UNSUPPORTED,

    /** The arguments are malformed, contradictory or out of range. */
    INVALID_ARGUMENT,

    /** java.awt.Robot sent input but no matching event reached this JVM. */
    INPUT_NOT_DELIVERED,

    /** java.awt.Robot can't be created here, for example in a headless JVM. */
    ROBOT_UNAVAILABLE,

    /**
     * A real drag whose caller said that it was drag and drop before was not taken up by drag and
     * drop: at both of the agent's attempts, or at the one it could send. It says what was heard,
     * and not what became of the application.
     */
    DRAG_NOT_TAKEN_UP,

    /** The event dispatch thread didn't run the request in time. */
    EDT_TIMEOUT,

    /** The UI didn't settle before the timeout. */
    TIMEOUT,

    /** Anything else. */
    INTERNAL;

    /** The code as a tool result carries it. */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** How much of a stack an {@code internal} error carries. */
  private static final int INTERNAL_FRAMES = 6;

  /**
   * Where the agent's server begins in a stack. The frames from there on are the same for every
   * call, and they name the software that serves, which no response does.
   */
  private static final String SERVER_PACKAGE = "com.digitalpetri.swingagent.server.";

  private final Code code;
  private final Map<String, Object> details = new LinkedHashMap<>();

  private boolean mayAppear;
  private boolean nothingShowing;

  /**
   * @param code why the call failed.
   * @param message the same, for a reader.
   */
  public ToolException(Code code, String message) {
    super(message);

    this.code = code;
  }

  /**
   * Attaches a detail that helps the caller recover, such as the candidates of an ambiguous query.
   *
   * @param key the detail's name in the error object.
   * @param value the detail; a null is left out.
   * @return this exception.
   */
  public ToolException with(String key, @Nullable Object value) {
    if (value != null) {
      details.put(key, value);
    }

    return this;
  }

  /** Why the call failed. */
  public Code code() {
    return code;
  }

  /** Marks a failure that may resolve itself shortly, such as a tree node that is still loading. */
  ToolException mayAppear() {
    mayAppear = true;

    return this;
  }

  boolean isRetryable() {
    return mayAppear;
  }

  /**
   * The failure of work that was never given to the event thread, because no event thread is
   * running or nothing is displayable. Then nothing can be showing, and each tool has its own
   * answer to that.
   */
  static ToolException nothingShowing() {
    ToolException failure =
        new ToolException(
            Code.NOT_FOUND,
            "nothing is showing: the application has no event thread running or no window");

    failure.nothingShowing = true;

    return failure.with(Fields.MATCH_COUNT, 0);
  }

  boolean isNothingShowing() {
    return nothingShowing;
  }

  /**
   * The failure for anything that went wrong and has no code of its own. It keeps the cause, and
   * says where it was thrown, so that an {@code internal} error can be traced without access to the
   * application's JVM.
   *
   * @param cause what was thrown, by the agent or by the application's own components.
   * @return the failure, with the top of the cause's stack under {@code at}: the frames above the
   *     agent's server, and no more than a few.
   */
  public static ToolException internal(Throwable cause) {
    ToolException failure = new ToolException(Code.INTERNAL, String.valueOf(cause));
    failure.initCause(cause);

    List<String> frames =
        Arrays.stream(cause.getStackTrace())
            .takeWhile(frame -> !frame.getClassName().startsWith(SERVER_PACKAGE))
            .limit(INTERNAL_FRAMES)
            .map(StackTraceElement::toString)
            .toList();

    return frames.isEmpty() ? failure : failure.with(Fields.AT, frames);
  }

  /**
   * Drops a detail, for a caller it says nothing to.
   *
   * @return this exception.
   */
  ToolException without(String key) {
    details.remove(key);

    return this;
  }

  /**
   * One of the details the error carries beside its code and message; null if it has none by that
   * name.
   */
  @Nullable Object detail(String key) {
    return details.get(key);
  }

  /**
   * The error as the JSON object a tool returns: {@code {"error": {"code": ..., "message": ...,
   * ...}}}.
   */
  public Map<String, Object> toJson() {
    Map<String, Object> error = new LinkedHashMap<>();
    error.put(Fields.CODE, code.wire());
    error.put(Fields.MESSAGE, getMessage());

    // What unsupported is about: the method, where another way of asking can help, or the action,
    // where the
    // target has no such action whichever way it is asked. Whoever raises it for the method says
    // so.
    if (code == Code.UNSUPPORTED) {
      error.put(Fields.ABOUT, Fields.ACTION);
    }

    error.putAll(details);

    return Map.of(Fields.ERROR, error);
  }
}
