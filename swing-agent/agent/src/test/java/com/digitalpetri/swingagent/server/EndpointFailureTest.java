package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.McpEndpoint;
import com.digitalpetri.swingagent.ui.SwingDriver;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What a caller gets when the endpoint itself fails: something thrown that no request should be
 * able to bring about.
 *
 * <p>No request is known to do that, which is why this test hands the endpoint an exchange that
 * fails by itself.
 */
class EndpointFailureTest {

  private final McpEndpoint endpoint =
      new McpEndpoint(
          "/mcp",
          "failure-test-token",
          new SwingServed(new SwingTools(new SwingDriver()), "swing-agent", "dev", "", Map::of));

  // The answer of last resort was taken out with every test passing: no request is known to reach
  // it, so this hands it one.
  @Test
  void whateverIsThrownInsideTheEndpointIsAnsweredAsItsOwnFaultAndTheConnectionIsClosed() {
    for (Throwable thrown :
        new Throwable[] {
          new IllegalStateException("something no request should bring about"),
          new StackOverflowError(),
          new OutOfMemoryError("Java heap space")
        }) {
      FailingExchange exchange = new FailingExchange(thrown);

      // Thrown on to the JDK's server, as an IOException, which is what makes it close the
      // connection.
      assertThrows(IOException.class, () -> endpoint.handle(exchange), String.valueOf(thrown));

      // And answered first: the answer of last resort, which was made when there was room to make
      // it.
      assertEquals(500, exchange.status, String.valueOf(thrown));
      assertEquals(
          "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}",
          exchange.sent.toString(StandardCharsets.UTF_8));
      assertEquals("application/json", exchange.responseHeaders.getFirst("Content-Type"));
      assertTrue(exchange.closed, "the exchange was left open");
    }
  }

  /**
   * An exchange that fails as soon as it is asked for its request's headers, and writes down what
   * it is sent.
   */
  private static final class FailingExchange extends HttpExchange {

    private final Throwable thrown;
    private final Headers responseHeaders = new Headers();
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();

    private int status;
    private boolean closed;

    FailingExchange(Throwable thrown) {
      this.thrown = thrown;
    }

    @Override
    public Headers getRequestHeaders() {
      if (thrown instanceof Error error) {
        throw error;
      }

      throw (RuntimeException) thrown;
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
    public void close() {
      closed = true;
    }

    @Override
    public InputStream getRequestBody() {
      return new ByteArrayInputStream(new byte[0]);
    }

    @Override
    public OutputStream getResponseBody() {
      return sent;
    }

    @Override
    public void sendResponseHeaders(int code, long length) {
      status = code;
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
