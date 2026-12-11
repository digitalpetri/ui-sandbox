package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.EventQueue;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * Runs work on the event dispatch thread on behalf of a server thread, as a guest would.
 *
 * <ul>
 *   <li><b>It never starts the event thread.</b> Posting an event starts one if none is running. So
 *       this looks first, and where there is none it posts nothing: then nothing is showing either.
 *   <li><b>It bounds every wait.</b> A plain {@code invokeAndWait} would hang a tool call for as
 *       long as the event thread is stuck, or until a user closes the modal dialog an action
 *       opened.
 *   <li><b>It says what became of the work.</b> Work that had not begun when the time ran out is
 *       cancelled and never runs. Work that had begun can't be stopped, and the failure says so.
 * </ul>
 */
final class Edt {

  private static final long NESTED_LOOP_PROBE_MS = 250;

  /** The event thread's class is not public. Its name is how any code but AWT's own can know it. */
  private static final String EVENT_THREAD_CLASS = "java.awt.EventDispatchThread";

  private static volatile @Nullable Thread eventThread;
  private static volatile @Nullable ClassLoader applicationLoader;

  private Edt() {}

  /** Work that touches Swing state. */
  @FunctionalInterface
  interface Task<T extends @Nullable Object> {
    T run() throws ToolException;
  }

  /**
   * What became of an action.
   *
   * @param returned false when the action is still on the event thread's stack inside a nested
   *     event loop, which is what happens when it opens a modal dialog.
   * @param value the action's result; null unless it returned.
   */
  record Outcome<T extends @Nullable Object>(boolean returned, @Nullable T value) {}

  /**
   * The event dispatch thread, if one is running. Finding it starts nothing and asks AWT nothing:
   * it is looked for among the JVM's threads.
   */
  static @Nullable Thread running() {
    Thread known = eventThread;

    if (known != null && known.isAlive()) {
      return known;
    }

    Thread found = find();

    if (found != null) {
      applicationLoader = found.getContextClassLoader();
    }

    eventThread = found;

    return found;
  }

  static boolean isRunning() {
    return running() != null;
  }

  /**
   * The class loader the application gave its event thread. An agent thread carries this one, not
   * the agent's own, for as long as it is in AWT's hands: a thread the JDK starts on its behalf
   * inherits whichever it carries.
   */
  static @Nullable ClassLoader applicationClassLoader() {
    running();

    ClassLoader loader = applicationLoader;

    return loader != null ? loader : ClassLoader.getSystemClassLoader();
  }

  /**
   * The class loader the event thread carries at this moment, which an application may have changed
   * since the agent first saw the thread; null where no event thread runs, or it carries none.
   */
  static @Nullable ClassLoader loaderNow() {
    Thread thread = running();

    return thread != null ? thread.getContextClassLoader() : null;
  }

  private static @Nullable Thread find() {
    ThreadGroup root = Thread.currentThread().getThreadGroup();

    while (root.getParent() != null) {
      root = root.getParent();
    }

    Thread[] threads = new Thread[root.activeCount() * 2 + 16];
    int count = root.enumerate(threads, true);

    for (int i = 0; i < count; i++) {
      if (threads[i].isAlive() && threads[i].getClass().getName().equals(EVENT_THREAD_CLASS)) {
        return threads[i];
      }
    }

    return null;
  }

  /**
   * Runs {@code task} on the event thread and waits for its result.
   *
   * @throws ToolException {@code edt_timeout} if the deadline passes first, with {@code started}
   *     saying whether the task had begun; or a failure marked {@linkplain
   *     ToolException#isNothingShowing() nothing showing} if no event thread is running.
   */
  static <T extends @Nullable Object> T call(Task<T> task, Deadline deadline) throws ToolException {
    Thread thread = running();

    if (thread == null) {
      throw ToolException.nothingShowing();
    }

    if (Thread.currentThread() == thread) {
      return task.run();
    }

    Job<T> job = new Job<>(task);
    EventQueue.invokeLater(job);

    try {
      return job.get(deadline.remainingMs());
    } catch (TimeoutException e) {
      throw job.abandon(deadline);
    }
  }

  /**
   * Offers the event thread work for no longer than a time, or until something else is done,
   * whichever comes first, and goes on without it then: work that had not begun by then never runs,
   * and work that had begun is not waited for.
   *
   * <p>Unlike {@link #call}, a time that runs out is no failure, and what the work throws reaches
   * nobody: neither whoever offered it, nor the application's handler for its event thread.
   *
   * @param until ends the wait as soon as it is done, however much of the time is left. A wait
   *     whose work did not end in time can stay among its dependents until it is done, so one that
   *     outlives its waits gathers them.
   * @return what the work returned; or null where it did not end in time, threw, or no event thread
   *     is running to offer it to.
   */
  static <T> @Nullable T offer(Task<T> work, long millis, CompletableFuture<?> until) {
    Thread thread = running();

    if (thread == null || millis <= 0 || until.isDone()) {
      return null;
    }

    Job<T> job = new Job<>(work);

    if (Thread.currentThread() == thread) {
      job.run();
    } else {
      EventQueue.invokeLater(job);
    }

    try {
      return job.get(millis, until);
    } catch (TimeoutException | ToolException e) {
      job.cancel();

      return null;
    }
  }

