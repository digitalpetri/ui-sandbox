package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.McpEndpoint;
import com.digitalpetri.mcp.Workers;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * A thread that is kept from running, as one is on a machine with too much to do, still writes its
 * answer.
 *
 * <p>A smoke test of the agent in a container, on a machine with a load of a hundred, once got no
 * answer at all to a request with no token. The moment that the rest of a refused request is given
 * was counted from the refusal. A thread that did not get to run for longer than that moment,
 * between deciding and writing, was interrupted before its answer had left, which closes the
 * connection.
 */
class StalledWorkerTest {

  private final McpEndpoint endpoint =
      new McpEndpoint(
          "/mcp",
          "stalled-test-token",
          new SwingServed(new SwingTools(new SwingDriver()), "swing-agent", "dev", "", Map::of));

  @Test
  void aRefusalIsWrittenHoweverLongItsThreadWasKeptFromRunningAndTheMomentBeginsOnlyThen()
      throws Exception {
    // Twice the moment, lost between the headers of the answer and its body.
    Stalling exchange = new Stalling(2 * Workers.REST_LIMIT_MS);

    CountDownLatch done = new CountDownLatch(1);

    try (Workers workers =
        new Workers(
            "swing-agent", new ThreadGroup("swing-agent"), AgentServer.WORKERS, 10_000, 60_000)) {
      workers.execute(() -> {
        try {
          endpoint.handle(exchange);
        } catch (IOException e) {
          // What is left of the request never came: the connection is to be closed.
        } finally {
          done.countDown();
        }
      });

      assertTrue(done.await(20, TimeUnit.SECONDS), "the request was never let go of");
    }

    // The whole answer left, and nothing had told the thread to stop before it did.
    assertFalse(
        exchange.interruptedBeforeTheAnswerHadLeft,
        "the thread was interrupted before its answer left");
    assertEquals(401, exchange.status);
    assertEquals("{\"error\":\"unauthorized\"}", exchange.sent.toString(StandardCharsets.UTF_8));

    // Then what was left of the request had its moment, counted from there, and no longer.
    assertTrue(
        exchange.waitedForTheRestMs >= Workers.REST_LIMIT_MS - 20
            && exchange.waitedForTheRestMs < Workers.REST_LIMIT_MS + 400,
        "the rest of the request was waited for " + exchange.waitedForTheRestMs + " ms");
  }

  /**
   * A request with no token that promises a body and sends none, on a connection whose thread stops
   * running for a while in the middle of the answer. What is left of the request is waited for by
   * whoever reads it, as on a connection.
   */
  private static final class Stalling extends HttpExchange {

    private final long stallMs;

    private final Headers requestHeaders = new Headers();
    private final Headers responseHeaders = new Headers();
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();

    private volatile int status;
    private volatile boolean interruptedBeforeTheAnswerHadLeft;
    private volatile long waitedForTheRestMs = -1;

    Stalling(long stallMs) {
      this.stallMs = stallMs;

      requestHeaders.set("Content-Length", "1000");
    }

    @Override
    public void sendResponseHeaders(int code, long length) {
      status = code;

      // The thread does not run. Whatever interrupts it meanwhile is found when it next touches the
      // connection, which closes it.
      long until = System.nanoTime() + stallMs * 1_000_000;

      while (System.nanoTime() < until) {
        try {
          Thread.sleep(5);
        } catch (InterruptedException e) {
          interruptedBeforeTheAnswerHadLeft = true;

          return;
        }
      }
    }

    @Override
    public OutputStream getResponseBody() {
      return new OutputStream() {
        @Override
        public void write(int b) {
          write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
          if (Thread.currentThread().isInterrupted()) {
            interruptedBeforeTheAnswerHadLeft = true;
          }

          sent.write(bytes, offset, length);
        }
      };
    }

    @Override
    public void close() {
      // Nothing is left to wait for: the connection was closed when the wait was told to stop.
    }

    @Override
    public Headers getRequestHeaders() {
      return requestHeaders;
    }

    @Override
    public Headers getResponseHeaders() {
      return responseHeaders;
    }

    @Override
    public URI getRequestURI() {
      return URI.create("/mcp");
    }

    @Override
    public String getRequestMethod() {
      return "POST";
    }

    @Override
    public HttpContext getHttpContext() {
      throw new UnsupportedOperationException();
    }

    @Override
    public InputStream getRequestBody() {
      return new InputStream() {
        @Override
        public int read() throws IOException {
          // The rest of the request is waited for, for as long as nobody says otherwise.
          long began = System.nanoTime();

          try {
            Thread.sleep(10_000);

            return -1;
          } catch (InterruptedException e) {
            // Told to stop waiting, which closes a connection and leaves its thread interrupted.
            Thread.currentThread().interrupt();

            throw new IOException("closed by an interrupt");
          } finally {
            waitedForTheRestMs = (System.nanoTime() - began) / 1_000_000;
          }
        }
      };
    }

    @Override
    public InetSocketAddress getRemoteAddress() {
      return new InetSocketAddress("127.0.0.1", 1);
    }

    @Override
    public int getResponseCode() {
      return status;
    }

    @Override
    public InetSocketAddress getLocalAddress() {
      return new InetSocketAddress("127.0.0.1", 2);
    }

    @Override
    public String getProtocol() {
      return "HTTP/1.1";
    }

    @Override
    public Object getAttribute(String name) {
      return null;
    }

    @Override
    public void setAttribute(String name, Object value) {}

    @Override
    public void setStreams(InputStream in, OutputStream out) {}

    @Override
    public HttpPrincipal getPrincipal() {
      return null;
    }
  }
}
