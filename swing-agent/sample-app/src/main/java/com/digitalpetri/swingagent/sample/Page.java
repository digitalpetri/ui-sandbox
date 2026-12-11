package com.digitalpetri.swingagent.sample;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.EventQueue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * The application's web page: the same items, setpoint, valve and clock as the window, served by
 * the application itself with the JDK's HTTP server.
 *
 * <table>
 *   <caption>What it answers</caption>
 *   <tr><td>{@code GET /}</td><td>The page.</td></tr>
 *   <tr><td>{@code GET /state}</td><td>What the application holds, as the data file has it.</td></tr>
 *   <tr><td>{@code GET /events}</td><td>The same, sent again at every change, and the clock as it advances: a
 *       stream of server-sent events that stays open.</td></tr>
 *   <tr><td>{@code POST /items}</td><td>Adds an item from the form fields {@code name}, {@code type},
 *       {@code value} and {@code enabled}.</td></tr>
 *   <tr><td>{@code POST /items/delete}</td><td>Deletes the item with the form field {@code id}.</td></tr>
 *   <tr><td>{@code POST /setpoint}</td><td>Writes the setpoint from the form field {@code value}.</td></tr>
 * </table>
 *
 * <p>A change is made on the event dispatch thread, like any other, and answered with the state
 * after it. What the application turns down is answered with the reason, in plain words.
 */
final class Page implements AutoCloseable {

  /** A form is a few short fields. */
  static final int MAX_FORM_BYTES = 16 * 1024;

  /**
   * The marks in the page between which its surfaces for gestures are, markup and script together.
   */
  private static final String GESTURES_BEGIN = "<!--gestures-->";

  private static final String GESTURES_END = "<!--end gestures-->";

  private static final int MAX_NOTED_CHARS = 80;

  /** Each open page holds a thread for as long as it is open, so there are only so many. */
  static final int MAX_STREAMS = 8;

  private static final int THREADS = MAX_STREAMS + 4;

  /**
   * How long a stream says nothing before it says that it is still there, which is how a page that
   * left is found.
   */
  private static final long STILL_HERE_MILLIS = 15_000;

  /** How long a change waits for the event dispatch thread. */
  private static final long EVENT_THREAD_WAIT_MILLIS = 5_000;

  private static final String HTML = "text/html; charset=utf-8";
  private static final String JSON = "application/json; charset=utf-8";
  private static final String TEXT = "text/plain; charset=utf-8";

  private final boolean gestures;
  private final Model model;
  private final Published published;

  private final HttpServer server;
  private final ExecutorService threads;

  private final byte[] page;

  private final AtomicInteger streams = new AtomicInteger();

  /** What a request is answered with when it is not taken: a status and the reason. */
  private static final class Refusal extends Exception {

    private static final long serialVersionUID = 1L;

    private final int status;

    Refusal(int status, String reason) {
      super(reason, null, false, false);

      this.status = status;
    }
  }

  private Page(Model model, HttpServer server, byte[] page, boolean gestures) {
    this.gestures = gestures;
    this.model = model;
    this.published = model.published();
    this.server = server;
    this.page = page;

    AtomicInteger started = new AtomicInteger();

    this.threads =
        Executors.newFixedThreadPool(
            THREADS,
            work -> {
              Thread thread = new Thread(work, "sample-page-" + started.incrementAndGet());
              thread.setDaemon(true);

              return thread;
            });
  }

  /**
   * Starts serving the page.
   *
   * @param model the application. Only its {@link Model#published()} is touched from here;
   *     everything else is asked of it on the event dispatch thread.
   * @param address where to listen. A port of 0 is any free port.
   * @throws IOException if the address can't be listened on.
   */
  static Page start(Model model, Settings.Address address) throws IOException {
    return start(model, address, false);
  }

  /**
   * @param gestures whether the page has its surfaces for gestures: a context menu, a click with a
   *     key held, something to drag and a container that scrolls. Without them the page is what it
   *     was, and takes no gesture.
   */
  static Page start(Model model, Settings.Address address, boolean gestures) throws IOException {
    byte[] page;

    try (InputStream html = Page.class.getResourceAsStream("page.html")) {
      if (html == null) {
        throw new IOException("the page is missing from the application");
      }

      page = gestures ? html.readAllBytes() : withoutGestures(html.readAllBytes());
    }

    HttpServer server =
        HttpServer.create(
            new InetSocketAddress(InetAddress.getByName(address.host()), address.port()), 0);

    Page serving = new Page(model, server, page, gestures);

    server.createContext("/", serving::handle);
    server.setExecutor(serving.threads);
    server.start();

    return serving;
  }

