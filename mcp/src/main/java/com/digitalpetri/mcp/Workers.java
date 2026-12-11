package com.digitalpetri.mcp;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;

/**
 * The threads that read requests and write answers, and the watch kept on them.
 *
 * <p>The JDK's HTTP server reads a request on whichever thread its executor gives it, and waits
 * there for as long as the client takes: its own time limits are system properties, which a guest
 * in an application's JVM does not set, and which are the whole JVM's. So the limits are kept here.
 * Every piece of work for the server is a {@link Turn}, and a turn that takes longer than it may to
 * read its request, or to write its answer, has its thread interrupted. A thread that is
 * interrupted while it reads from or writes to a connection closes that connection, which is how
 * the server lets go of a client that stalls.
 *
 * <p>So a client can hold a thread no longer than {@link #READ_LIMIT_MS} before it has sent a whole
 * request, token included, and no more threads exist than the server gives it, however many clients
 * there are. Each is a daemon in the server's thread group, named for the server. That holds in
 * every phase of a turn: a request that is refused for what its head says is given {@link
 * #REST_LIMIT_MS} for the rest of it to arrive, and no longer.
 */
public final class Workers implements Executor, AutoCloseable {

  /** How long a client has to send a whole request, from its first byte to the last of its body. */
  public static final long READ_LIMIT_MS = 10_000;

  /** How long a client has to take the whole of an answer. */
  public static final long WRITE_LIMIT_MS = 60_000;

  /**
   * How long the rest of a request is waited for once the request has been refused for what its
   * head says.
   *
   * <p>Not at all would be simplest, and loses answers: a connection closed on a body that is still
   * arriving is reset, and a reset can overtake the answer. Measured with no wait at all, on Java
   * 17, a caller with the wrong token and a body of 20,000 bytes read its refusal 205 times in 300.
   * A body that is on its way is here within this moment. One that was promised and never sent
   * costs a thread this long.
   */
  public static final long REST_LIMIT_MS = 100;

  private static final long WATCH_EVERY_MS = 250;
  private static final long IDLE_THREAD_SECONDS = 30;

  private static final ThreadLocal<@Nullable Turn> CURRENT = new ThreadLocal<>();

  private final Set<Turn> turns = ConcurrentHashMap.newKeySet();
  private final AtomicInteger started = new AtomicInteger();

  private final ThreadPoolExecutor pool;
  private final Thread watch;

  private final long readLimitMs;
  private final long writeLimitMs;
  private final long watchEveryMs;

  private volatile boolean closed;

  /**
   * @param name the server's name, which its threads' names begin with.
   * @param group the server's thread group, which its threads are in.
   * @param threads how many requests are read, worked on or answered at once. More than that wait
   *     their turn.
   * @param readLimitMs how long a client has to send a whole request.
   * @param writeLimitMs how long a client has to take the whole of an answer.
   */
  public Workers(String name, ThreadGroup group, int threads, long readLimitMs, long writeLimitMs) {
    this(name, group, threads, readLimitMs, writeLimitMs, WATCH_EVERY_MS);
  }

  Workers(
      String name,
      ThreadGroup group,
      int threads,
      long readLimitMs,
      long writeLimitMs,
      long watchEveryMs) {
    this.readLimitMs = readLimitMs;
    this.writeLimitMs = writeLimitMs;
    this.watchEveryMs = watchEveryMs;

    this.pool =
        new ThreadPoolExecutor(
            threads,
            threads,
            IDLE_THREAD_SECONDS,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            work -> {
              Thread thread = new Thread(group, work, name + "-http-" + started.incrementAndGet());
              thread.setDaemon(true);

              return thread;
            });
    this.pool.allowCoreThreadTimeOut(true);

    this.watch = new Thread(group, this::keepWatch, name + "-http-watch");
    this.watch.setDaemon(true);
    this.watch.start();
  }

  /** What a turn is doing, as far as its time limits go. */
  private enum Phase {
    READING,
    WORKING,
    WRITING,
    ENDING,
    OVER
  }

