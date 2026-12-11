package com.digitalpetri.mcp;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * An MCP server: the endpoint, at {@link #PATH}, on the JDK's own HTTP server.
 *
 * <p>It is made of the JDK and this module and nothing else, so it can be a guest in someone else's
 * JVM and bring no library into it. Every thread it has is a daemon in a thread group of its own,
 * and carries the server's name. A start that fails leaves no thread behind.
 *
 * <p>A server whose tools never change:
 *
 * <pre>{@code
 * McpServer server =
 *     McpServer.builder("example")
 *         .served(() -> Served.of("example", "1.0", "Reads the example's values.", tools))
 *         .port(7840)
 *         .start();
 * }</pre>
 */
public final class McpServer implements AutoCloseable {

  /** The one path that is the endpoint. */
  public static final String PATH = "/mcp";

  /** How many requests are read, worked on or answered at once, unless a server says otherwise. */
  public static final int WORKERS = 8;

  private final HttpServer http;
  private final Workers workers;
  private final Served served;
  private final int drainSeconds;

  private McpServer(HttpServer http, Workers workers, Served served, int drainSeconds) {
    this.http = http;
    this.workers = workers;
    this.served = served;
    this.drainSeconds = drainSeconds;
  }

  /**
   * Begins a server.
   *
   * @param name the name its threads carry, and their group.
   */
  public static Builder builder(String name) {
    return new Builder(name);
  }

  /** How a server is to be made, set one thing at a time. */
  public static final class Builder {

    private final String name;

    private @Nullable Supplier<? extends Served> served;
    private String host = "127.0.0.1";
    private int firstPort = 0;
    private int lastPort = 0;
    private @Nullable String token;
    private int workers = WORKERS;
    private int maxValues = McpEndpoint.MAX_REQUEST_VALUES;
    private long readLimitMs = Workers.READ_LIMIT_MS;
    private long writeLimitMs = Workers.WRITE_LIMIT_MS;
    private int drainSeconds = 0;

    private Builder(String name) {
      this.name = name;
    }

    /**
     * What the server serves. It is made once the port is bound, so that a start that fails makes
     * nothing, and it is closed when the server stops.
     */
    public Builder served(Supplier<? extends Served> served) {
      this.served = served;

      return this;
    }

    /** The interface to bind: {@code 127.0.0.1} unless set. */
    public Builder host(String host) {
      this.host = host;

      return this;
    }

    /** One port, or 0 for one the operating system chooses, which is the default. */
    public Builder port(int port) {
      return ports(port, port);
    }

    /**
     * A range of ports, of which the server takes the first that is free. Where several servers
     * start at once with the same range, the system gives each port to one of them.
     */
    public Builder ports(int first, int last) {
      this.firstPort = first;
      this.lastPort = last;

      return this;
    }

    /**
     * The bearer token every request must present, in {@code Authorization}; or null, the default,
     * for none. A server on the loopback alone may need none: the endpoint checks every request's
     * {@code Origin} and {@code Host} either way.
     */
    public Builder token(@Nullable String token) {
      this.token = token;

      return this;
    }

    /**
     * How many requests are read, worked on or answered at once. More than that wait their turn.
     */
    public Builder workers(int workers) {
      this.workers = workers;

      return this;
    }

    /**
     * The most values a request may hold: {@link McpEndpoint#MAX_REQUEST_VALUES} unless set. A
     * server whose calls carry many things at once, such as two hundred of them to add, asks for
     * more. The size of a request is bounded whatever this is.
     */
    public Builder maxValues(int maxValues) {
      if (maxValues < 1) {
        throw new IllegalArgumentException("a request holds at least one value: " + maxValues);
      }

      this.maxValues = maxValues;

      return this;
    }

    /**
     * How long a client has to send a whole request, and to take the whole of an answer: {@link
     * Workers#READ_LIMIT_MS} and {@link Workers#WRITE_LIMIT_MS} unless set.
     */
    public Builder timeLimits(long readLimitMs, long writeLimitMs) {
      this.readLimitMs = readLimitMs;
      this.writeLimitMs = writeLimitMs;

      return this;
    }

    /**
     * How long a stop waits for the calls under way to be answered, once it has stopped listening,
     * before it closes their connections: none unless set. A server that answers a waiting call as
     * it stops, as one that denies what waits, gives it a moment, so that the answer reaches the
     * client rather than a connection cut under it. The JDK's server waits in whole seconds: a part
     * of one is a whole.
     */
    public Builder drain(Duration drain) {
      if (drain.isNegative()) {
        throw new IllegalArgumentException("a drain is no shorter than none: " + drain);
      }

      this.drainSeconds = Math.toIntExact((drain.toMillis() + 999) / 1000);

      return this;
    }

    /**
     * Starts the server.
     *
     * <p>It is made on a daemon thread of its own, in the server's thread group, whatever thread
     * calls this. The JDK's server starts its dispatcher as whatever kind of thread starts it:
     * started from an ordinary thread, the dispatcher would outlive the application's last thread
     * and keep the JVM from exiting.
     *
     * <p>If the caller is interrupted while waiting, it leaves with its interrupt status set. Any
     * server that finishes starting is closed automatically.
     *
     * @throws BindException if no port of the range could be bound, with what the system said of
     *     the last.
     * @throws IOException if the server could not be made for another reason.
     */
    public McpServer start() throws IOException {
      Supplier<? extends Served> toServe = served;

      if (toServe == null) {
        throw new IllegalStateException("nothing to serve: call served() first");
      }

      ThreadGroup threads = new ThreadGroup(name);

      var started = new CompletableFuture<McpServer>();
      Runnable start =
          () -> {
            try {
              started.complete(build(threads, toServe));
            } catch (Throwable failure) {
              // get() unwraps one CompletionException. Preserve the supplier's own exception.
              started.completeExceptionally(new CompletionException(failure));
            }
          };

      Thread builder = new Thread(threads, start, name + "-server");
      builder.setDaemon(true);
      builder.start();

      try {
        return started.get();
      } catch (InterruptedException e) {
        // Cancellation would discard a server that finishes concurrently. Close it whether
        // it is already here or the supplier is still running.
        started.thenAccept(McpServer::close);
        Thread.currentThread().interrupt();

        throw new IOException("interrupted while the server started", e);
      } catch (ExecutionException e) {
        Throwable cause = e.getCause();

        if (cause instanceof IOException failed) {
          throw failed;
        }

        if (cause instanceof RuntimeException failed) {
          throw failed;
        }

        if (cause instanceof Error failed) {
          throw failed;
        }

        throw new IOException("the server could not be started", cause);
      }
    }

    private McpServer build(ThreadGroup threads, Supplier<? extends Served> toServe)
        throws IOException {

      // The port is bound here, before anything that owns a thread exists, and before what is
      // served is made. If no port is free, the start fails and nothing is left behind.
      HttpServer http = bind();

      Workers pool = null;
      Served made = null;

      try {
        pool = new Workers(name, threads, workers, readLimitMs, writeLimitMs);
        made = toServe.get();

        // Every path that begins with one slash comes to the endpoint, so that it is the endpoint
        // that answers a request for a path that isn't there, and asks for the token first. What
        // the JDK's server takes for no path of any context it answers by itself, token or no
        // token: "//mcp" and "*" among them, and whatever is no request at all.
        http.createContext("/", new McpEndpoint(PATH, token, made, maxValues));
        http.setExecutor(pool);
        http.start();

        nameThreads(threads);

        return new McpServer(http, pool, made, drainSeconds);
      } catch (RuntimeException | Error e) {
        http.stop(0);

        if (pool != null) {
          pool.close();
        }

        if (made != null) {
          made.close();
        }

        throw e;
      }
    }

    /**
     * Binds the first port of the range that is free. Binding is how a port is taken: of two
     * servers that start at the same instant with the same range, the system gives the port to one,
     * and the other goes on to the next.
     */
    private HttpServer bind() throws IOException {
      BindException last = null;

      for (int port = firstPort; port <= lastPort; port++) {
        try {
          return HttpServer.create(new InetSocketAddress(host, port), 0);
        } catch (BindException e) {
          // Taken, by another server as likely as not. The next, then.
          last = e;
        }
      }

      String ports =
          firstPort == lastPort
              ? "port " + firstPort
              : "no port from " + firstPort + " to " + lastPort;

      throw new BindException(
          ports
              + " could "
              + (firstPort == lastPort ? "not " : "")
              + "be bound on "
              + host
              + ": "
              + (last != null ? last.getMessage() : "the range is empty"));
    }

    /**
     * Gives the server's name to the threads the JDK's server made for it, which it named itself.
     * Being in the server's group is how they are known for its own.
     */
    private void nameThreads(ThreadGroup threads) {
      Thread[] found = new Thread[threads.activeCount() + 16];
      int count = threads.enumerate(found, false);

      for (int i = 0; i < count; i++) {
        String named = found[i].getName();

        if (!named.startsWith(name + "-")) {
          found[i].setName(name + "-" + named.toLowerCase(Locale.ROOT));
        }
      }
    }
  }

  /**
   * The port the server listens on, which is the operating system's choice if it was asked for 0.
   */
  public int port() {
    return http.getAddress().getPort();
  }

  /** How many requests are being read, worked on or answered at this moment. */
  public int busy() {
    return workers.busy();
  }

  /**
   * Stops serving, and lets go of what was served: it stops listening, gives the calls under way
   * the server's drain to be answered, then closes their connections and interrupts what is left.
   */
  @Override
  public void close() {
    http.stop(drainSeconds);
    workers.close();
    served.close();
  }
}