  /** Where the page is: the address it was given, with the port it got. */
  URI address() {
    InetSocketAddress bound = server.getAddress();
    String host = bound.getHostString();

    return URI.create(
        "http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + bound.getPort() + "/");
  }

  /** Stops serving, and ends every stream that is open. */
  @Override
  public void close() {
    server.stop(0);
    threads.shutdownNow();
  }

  private void handle(HttpExchange exchange) {
    try {
      answer(exchange);
    } catch (Refusal refusal) {
      try {
        send(exchange, refusal.status, TEXT, refusal.getMessage());
      } catch (IOException e) {
        // The client went away before it heard why.
      }
    } catch (IOException e) {
      // The client went away. There is nobody to answer.
    } catch (RuntimeException e) {
      try {
        send(exchange, 500, TEXT, "The application failed: " + e);
      } catch (IOException | RuntimeException again) {
        // The answer had begun. Closing the exchange, below, cuts it short.
      }
    } finally {
      exchange.close();
    }
  }

  private void answer(HttpExchange exchange) throws IOException, Refusal {
    String path = exchange.getRequestURI().getPath();

    switch (path) {
      case "/" -> {
        require("GET", exchange);
        send(exchange, 200, HTML, page);
      }
      case "/state" -> {
        require("GET", exchange);
        send(exchange, 200, JSON, InventoryFile.render(published.latest().state()));
      }
      case "/events" -> {
        require("GET", exchange);
        stream(exchange);
      }
      case "/items" -> {
        Map<String, String> form = form(exchange);

        change(
            exchange,
            () ->
                model.addItem(
                    form.getOrDefault("name", ""),
                    form.getOrDefault("type", Item.TYPES.get(0)),
                    form.getOrDefault("value", ""),
                    form.containsKey("enabled")));
      }
      case "/items/delete" -> {
        String id = form(exchange).getOrDefault("id", "");

        change(
            exchange,
            () -> {
              if (!model.deleteItem(id)) {
                throw new IllegalArgumentException("There is no item " + id);
              }

              return null;
            });
      }
      case "/setpoint" -> {
        String value = form(exchange).getOrDefault("value", "");

        change(
            exchange,
            () -> {
              model.writeSetpoint(value);

              return null;
            });
      }
      case "/gesture" -> {
        if (!gestures) {
          throw new Refusal(404, "There is nothing at " + path);
        }

        Map<String, String> form = form(exchange);

        String kind = form.getOrDefault("kind", "");
        String what = noted(form.getOrDefault("what", ""));
        String where = noted(form.getOrDefault("where", ""));

        change(
            exchange,
            () -> {
              model.gesture(kind, what, where);

              return null;
            });
      }
      default -> throw new Refusal(404, "There is nothing at " + path);
    }
  }

  /** What a page says of a gesture, cut to a length worth noting. */
  private static String noted(String said) {
    String trimmed = said.strip();

    return trimmed.length() <= MAX_NOTED_CHARS ? trimmed : trimmed.substring(0, MAX_NOTED_CHARS);
  }

  /**
   * The page with its surfaces for gestures taken out: everything between the two marks that
   * enclose them.
   */
  private static byte[] withoutGestures(byte[] page) {
    String html = new String(page, StandardCharsets.UTF_8);

    while (true) {
      int begins = html.indexOf(GESTURES_BEGIN);
      int ends = html.indexOf(GESTURES_END);

      if (begins < 0 || ends < begins) {
        return html.getBytes(StandardCharsets.UTF_8);
      }

      html = html.substring(0, begins) + html.substring(ends + GESTURES_END.length());
    }
  }

  private static void require(String method, HttpExchange exchange) throws Refusal {
    if (!method.equals(exchange.getRequestMethod())) {
      exchange.getResponseHeaders().set("Allow", method);

      throw new Refusal(405, "This takes a " + method);
    }
  }

  /**
   * The fields of a posted form.
   *
   * <p>A browser says which page a request came from. A change asked for by a page that is not this
   * one is turned down: any page a person has open could otherwise post to this one behind their
   * back.
   */
  private static Map<String, String> form(HttpExchange exchange) throws IOException, Refusal {
    require("POST", exchange);

    String origin = exchange.getRequestHeaders().getFirst("Origin");
    String host = exchange.getRequestHeaders().getFirst("Host");

    if (origin != null && !origin.equals("http://" + host)) {
      throw new Refusal(403, "This page takes changes only from itself");
    }

    Map<String, String> fields = new LinkedHashMap<>();

    for (String field : new String(body(exchange), StandardCharsets.UTF_8).split("&")) {
      int equals = field.indexOf('=');

      if (field.isEmpty()) {
        continue;
      }

      try {
        fields.put(
            decoded(equals < 0 ? field : field.substring(0, equals)),
            decoded(equals < 0 ? "" : field.substring(equals + 1)));
      } catch (IllegalArgumentException e) {
        throw new Refusal(400, "This is not a form");
      }
    }

    return fields;
  }

  private static String decoded(String text) {
    return URLDecoder.decode(text, StandardCharsets.UTF_8);
  }

  /** A request's body, and no more of it than a form may be. */
  private static byte[] body(HttpExchange exchange) throws IOException, Refusal {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    byte[] piece = new byte[4096];

    try (InputStream in = exchange.getRequestBody()) {
      for (int read = in.read(piece); read >= 0; read = in.read(piece)) {
        if (body.size() + read > MAX_FORM_BYTES) {
          throw new Refusal(413, "A form is at most " + MAX_FORM_BYTES + " bytes");
        }

        body.write(piece, 0, read);
      }
    }

    return body.toByteArray();
  }

  /**
   * Makes a change on the event dispatch thread, where every change to the application is made, and
   * answers with the state after it.
   */
  private void change(HttpExchange exchange, Callable<@Nullable Object> change)
      throws IOException, Refusal {
    FutureTask<Published.State> task =
        new FutureTask<>(() -> {
          change.call();

          return model.state();
        });

    EventQueue.invokeLater(task);

    try {
      Published.State state = task.get(EVENT_THREAD_WAIT_MILLIS, TimeUnit.MILLISECONDS);

      send(exchange, 200, JSON, InventoryFile.render(state));
    } catch (ExecutionException e) {
      if (e.getCause() instanceof IllegalArgumentException refused) {
        throw new Refusal(400, String.valueOf(refused.getMessage()));
      }

      throw new Refusal(500, "The application failed: " + e.getCause());
    } catch (TimeoutException e) {
      // If it has not begun, it never will: the answer must not say busy for a change that is then
      // made.
      task.cancel(false);

      throw new Refusal(503, "The application is busy");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      task.cancel(false);

      throw new Refusal(503, "The application is closing");
    }
  }

  /**
   * Tells one page of every change for as long as the page is there: the state when it changes, the
   * clock when it advances, and at long intervals nothing but that the application is still here.
   */
  private void stream(HttpExchange exchange) throws IOException, Refusal {
    if (streams.incrementAndGet() > MAX_STREAMS) {
      streams.decrementAndGet();

      throw new Refusal(503, "Too many pages are open");
    }

    try {
      // No length is given, so the answer has no end until the page goes away or the application
      // does.
      exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
      exchange.getResponseHeaders().set("Cache-Control", "no-store");
      exchange.sendResponseHeaders(200, 0);

      OutputStream out = exchange.getResponseBody();

      long revision = -1;
      long clock = -1;

      while (true) {
        Published.Seen seen = published.awaitNews(revision, clock, STILL_HERE_MILLIS);
        StringBuilder events = new StringBuilder();

        if (seen.revision() != revision) {
          events.append("event: state\n");

          // An event's data may not hold a line break, so each line of the document is a line of
          // data.
          InventoryFile.render(seen.state())
              .lines()
              .forEach(line -> events.append("data: ").append(line).append('\n'));

          events.append('\n');
        }

        if (seen.clock() != clock) {
          events.append("event: clock\ndata: ").append(seen.clock()).append("\n\n");
        }

        if (events.isEmpty()) {
          events.append(": still here\n\n");
        }

        out.write(events.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();

        revision = seen.revision();
        clock = seen.clock();
      }
    } catch (InterruptedException e) {
      // The application is closing its page.
      Thread.currentThread().interrupt();
    } finally {
      streams.decrementAndGet();
    }
  }

  private static void send(HttpExchange exchange, int status, String type, String text)
      throws IOException {
    send(exchange, status, type, text.getBytes(StandardCharsets.UTF_8));
  }

  private static void send(HttpExchange exchange, int status, String type, byte[] body)
      throws IOException {
    exchange.getResponseHeaders().set("Content-Type", type);
    exchange.getResponseHeaders().set("Cache-Control", "no-store");

    // To the JDK's server a length of 0 means that none is given, and -1 that there is no body.
    exchange.sendResponseHeaders(status, body.length > 0 ? body.length : -1);

    try (OutputStream out = exchange.getResponseBody()) {
      out.write(body);
    }
  }
}
