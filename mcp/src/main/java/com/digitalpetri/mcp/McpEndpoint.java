package com.digitalpetri.mcp;

import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.mcp.json.JsonException;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.jspecify.annotations.Nullable;

/**
 * An MCP endpoint: the tools part of the protocol's stateless revision, over its Streamable HTTP
 * transport. What is the server's own, its name, its tools and what its answers carry besides, it
 * gives as {@link Served}; reading a request, refusing one, and writing an answer or an error are
 * here, once.
 *
 * <p>Every request stands by itself. There is no handshake and no session: a request says which
 * revision it speaks, in its {@code _meta} and in a header, and is answered or refused on that
 * alone. What is answered:
 *
 * <ul>
 *   <li>{@code server/discover}: the revisions spoken, the capabilities, the server's name, version
 *       and instructions;
 *   <li>{@code tools/list}: the tools there are for the caller, in the server's order;
 *   <li>{@code tools/call}: one tool's result. A failure of the tool, a fault in its arguments
 *       included, is a result with {@code isError} set. A fault in the request itself is a JSON-RPC
 *       error;
 *   <li>{@code subscriptions/listen}: an acknowledgment that names no notification, and the end of
 *       the subscription. There is no stream to tell a client of changes on, so there is nothing to
 *       listen for.
 * </ul>
 *
 * <p>Anything else is refused the way the revision says: a method it does not have with 404, a
 * request in another revision or with headers that disagree with its body with 400, and an {@code
 * initialize} from a client of an older revision with an error that names the revision spoken here.
 *
 * <p>The order of the checks is fixed, and where the server wants a token it comes first: no
 * request is read, parsed or answered in any other way until it has shown the token. A request must
 * then come from no web page but one served from this machine ({@link #isOriginAllowed}), and name
 * this machine by its loopback name and this server's port ({@link #isHostAllowed}): a page from
 * elsewhere whose name was made to resolve here is refused either way.
 */
public final class McpEndpoint implements HttpHandler {

  /** The revision of MCP spoken here, and the only one. */
  public static final String REVISION = Mcp.REVISION;

  /**
   * The most bytes a request's body may be: what the largest real call needs. That call types
   * 100,000 characters into an application, and a client that writes every one of them as an escape
   * of six bytes sends 600,000. The rest of a call is a few hundred.
   */
  public static final int MAX_REQUEST_BYTES = 640 * 1024;

  /**
   * The most values a request may hold, unless the server says otherwise: every object, array,
   * string, number, {@code true}, {@code false} and {@code null} in it. A real call holds a few
   * dozen. Without this, a megabyte of empty objects is twenty megabytes once it is read.
   */
  public static final int MAX_REQUEST_VALUES = 1000;

  /**
   * A request of up to this many bytes is read whenever it comes. Every real call but one that
   * types a long text is far smaller.
   */
  public static final int SMALL_REQUEST_BYTES = 16 * 1024;

  /**
   * How much of a request that is refused with its body unread is read all the same, and thrown
   * away.
   *
   * <p>A connection closed on bytes that are still arriving is reset, and a reset can cost the
   * client the answer: see {@link #discardRest}. Read to its end, a refused request leaves its
   * connection as it should be and its sender hears why it was refused. That is worth some reading,
   * which holds nothing and takes no longer than the moment a refused request has. This much is as
   * large as the largest picture a tool's answer is likely to carry.
   *
   * <p>It is one rule, whether or not the caller has shown the token. The bound in size and in time
   * is the protection, and it is the same bound either way; and a caller with no token is the one
   * that most needs to hear a whole answer, since the answer is all that tells it what is wrong.
   */
  public static final int MAX_REST_BYTES = 4 * 1024 * 1024;

  // JSON-RPC's own error codes, and the three MCP adds.
  private static final int PARSE_ERROR = -32700;
  private static final int INVALID_REQUEST = -32600;
  private static final int METHOD_NOT_FOUND = -32601;
  private static final int INVALID_PARAMS = -32602;
  private static final int HEADER_MISMATCH = -32020;
  private static final int UNSUPPORTED_PROTOCOL_VERSION = -32022;

  private static final String META = Mcp.META;
  private static final String PROTOCOL_VERSION = Mcp.PROTOCOL_VERSION;
  private static final String CLIENT_INFO = Mcp.CLIENT_INFO;
  private static final String CLIENT_CAPABILITIES = Mcp.CLIENT_CAPABILITIES;
  private static final String SERVER_INFO = Mcp.SERVER_INFO;
  private static final String SUBSCRIPTION_ID = Mcp.SUBSCRIPTION_ID;
  private static final String EXTENSIONS = Mcp.EXTENSIONS;

  /**
   * How a header carries a value that plain ASCII can't: {@code =?base64?<the value's UTF-8, in
   * Base64>?=}.
   */
  private static final String ENCODED_PREFIX = "=?base64?";