  /**
   * One piece of work for the server: a request read, worked on and answered, on one thread.
   *
   * <p>It begins by reading, since the JDK's server reads a request's head before the endpoint sees
   * any of it.
   */
  static final class Turn {

    private final Thread thread;
    private final Thread watch;
    private final long writeLimitMs;

    private Phase phase = Phase.READING;
    private long phaseEndsNanos;

    private Turn(Thread thread, Thread watch, long readLimitMs, long writeLimitMs) {
      this.thread = thread;
      this.watch = watch;
      this.writeLimitMs = writeLimitMs;
      this.phaseEndsNanos = System.nanoTime() + readLimitMs * 1_000_000;
    }

    /**
     * The turn the calling thread is taking, or null on a thread that is not one of the server's.
     */
    static @Nullable Turn current() {
      return CURRENT.get();
    }

    /** The request has been read whole. What follows has limits of its own, or needs none. */
    synchronized void working() {
      enter(Phase.WORKING, Long.MAX_VALUE);
    }

    /** The answer is about to be written. */
    synchronized void writing() {
      enter(Phase.WRITING, System.nanoTime() + writeLimitMs * 1_000_000);
    }

    /**
     * The request is refused for what its head says, with its body unread, and is about to be
     * answered and ended. Ending it, the JDK's server reads what is left of the request and waits
     * for it. From here that has {@link #REST_LIMIT_MS}, the answer included, which is a few bytes.
     */
    synchronized void ending() {
      enter(Phase.ENDING, System.nanoTime() + REST_LIMIT_MS * 1_000_000);

      // The watch looks again at once, so that a limit this short is kept to the millisecond.
      LockSupport.unpark(watch);
    }

    private synchronized void over() {
      enter(Phase.OVER, Long.MAX_VALUE);
    }

    private void enter(Phase next, long endsNanos) {
      phase = next;
      phaseEndsNanos = endsNanos;

      // An interrupt meant for the phase that is over, which came too late to stop it.
      Thread.interrupted();
    }

    /**
     * Interrupts the turn's thread if its phase has run out of time. Called by the watch, never by
     * the turn.
     *
     * @return how long from now the phase runs out, in nanoseconds, or a very long time if it has
     *     no limit.
     */
    private synchronized long interruptIfOverdue(long nowNanos) {
      if (phase == Phase.OVER || phase == Phase.WORKING || phaseEndsNanos == Long.MAX_VALUE) {
        return Long.MAX_VALUE;
      }

      if (nowNanos - phaseEndsNanos > 0) {
        // Once is enough: the connection is closed by it. Asked again, it would only disturb what
        // follows.
        phaseEndsNanos = Long.MAX_VALUE;

        thread.interrupt();

        return Long.MAX_VALUE;
      }

      return phaseEndsNanos - nowNanos;
    }
  }

  @Override
  public void execute(Runnable work) {
    pool.execute(() -> {
      Turn turn = new Turn(Thread.currentThread(), watch, readLimitMs, writeLimitMs);

      turns.add(turn);
      CURRENT.set(turn);

      try {
        work.run();
      } finally {
        CURRENT.remove();
        turns.remove(turn);
        turn.over();
      }
    });
  }

  private void keepWatch() {
    while (!closed) {
      long now = System.nanoTime();
      long nearest = watchEveryMs * 1_000_000;

      for (Turn turn : turns) {
        nearest = Math.min(nearest, turn.interruptIfOverdue(now));
      }

      // Until the nearest limit runs out, or a turn says that it has a short one, or it is time to
      // look again anyway.
      LockSupport.parkNanos(this, nearest + 1);

      if (Thread.interrupted()) {
        return;
      }
    }
  }

  /** How many turns are being taken at this moment. */
  public int busy() {
    return turns.size();
  }

  @Override
  public void close() {
    closed = true;

    watch.interrupt();
    pool.shutdownNow();
  }
}
