package com.digitalpetri.swingagent.plugin;

import java.awt.Component;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/** What the agent offers a plugin's tools. */
public interface AgentContext {

  /**
   * The component behind a ref that one of the agent's tools gave, such as {@code c12}; null if the
   * ref is unknown or its component is gone. Call it on the event thread, inside {@link
   * #onEventThread}.
   */
  @Nullable Component resolve(String ref);

  /**
   * The ref of a component, so that a tool's result can name one that the agent's own tools then
   * act on. Call it on the event thread, inside {@link #onEventThread}.
   */
  String refOf(Component component);

  /**
   * Runs work on the event thread and waits for it, for no longer than it is given.
   *
   * <p>This is the agent's own hop. Work that has not begun when the time runs out is cancelled,
   * and never runs. Work that has begun is left to finish, and the caller is told that it may yet
   * take effect.
   *
   * @param work what to do there.
   * @param timeoutMillis how long to wait, 120,000 at most.
   * @return what the work returned.
   * @throws AgentToolException with the code {@code edt_timeout} if the time ran out; with the code
   *     {@code internal} if the work threw; or the work's own, if it threw one.
   */
  <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMillis)
      throws AgentToolException;
}