  /**
   * Runs an action that may open a modal dialog, and so may not return until someone closes it.
   *
   * <p>Rather than wait, this notices when the event thread starts dispatching other events
   * underneath the running action, which only a nested event loop can cause, and reports the action
   * as not yet returned.
   *
   * @throws ToolException as {@link #call(Task, Deadline)}.
   */
  static <T extends @Nullable Object> Outcome<T> act(Task<T> action, Deadline deadline)
      throws ToolException {
    if (running() == null) {
      throw ToolException.nothingShowing();
    }

    Job<T> job = new Job<>(action);
    EventQueue.invokeLater(job);

    while (true) {
      try {
        return new Outcome<>(true, job.get(deadline.atMost(NESTED_LOOP_PROBE_MS)));
      } catch (TimeoutException e) {
        if (job.hasStarted() && isDispatchingUnderneath(job, deadline)) {
          return new Outcome<>(false, null);
        }

        if (deadline.hasPassed()) {
          throw job.abandon(deadline);
        }
      }
    }
  }

  /** True if the event thread runs a new event while {@code action} is still on its stack. */
  private static boolean isDispatchingUnderneath(Job<?> action, Deadline deadline) {
    Job<Boolean> probe = new Job<>(() -> true);
    EventQueue.invokeLater(probe);

    try {
      probe.get(deadline.atMost(NESTED_LOOP_PROBE_MS));

      return !action.isDone();
    } catch (TimeoutException | ToolException e) {
      probe.cancel();

      return false;
    }
  }

  /** How many frames of the event thread's stack a timeout carries. */
  private static final int STUCK_FRAMES = 8;

  /**
   * The top of the event thread's stack at this moment: where it is while it does not answer.
   * Usually that is the application's own code, in a listener that takes long or waits for
   * something, and the frames name it. Null if there is no event thread to ask.
   */
  static @Nullable List<String> whereTheEventThreadIs() {
    ThreadGroup root = Thread.currentThread().getThreadGroup();

    while (root.getParent() != null) {
      root = root.getParent();
    }

    Thread[] threads = new Thread[root.activeCount() * 2 + 16];
    int count = root.enumerate(threads, true);

    for (int i = 0; i < count; i++) {
      if (threads[i].isAlive()
          && threads[i].getClass().getName().equals("java.awt.EventDispatchThread")) {
        List<String> frames = new ArrayList<>();

        for (StackTraceElement frame : threads[i].getStackTrace()) {
          if (frames.size() == STUCK_FRAMES) {
            break;
          }

          frames.add(frame.toString());
        }

        return frames.isEmpty() ? null : frames;
      }
    }

    return null;
  }

  /**
   * One piece of work for the event thread, which runs at most once and not at all once it has been
   * cancelled. Whether it had begun when its caller gave up is settled in one step, so the two
   * can't disagree.
   */
  private static final class Job<T extends @Nullable Object> implements Runnable {

    private static final int PENDING = 0;
    private static final int STARTED = 1;
    private static final int CANCELLED = 2;

    private final Task<T> task;
    private final AtomicInteger state = new AtomicInteger(PENDING);
    private final CompletableFuture<T> result = new CompletableFuture<>();

    Job(Task<T> task) {
      this.task = task;
    }

    @Override
    public void run() {
      if (!state.compareAndSet(PENDING, STARTED)) {
        return;
      }

      try {
        result.complete(task.run());
      } catch (Throwable t) {
        // Held for the caller. Thrown on, it would reach the application's handler for its event
        // thread.
        result.completeExceptionally(t);
      }
    }

    /** Waits for the result. An interrupt counts as the wait running out. */
    T get(long millis) throws ToolException, TimeoutException {
      try {
        return result.get(millis, TimeUnit.MILLISECONDS);
      } catch (ExecutionException e) {
        throw failure(e.getCause());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();

        throw new TimeoutException();
      }
    }

    /**
     * Waits for the result, as {@link #get(long)}, but no longer than until another future is done.
     */
    T get(long millis, CompletableFuture<?> until) throws ToolException, TimeoutException {
      try {
        CompletableFuture.anyOf(result, until).get(millis, TimeUnit.MILLISECONDS);
      } catch (ExecutionException e) {
        // One of the two failed. Whether it was the work is told below.
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();

        throw new TimeoutException();
      }

      if (!result.isDone()) {
        throw new TimeoutException();
      }

      return get(0);
    }

    /** Stops the work from ever running. False if it had already begun. */
    boolean cancel() {
      return state.compareAndSet(PENDING, CANCELLED);
    }

    boolean hasStarted() {
      return state.get() == STARTED;
    }

    boolean isDone() {
      return result.isDone();
    }

    /** Gives up on the work, cancelling it if it had not begun, and says which it was. */
    ToolException abandon(Deadline deadline) {
      boolean started = !cancel();

      if (started) {
        // If a plugin's describer is what keeps the event thread, it is told, and switched off.
        Describers.aCallRanOut();
      }

      String consequence =
          started
              ? "The work had started and may still finish there; after an action, look before"
                  + " trying again."
              : "The work had not started and was cancelled.";

      return new ToolException(
              Code.EDT_TIMEOUT,
              "the event dispatch thread did not respond within "
                  + deadline.budgetMs()
                  + " ms. "
                  + consequence)
          .with("started", started)
          .with("stuckAt", whereTheEventThreadIs());
    }

    private static ToolException failure(@Nullable Throwable cause) {
      if (cause instanceof ToolException toolException) {
        return toolException;
      }

      if (cause instanceof OutOfMemoryError) {
        return new ToolException(Code.INTERNAL, "the application ran out of memory doing this");
      }

      return cause != null
          ? ToolException.internal(cause)
          : new ToolException(Code.INTERNAL, "the event thread failed without saying why");
    }
  }
}