  private static final String ENCODED_SUFFIX = "?=";

  /**
   * How many bytes of a picture are turned into text at a time. A multiple of three, so no padding
   * falls inside.
   */
  private static final int PICTURE_PIECE = 6144;

  private static final String JSON = "application/json";

  private static final byte[] UNAUTHORIZED =
      "{\"error\":\"unauthorized\"}".getBytes(StandardCharsets.UTF_8);

  /**
   * The answer of last resort, made ahead of need: a request that ran the JVM out of memory still
   * gets one.
   */
  private static final byte[] NO_ROOM_TO_SAY =
      "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}"
          .getBytes(StandardCharsets.UTF_8);

  /**
   * Held by the one request larger than {@link #SMALL_REQUEST_BYTES} that is being read, if there
   * is one, for as long as its bytes are in hand. Another waits for it, with the time a request has
   * to arrive.
   *
   * <p>So what reading requests may hold at one moment is a fixed amount, however many arrive
   * together: one large request, and a small one for each of the other threads.
   */
  private final Semaphore largeRequest = new Semaphore(1);

  private final String path;
  private final @Nullable Authorization authorization;
  private final Served served;
  private final int maxValues;
  private final Map<String, Object> serverInfo;

  /**
   * An endpoint whose requests hold at most {@link #MAX_REQUEST_VALUES} values.
   *
   * @param path the one path that is the endpoint.
   * @param token the bearer token every request must present, or null if a request needs none.
   * @param served what the server serves.
   */
  public McpEndpoint(String path, @Nullable String token, Served served) {
    this(path, token, served, MAX_REQUEST_VALUES);
  }

  /**
   * @param path the one path that is the endpoint.
   * @param token the bearer token every request must present, or null if a request needs none.
   * @param served what the server serves.
   * @param maxValues the most values a request may hold, for a server whose calls carry more than
   *     {@link #MAX_REQUEST_VALUES}, such as one that adds many things in one call.
   */
  public McpEndpoint(String path, @Nullable String token, Served served, int maxValues) {
    if (maxValues < 1) {
      throw new IllegalArgumentException("a request holds at least one value: " + maxValues);
    }

    this.path = path;
    this.authorization = token != null ? new Authorization(token) : null;
    this.served = served;
    this.maxValues = maxValues;

    Map<String, Object> info = new LinkedHashMap<>();
    info.put("name", served.name());
    info.put("version", served.version());

    this.serverInfo = info;
  }

  /** A request that is refused, with the HTTP status and the JSON-RPC error it is refused with. */
  private static final class Refusal extends Exception {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final int code;
    private final transient @Nullable Map<String, Object> data;

    Refusal(int status, int code, String message, @Nullable Map<String, Object> data) {
      // No stack trace: it says what to answer, not where something went wrong.
      super(message, null, false, false);

      this.status = status;
      this.code = code;
      this.data = data;
    }

    Refusal(int status, int code, String message) {
      this(status, code, message, null);
    }
  }

  /**
   * Answers a request and ends the exchange.
   *
   * @throws IOException if the exchange could not be ended as one should be. Thrown from here, it
   *     has the JDK's server close the connection, which is all that is left to do for it.
   */
  @Override
  public void handle(HttpExchange exchange) throws IOException {
    boolean ended = false;

    try {
      answer(exchange);

      ended = true;
    } catch (IOException e) {
      // The client went away, or stalled until the connection was closed on it. There is nobody to
      // answer.
    } catch (Throwable thrown) {
      // Nothing a request does may end the thread that carries it without an answer. If the answer
      // had begun, this fails and the client sees it cut short. How much of the request was read is
      // not known here, so it is ended like one that was not.
      try {
        if (!"HEAD".equals(exchange.getRequestMethod())) {
          refuse(exchange, 500, NO_ROOM_TO_SAY);
        }
      } catch (Throwable again) {
        // Not even that could be sent. The connection is closed, below, and that is the answer.
      }
    }

    try {
      // For a request that was refused with more left of it than is read and thrown away, this is
      // where the JDK's server reads a little more and closes the connection. Whoever refused the
      // request has seen to it that this takes a moment and no longer.
      exchange.close();
    } catch (RuntimeException e) {
      // What is left of the request is a body the JDK's server can't read: a chunk that says it is
      // longer than a chunk can be.
      ended = false;
    }

    if (!ended) {
      // Something went wrong somewhere in the JDK's server's own streams, and an exchange that
      // fails there can be left open for good, its connection with it. This makes the server close
      // the connection.
      throw new IOException(
          "the exchange was not ended as one should be: its connection is closed");
    }
  }

