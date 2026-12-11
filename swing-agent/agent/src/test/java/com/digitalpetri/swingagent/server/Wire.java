package com.digitalpetri.swingagent.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Speaks to a server over a bare socket, for what no HTTP client will send: requests that are
 * wrong, requests that stop halfway, and answers nobody reads.
 */
final class Wire {

  private Wire() {}

  /**
   * What a server answered.
   *
   * @param status the HTTP status.
   * @param headers the headers, their names in lower case.
   * @param body the body, with chunks put back together.
   * @param everything all that came, as it came.
   */
  record Answer(int status, Map<String, String> headers, String body, String everything) {}

  /**
   * A POST to the endpoint that ends the connection after its answer. It names the server as a
   * client on this machine does, by its loopback address and its port: the endpoint answers no
   * other name.
   */
  static String post(int port, @Nullable String token, String headers, String body) {
    return "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:"
        + port
        + "\r\nConnection: close\r\n"
        + (token != null ? "Authorization: Bearer " + token + "\r\n" : "")
        + headers
        + "Content-Type: application/json\r\nContent-Length: "
        + body.getBytes(StandardCharsets.UTF_8).length
        + "\r\n\r\n"
        + body;
  }

  /** Sends text as it is and reads the answer until the server closes the connection. */
  static Answer send(int port, String request) throws IOException {
    try (Socket socket = open(port)) {
      socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();

      return parse(readToEnd(socket));
    }
  }

  /**
   * Sends the head of a request and none of the body it announces, says that no more is coming, and
   * reads the answer: for a request that is answered from its head alone.
   *
   * <p>A client that goes on sending while it is turned away may find its connection closed before
   * it has read why. Stopping here takes that chance out of a test, and shows that the answer
   * waited for no body.
   */
  static Answer sendHeadOnly(int port, String head) throws IOException {
    try (Socket socket = open(port)) {
      socket.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();
      socket.shutdownOutput();

      return parse(readToEnd(socket));
    }
  }

  static Socket open(int port) throws IOException {
    Socket socket = new Socket("127.0.0.1", port);
    socket.setSoTimeout(10_000);

    return socket;
  }

  /** Everything a server sends until it closes the connection, or stops sending for ten seconds. */
  static String readToEnd(Socket socket) {
    ByteArrayOutputStream answer = new ByteArrayOutputStream();
    byte[] piece = new byte[1 << 16];

    try {
      InputStream in = socket.getInputStream();

      for (int read = in.read(piece); read >= 0; read = in.read(piece)) {
        answer.write(piece, 0, read);
      }
    } catch (IOException e) {
      // The server stopped talking or reset the connection: what came so far is the answer.
    }

    return answer.toString(StandardCharsets.UTF_8);
  }

  static Answer parse(String everything) {
    int headEnd = everything.indexOf("\r\n\r\n");

    if (!everything.startsWith("HTTP/1.1 ") || headEnd < 0) {
      return new Answer(0, Map.of(), "", everything);
    }

    String[] lines = everything.substring(0, headEnd).split("\r\n");
    Map<String, String> headers = new LinkedHashMap<>();

    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');

      headers.put(
          lines[i].substring(0, colon).toLowerCase(Locale.ROOT),
          lines[i].substring(colon + 1).trim());
    }

    String body = everything.substring(headEnd + 4);

    return new Answer(
        Integer.parseInt(lines[0].substring(9, 12)),
        headers,
        "chunked".equals(headers.get("transfer-encoding")) ? unchunked(body) : body,
        everything);
  }

  private static String unchunked(String body) {
    StringBuilder whole = new StringBuilder();
    int at = 0;

    while (at < body.length()) {
      int lineEnd = body.indexOf("\r\n", at);

      if (lineEnd < 0) {
        break;
      }

      int size = Integer.parseInt(body.substring(at, lineEnd).trim(), 16);

      if (size == 0) {
        break;
      }

      // Sizes are in bytes. What these tests read this way is ASCII, where a byte is a character.
      whole.append(body, lineEnd + 2, Math.min(body.length(), lineEnd + 2 + size));

      at = lineEnd + 2 + size + 2;
    }

    return whole.toString();
  }
}