  private void answer(HttpExchange exchange) throws IOException {
    Headers headers = exchange.getRequestHeaders();

    // The token first, where the server wants one. Until a request has shown it, nothing of the
    // request is read and nothing is said of the server.
    if (authorization != null && !authorization.permits(headers.getFirst("Authorization"))) {
      exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");

      if (!"HEAD".equals(exchange.getRequestMethod())) {
        refuse(exchange, 401, UNAUTHORIZED);
      } else if (promisesNoBody(headers)) {
        send(exchange, 401, null, null);
      } else {
        // A HEAD is answered without a body, and the JDK's server ends such an answer by waiting
        // for the rest of the request before this thread has it back. A HEAD that promises a body
        // is no client's request. It is not answered, and its connection is closed.
        throw new IOException("a HEAD with no token that promises a body is not answered");
      }

      return;
    }

    Object id = null;
    boolean bodyRead = false;

    try {
      // With the token, or where none is needed, a request's body is read, within what a request
      // may be, before the request is judged any further. So an answer that has no body is only
      // ever given to a request that has been read to its end, and nothing is left for the JDK's
      // server to wait for.
      Body body = body(exchange);

      Map<String, Object> message;

      try {
        bodyRead = true;

        if (!path.equals(exchange.getRequestURI().getPath())) {
          send(exchange, 404, null, null);

          return;
        }

        // The revision has one way in: a POST. The GET and DELETE of older revisions are answered
        // as it says.
        if (!"POST".equals(exchange.getRequestMethod())) {
          exchange.getResponseHeaders().set("Allow", "POST");
          send(exchange, 405, null, null);

          return;
        }

        if (!isOriginAllowed(headers.getFirst("Origin"))) {
          send(exchange, 403, null, null);

          return;
        }

        int port = exchange.getLocalAddress().getPort();

        if (!isHostAllowed(headers.getFirst("Host"), port)) {
          throw new Refusal(
              400,
              INVALID_REQUEST,
              "Invalid request: the Host header must be localhost, 127.0.0.1 or [::1], with the"
                  + " port "
                  + port);
        }

        Workers.Turn turn = Workers.Turn.current();

        if (turn != null) {
          turn.working();
        }

        message = message(body);
      } finally {
        // Read into values, the bytes are let go of, and with them the next large request's turn.
        if (body.large) {
          largeRequest.release();
        }
      }

      if (!message.containsKey("id")) {
        // A notification. The revision has none for a client to send over HTTP, and takes them all
        // the same.
        send(exchange, 202, null, null);

        return;
      }

      id = id(message.get("id"));

      respond(exchange, headers, message, id);
    } catch (Refusal refusal) {
      byte[] error = error(id, refusal.code, refusal.getMessage(), refusal.data);

      if (bodyRead) {
        send(exchange, refusal.status, JSON, error);
      } else if (!"HEAD".equals(exchange.getRequestMethod())) {
        // Too large to be read, which its head said or its length showed.
        refuse(exchange, refusal.status, error);
      } else {
        // As for a HEAD with no token: it can't be told why without the rest of it being waited
        // for.
        throw new IOException("a HEAD that promises more than a request may be is not answered");
      }
    }
  }

  /**
   * Answers a request that is refused with its body unread: for want of the token, or for being
   * larger than a request may be.
   *
   * <p>What is left of the request is then read and thrown away: see {@link #discardRest}. That
   * waits for the client to send it, and is the one place where a client that has shown no token
   * could hold a thread without sending anything. So it is given a moment: long enough for a body
   * that is on its way, which then leaves the connection as it should be.
   *
   * <p>The moment begins once the answer has been handed to the connection, and not before. Counted
   * from the refusal, a thread that was kept from running for longer than the moment, as one is on
   * a machine with too much to do, had its connection closed before its answer had left.
   */
  private static void refuse(HttpExchange exchange, int status, byte[] body) throws IOException {
    send(exchange, status, JSON, body);

    Workers.Turn turn = Workers.Turn.current();

    // Only where the wait has an end: on one of the server's threads, whose turn is watched.
    if (turn != null) {
      turn.ending();

      discardRest(exchange);
    }
  }

  /**
   * Reads what is left of a refused request and throws it away, up to {@link #MAX_REST_BYTES} of
   * it, within the moment the turn has left.
   *
   * <p>The JDK's server does this itself when an exchange is ended, for 64 KiB, and closes the
   * connection on anything more. Closed on bytes that have not been read, a connection is reset,
   * and what the client has of the answer by then is what it keeps. Java 17 writes an answer's head
   * and its body separately, and the second write waits until the client has acknowledged the
   * first. So a client could be left holding the head of a refusal, which promises a body, and
   * nothing after it: 350 of 6000 callers that sent a megabyte with the token, eight at a time, and
   * 16 of 300 that sent 700,000 bytes with none. Most of those then saw the reset. Through the
   * JDK's own HTTP client about one in 700 saw nothing at all, on macOS, and waited for the body
   * until its own time ran out.
   *
   * <p>Read to its end, the request leaves nothing to reset: the connection goes on, and the answer
   * arrives whole.
   *
   * @throws IOException if the client stalled until the moment was over, which closes the
   *     connection, or sent what is no body.
   */
  private static void discardRest(HttpExchange exchange) throws IOException {
    InputStream rest = exchange.getRequestBody();

    byte[] thrownAway = new byte[8192];
    int left = MAX_REST_BYTES;

    try {
      while (left > 0) {
        int read = rest.read(thrownAway, 0, Math.min(thrownAway.length, left));

        if (read < 0) {
          return;
        }

        left -= read;
      }
    } catch (RuntimeException e) {
      // A body in chunks, one of which says it is longer than a chunk can be: see body().
      throw new IOException("what is left of the request is not sent as HTTP sends a body", e);
    }
  }

  /** Whether a request's head says that no body follows it. */
  private static boolean promisesNoBody(Headers headers) {
    String length = headers.getFirst("Content-Length");

    return headers.getFirst("Transfer-Encoding") == null
        && (length == null || length.trim().matches("0+"));
  }

  /**
   * Whether a request may come from a page of the origin it names. A browser names one and other
   * clients don't. Only a page served from this machine may call: one from elsewhere that reached
   * this port did it by having its own name resolve here.
   */
  public static boolean isOriginAllowed(@Nullable String origin) {
    if (origin == null) {
      return true;
    }

    try {
      String host = URI.create(origin.trim()).getHost();

      return host != null
          && (host.equalsIgnoreCase("localhost")
              || host.equals("[::1]")
              || host.matches("127(\\.\\d{1,3}){3}"));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  /**
   * Whether a request names the server as one on this machine: {@code localhost}, {@code 127.0.0.1}
   * or {@code [::1]}, with the port it listens on, as its {@code Host} header must.
   *
   * <p>A page from elsewhere whose name was made to resolve to this machine still names itself
   * there, whatever its browser says of its origin. So does every other name, and a request through
   * a port of another number, which a person did not point at this server.
   *
   * @param host the request's {@code Host} header, or null if it has none.
   * @param port the port the request came in on.
   */
  public static boolean isHostAllowed(@Nullable String host, int port) {
    if (host == null) {
      return false;
    }

    String named = host.trim();
    String suffix = ":" + port;

    if (!named.endsWith(suffix)) {
      return false;
    }

    String name = named.substring(0, named.length() - suffix.length());

    return name.equalsIgnoreCase("localhost") || name.equals("127.0.0.1") || name.equals("[::1]");
  }

  /**
   * A request's body.
   *
   * @param bytes holds the body in its first {@code length} bytes.
   * @param large whether the body is larger than {@link #SMALL_REQUEST_BYTES}, in which case
   *     whoever has it holds {@link #largeRequest} and gives it back.
   */
  private record Body(byte[] bytes, int length, boolean large) {}

  /**
   * Reads a request's body, and no more of it than a request may be.
   *
   * <p>A body whose length the head states is read into room of exactly that size. One sent in
   * chunks is read into room that doubles. Either way, room for more than a small request is made
   * only once this is the one large request being read.
   */
  private Body body(HttpExchange exchange) throws IOException, Refusal {
    Headers headers = exchange.getRequestHeaders();
    String declared = headers.getFirst("Content-Length");

    // A body sent in chunks does not say how long it is, whatever else its head says.
    long stated =
        headers.getFirst("Transfer-Encoding") != null
            ? -1
            : declared != null && declared.trim().matches("\\d{1,18}")
                ? Long.parseLong(declared.trim())
                : 0;

    if (stated > MAX_REQUEST_BYTES) {
      throw tooLarge();
    }

    // The stream is not closed here. Closed before its end, it reads on, and waits, with the time a
    // whole request has. What is left of a request that is refused is given a moment, by whoever
    // refuses it.
    InputStream in = exchange.getRequestBody();

    boolean large = false;

    try {
      byte[] bytes;
      int length = 0;

      if (stated > SMALL_REQUEST_BYTES) {
        awaitLargeRequestsTurn();

        large = true;
      }

      if (stated >= 0) {
        bytes = new byte[(int) stated];

        while (length < bytes.length) {
          int read = in.read(bytes, length, bytes.length - length);

          if (read < 0) {
            throw new IOException("the body ended before the length its head states");
          }

          length += read;
        }

        // Asked for more, the JDK's server learns that the request has been read to its end.
        in.read();
      } else {
        bytes = new byte[4096];

        while (true) {
          if (length == bytes.length) {
            if (length >= MAX_REQUEST_BYTES) {
              if (in.read() < 0) {
                break;
              }

              throw tooLarge();
            }

            if (!large && 2 * length > SMALL_REQUEST_BYTES) {
              awaitLargeRequestsTurn();

              large = true;
            }

            bytes = Arrays.copyOf(bytes, Math.min(MAX_REQUEST_BYTES, 2 * length));
          }

          int read = in.read(bytes, length, bytes.length - length);

          if (read < 0) {
            break;
          }

          length += read;
        }
      }

      return new Body(bytes, length, large);
    } catch (IOException | Refusal | RuntimeException | Error e) {
      if (large) {
        largeRequest.release();
      }

      if (e instanceof RuntimeException) {
        // A body in chunks, one of which says it is longer than a chunk can be. The JDK's server
        // takes the length as it comes and fails on it with whatever that leads to, which is no
        // IOException.
        throw new Refusal(
            400, INVALID_REQUEST, "Invalid request: its body is not sent as HTTP sends one");
      }

      throw e;
    }
  }

  /**
   * Waits until no other large request is being read. The time a request has to arrive goes on
   * running, and if it runs out here the thread is interrupted like any that takes too long to
   * read.
   */
  private void awaitLargeRequestsTurn() throws IOException {
    try {
      largeRequest.acquire();
    } catch (InterruptedException e) {
      throw new IOException("the time to send a request ran out behind other large requests");
    }
  }

  private static Refusal tooLarge() {
    return new Refusal(
        413,
        INVALID_REQUEST,
        "Invalid request: its body is larger than " + MAX_REQUEST_BYTES + " bytes");
  }

  /** A body as the one JSON-RPC message it must be. */
  private Map<String, Object> message(Body body) throws Refusal {
    Object parsed;

    try {
      parsed = Json.parse(body.bytes, body.length, maxValues);
    } catch (JsonException e) {
      if (e.holdsTooMuch()) {
        throw new Refusal(
            413, INVALID_REQUEST, "Invalid request: it holds more than " + maxValues + " values");
      }

      throw new Refusal(400, PARSE_ERROR, "Parse error: " + e.getMessage());
    }

    if (!(parsed instanceof Map<?, ?> object)) {
      throw new Refusal(
          400, INVALID_REQUEST, "Invalid request: the body is one JSON-RPC message, an object");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> message = (Map<String, Object>) object;

    if (!"2.0".equals(message.get("jsonrpc")) || !(message.get("method") instanceof String)) {
      throw new Refusal(
          400,
          INVALID_REQUEST,
          "Invalid request: it needs \"jsonrpc\": \"2.0\" and a method, and is no response");
    }

    return message;
  }

  /** A request's id, which is a string or an integer and never null. */
  private static Object id(@Nullable Object id) throws Refusal {
    if (id instanceof String || id instanceof Long || id instanceof BigInteger) {
      return id;
    }

    throw new Refusal(400, INVALID_REQUEST, "Invalid request: an id is a string or an integer");
  }

  private void respond(
      HttpExchange exchange, Headers headers, Map<String, Object> message, Object id)
      throws IOException, Refusal {

    String method = (String) message.get("method");
    Map<String, Object> params = object(message.get("params"));

    if (method.equals("initialize")) {
      // A client of a revision that opens with a handshake. It can't go on from an error, so the
      // error is made to say what it would need to speak.
      Object asked = params != null ? params.get("protocolVersion") : null;

      throw unsupported(
          "Unsupported protocol version: this server speaks MCP "
              + REVISION
              + " only, which has no initialize handshake; every request carries its own version",
          asked instanceof String version
              ? version
              : String.valueOf(headers.getFirst(Mcp.PROTOCOL_VERSION_HEADER)));
    }

    String version = headers.getFirst(Mcp.PROTOCOL_VERSION_HEADER);

    if (version == null) {
      throw new Refusal(
          400,
          HEADER_MISMATCH,
          "Header mismatch: the MCP-Protocol-Version header is missing. This server speaks MCP "
              + REVISION);
    }

    if (!version.equals(REVISION)) {
      throw unsupported(
          "Unsupported protocol version: this server speaks MCP " + REVISION + " only", version);
    }

    Map<String, Object> meta = params != null ? object(params.get(META)) : null;

    if (meta == null
        || !(meta.get(PROTOCOL_VERSION) instanceof String inBody)
        || !(meta.get(CLIENT_CAPABILITIES) instanceof Map)) {
      throw new Refusal(
          400,
          INVALID_PARAMS,
          "Invalid params: params._meta must carry "
              + PROTOCOL_VERSION
              + " and "
              + CLIENT_CAPABILITIES);
    }

    if (!inBody.equals(version)) {
      throw new Refusal(
          400,
          HEADER_MISMATCH,
          "Header mismatch: the MCP-Protocol-Version header says "
              + version
              + " and the body "
              + inBody);
    }

    if (!method.equals(headers.getFirst(Mcp.METHOD_HEADER))) {
      throw new Refusal(
          400,
          HEADER_MISMATCH,
          "Header mismatch: the Mcp-Method header must be the body's method, " + method);
    }

    served.beforeAnswering();

    Client client = client(meta);

    switch (method) {
      case "server/discover" -> sendResult(exchange, id, discovered(), served.discovered(client));
      case "tools/list" -> sendResult(exchange, id, listed(params, client));
      case "tools/call" -> call(exchange, headers, params, id, client);
      case "subscriptions/listen" -> listen(exchange, params, id);
      default -> throw new Refusal(404, METHOD_NOT_FOUND, "Method not found: " + method);
    }
  }

  /**
   * Who calls, as the request's {@code _meta} says. Said anew by every request, as everything about
   * a caller is: there is no session to keep it.
   */
  private static Client client(Map<String, Object> meta) {
    Map<String, Object> info = object(meta.get(CLIENT_INFO));
    Map<String, Object> capabilities = object(meta.get(CLIENT_CAPABILITIES));

    return new Client(
        info != null && info.get("name") instanceof String name ? name : null,
        info != null && info.get("version") instanceof String version ? version : null,
        capabilities != null ? capabilities : Map.of());
  }

  private static Refusal unsupported(String message, String requested) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("supported", List.of(REVISION));
    data.put("requested", requested);

    return new Refusal(400, UNSUPPORTED_PROTOCOL_VERSION, message, data);
  }

  private Map<String, Object> discovered() {
    Map<String, Object> capabilities = new LinkedHashMap<>();
    // This revision has no stream to tell a client that the tools changed on, so the server does
    // not say that it will. A server whose tools come and go says how its list stands in every
    // result, in what its answers carry besides.
    capabilities.put("tools", Map.of("listChanged", false));

    Map<String, Object> extensions = served.extensions();

    if (!extensions.isEmpty()) {
      capabilities.put(EXTENSIONS, extensions);
    }

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("supportedVersions", List.of(REVISION));
    result.put("capabilities", capabilities);
    result.put("instructions", served.instructions());

    return cacheable(result);
  }

  private Map<String, Object> listed(Map<String, Object> params, Client client) throws Refusal {
    if (params.get("cursor") != null) {
      // The list is one page, so no cursor was ever given out.
      throw new Refusal(
          400, INVALID_PARAMS, "Invalid params: the cursor is not one this server gave");
    }

    List<Object> tools = new ArrayList<>();

    for (Tool tool : served.tools(client)) {
      tools.add(tool.listed());
    }

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("tools", tools);

    return cacheable(result);
  }

  /**
   * Adds what the revision asks of every answer that a client may keep: for how long, and whether
   * to share it. The server promises nothing about how long, so a client asks again when it needs
   * to know, and the answer is for the caller alone.
   */
  private static Map<String, Object> cacheable(Map<String, Object> result) {
    result.put("ttlMs", 0);
    result.put("cacheScope", "private");

    return result;
  }

  /**
   * Calls a tool, and sends what became of the call.
   *
   * <p>A tool that is not among the caller's is a tool there is not, whether or not another caller
   * has it, and is answered as one.
   */
  private void call(
      HttpExchange exchange, Headers headers, Map<String, Object> params, Object id, Client client)
      throws IOException, Refusal {

    if (!(params.get("name") instanceof String name)) {
      throw new Refusal(400, INVALID_PARAMS, "Invalid params: tools/call needs the tool's name");
    }

    String inHeader = headers.getFirst(Mcp.NAME_HEADER);

    if (inHeader == null || !name.equals(decoded(inHeader))) {
      throw new Refusal(
          400,
          HEADER_MISMATCH,
          "Header mismatch: the Mcp-Name header must be the tool's name, " + name);
    }

    Object given = params.get("arguments");

    if (given != null && !(given instanceof Map)) {
      throw new Refusal(400, INVALID_PARAMS, "Invalid params: a tool's arguments are an object");
    }

    Map<String, Object> arguments = given != null ? object(given) : null;

    Tool tool = named(name, client);

    if (tool == null) {
      throw new Refusal(400, INVALID_PARAMS, "Unknown tool: " + name, served.unknownTool());
    }

    ToolResult result =
        called(tool, new ToolCall(arguments != null ? arguments : Map.of(), client));

    try {
      sendToolResult(exchange, id, result);
    } finally {
      // Taken whole, or its caller has gone, or its time to take it ran out: either way it is out
      // of hand.
      result.afterSending().run();
    }
  }

  /** The caller's tool of a name, or null if the caller has none of that name. */
  private @Nullable Tool named(String name, Client client) {
    for (Tool tool : served.tools(client)) {
      if (tool.name().equals(name)) {
        return tool;
      }
    }

    return null;
  }

  /**
   * What a tool's handler answers. A handler that throws has failed, as a tool does: its caller is
   * told so in a result, which a model reads. An {@link Error} is thrown on, and answered as the
   * endpoint's own fault.
   */
  private static ToolResult called(Tool tool, ToolCall call) {
    try {
      return tool.handler().call(call);
    } catch (RuntimeException e) {
      String message = e.getMessage();

      return ToolResult.error(
          "The tool failed: "
              + (message != null && !message.isBlank() ? message : e.getClass().getSimpleName()));
    }
  }

  /**
   * A header's value, which is itself or, between the marks that say so, the Base64 of its UTF-8.
   */
  private static String decoded(String header) {
    String value = header.trim();

    if (value.startsWith(ENCODED_PREFIX)
        && value.endsWith(ENCODED_SUFFIX)
        && value.length() >= 11) {
      try {
        byte[] utf8 =
            Base64.getDecoder()
                .decode(
                    value.substring(
                        ENCODED_PREFIX.length(), value.length() - ENCODED_SUFFIX.length()));

        return new String(utf8, StandardCharsets.UTF_8);
      } catch (IllegalArgumentException e) {
        // Not Base64 after all. Taken as it is, it matches no name.
      }
    }

    return value;
  }

  /**
   * Answers a request to listen for changes. The tools never change while the application runs, so
   * the answer acknowledges no kind of notification and then ends the subscription, as a server may
   * at any time. Nothing is left open and no thread waits.
   */
  private void listen(HttpExchange exchange, Map<String, Object> params, Object id)
      throws IOException, Refusal {

    if (!(params.get("notifications") instanceof Map)) {
      throw new Refusal(
          400,
          INVALID_PARAMS,
          "Invalid params: subscriptions/listen needs notifications, an object");
    }

    Map<String, Object> subscription = new LinkedHashMap<>();
    subscription.put(SUBSCRIPTION_ID, id);

    Map<String, Object> acknowledged = new LinkedHashMap<>();
    acknowledged.put(META, subscription);
    acknowledged.put("notifications", Map.of());

    Map<String, Object> notification = new LinkedHashMap<>();
    notification.put("jsonrpc", "2.0");
    notification.put("method", "notifications/subscriptions/acknowledged");
    notification.put("params", acknowledged);

    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put(SUBSCRIPTION_ID, id);
    meta.put(SERVER_INFO, serverInfo);
    meta.putAll(served.meta());

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("resultType", "complete");
    result.put(META, meta);

    Map<String, Object> ended = new LinkedHashMap<>();
    ended.put("jsonrpc", "2.0");
    ended.put("id", id);
    ended.put("result", result);

    String stream =
        "event: message\ndata: "
            + Json.write(notification)
            + "\n\nevent: message\ndata: "
            + Json.write(ended)
            + "\n\n";

    exchange.getResponseHeaders().set("X-Accel-Buffering", "no");
    exchange.getResponseHeaders().set("Cache-Control", "no-store");
    send(exchange, 200, "text/event-stream", stream.getBytes(StandardCharsets.UTF_8));
  }

  private void sendResult(HttpExchange exchange, Object id, Map<String, Object> fields)
      throws IOException {
    sendResult(exchange, id, fields, Map.of());
  }

  /**
   * @param alsoMeta what the result's {@code _meta} carries besides who answers.
   */
  private void sendResult(
      HttpExchange exchange, Object id, Map<String, Object> fields, Map<String, Object> alsoMeta)
      throws IOException {

    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put(SERVER_INFO, serverInfo);
    meta.putAll(served.meta());
    meta.putAll(alsoMeta);

    // The kind of result first, then what the method answers, then who answers.
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("resultType", "complete");
    result.putAll(fields);
    result.put(META, meta);

    Map<String, Object> response = new LinkedHashMap<>();
    response.put("jsonrpc", "2.0");
    response.put("id", id);
    response.put("result", result);

    byte[] body = Json.write(response).getBytes(StandardCharsets.UTF_8);

    send(exchange, 200, JSON, body);
  }

  /**
   * Sends what became of a tool call, straight to the connection.
   *
   * <p>The answer is never held: not as one text, and not as bytes. Each text is written as it is
   * escaped, and a picture goes out as Base64 a piece at a time from its bytes, so that the text of
   * a whole picture, a third larger than the picture itself, never exists. What the answer needs to
   * be written is in hand before its first byte is sent, and writing it allocates nothing.
   */
  private void sendToolResult(HttpExchange exchange, Object id, ToolResult result)
      throws IOException {

    List<Content> content = result.content();
    List<PictureRoom> rooms = new ArrayList<>();

    for (Content piece : content) {
      if (piece instanceof Content.Image image) {
        rooms.add(PictureRoom.forPicture(image.picture()));
      }
    }

    Iterator<PictureRoom> room = rooms.iterator();

    Map<String, Object> structured = result.structuredContent();
    String structuredText = structured != null ? Json.write(structured) : null;

    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put(SERVER_INFO, serverInfo);
    meta.putAll(served.meta());

    String who = Json.write(meta);

    Utf8Out out = new Utf8Out();

    enterWriting();

    // No length is given, so the answer goes out in chunks and its size need not be known first.
    exchange.getResponseHeaders().set("Content-Type", JSON);
    exchange.sendResponseHeaders(200, 0);

    try (OutputStream body = exchange.getResponseBody()) {
      out.to(body);

      out.append("{\"jsonrpc\":\"2.0\",\"id\":");
      Json.write(id, out);
      out.append(",\"result\":{\"resultType\":\"complete\",\"content\":[");

      for (int i = 0; i < content.size(); i++) {
        if (i > 0) {
          out.append(',');
        }

        Content item = content.get(i);

        if (item instanceof Content.Text text) {
          out.append("{\"type\":\"text\",\"text\":");
          Json.writeString(text.text(), out);
          out.append('}');
        } else if (item instanceof Content.Image image) {
          out.append("{\"type\":\"image\",\"mimeType\":");
          Json.writeString(image.mimeType(), out);
          out.append(",\"data\":\"");
          room.next().write(image.picture(), out);
          out.append("\"}");
        } else {
          throw new IllegalStateException("Unexpected content: " + item);
        }
      }

      out.append(']');

      if (structuredText != null) {
        out.append(",\"structuredContent\":").append(structuredText);
      }

      out.append(",\"isError\":").append(result.isError() ? "true" : "false");
      out.append(",\"").append(META).append("\":").append(who).append("}}");
      out.drain();
    }
  }

  /**
   * The room it takes to turn a picture into Base64 text a piece at a time, made before the answer
   * begins.
   *
   * @param piece room for one whole piece of the picture: a multiple of three bytes, so that its
   *     text ends in no padding.
   * @param last room for the picture's last bytes, which are fewer than a piece.
   * @param text room for the text of one piece.
   */
  private record PictureRoom(byte[] piece, byte[] last, byte[] text) {

    static PictureRoom forPicture(Picture picture) {
      return new PictureRoom(
          new byte[PICTURE_PIECE],
          new byte[picture.length() % PICTURE_PIECE],
          new byte[PICTURE_PIECE / 3 * 4]);
    }

    void write(Picture picture, Utf8Out out) throws IOException {
      Base64.Encoder base64 = Base64.getEncoder();

      int whole = picture.length() - last.length;

      for (int from = 0; from < whole; from += piece.length) {
        picture.copy(from, piece, piece.length);

        out.write(text, 0, base64.encode(piece, text));
      }

      if (last.length > 0) {
        picture.copy(whole, last, last.length);

        out.write(text, 0, base64.encode(last, text));
      }
    }
  }

  /**
   * A JSON-RPC error, as the body of an answer. The id is left out where the request's could not be
   * read.
   */
  private static byte[] error(
      @Nullable Object id, int code, String message, @Nullable Map<String, Object> data) {
    Map<String, Object> error = new LinkedHashMap<>();
    error.put("code", code);
    error.put("message", message);

    if (data != null) {
      error.put("data", data);
    }

    Map<String, Object> response = new LinkedHashMap<>();
    response.put("jsonrpc", "2.0");

    if (id != null) {
      response.put("id", id);
    }

    response.put("error", error);

    return Json.write(response).getBytes(StandardCharsets.UTF_8);
  }

  /**
   * Sends an answer whose body is already in hand, or one that has none.
   *
   * <p>One that has none is only ever sent to a request that has been read to its end, or that
   * promised no body: the JDK's server ends such an answer, before this returns, by waiting for
   * whatever of the request has not come.
   */
  private static void send(
      HttpExchange exchange, int status, @Nullable String contentType, byte @Nullable [] body)
      throws IOException {

    enterWriting();

    // A HEAD is answered without a body. Given one, the JDK's server writes a warning to the
    // application's logging, or to stderr, for anyone who asks.
    if (body == null || body.length == 0 || "HEAD".equals(exchange.getRequestMethod())) {
      exchange.sendResponseHeaders(status, -1);

      return;
    }

    if (contentType != null) {
      exchange.getResponseHeaders().set("Content-Type", contentType);
    }

    exchange.sendResponseHeaders(status, body.length);

    // Sent whole, and left open: the exchange is ended in one place, where a failure to end it is
    // seen.
    OutputStream out = exchange.getResponseBody();

    out.write(body);
    out.flush();
  }

  private static void enterWriting() {
    Workers.Turn turn = Workers.Turn.current();

    if (turn != null) {
      turn.writing();
    }
  }

  /** A parsed JSON object as the map it is, or null if the value is anything else. */
  @SuppressWarnings("unchecked")
  private static @Nullable Map<String, Object> object(@Nullable Object value) {
    return value instanceof Map<?, ?> ? (Map<String, Object>) value : null;
  }
}
