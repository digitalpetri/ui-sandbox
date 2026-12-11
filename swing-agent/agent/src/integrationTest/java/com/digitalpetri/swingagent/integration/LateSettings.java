package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.digitalpetri.swingagent.testing.AgentClient;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs the probe as an application that makes its settings late: a second after its UI is up, as
 * one does that shows a splash screen first. By then the agent, if there is one, is serving, every
 * tool has been called, and clients have misbehaved in every way the server has an answer to.
 *
 * <p>The application sets its time zone and where its logging is configured. Each is read once, by
 * whoever asks first, so whatever asked before the application got to them settled them for good.
 * The probe traps each way that can happen and reports what it found.
 */
final class LateSettings {

  static final String TIME_ZONE = "Pacific/Kiritimati";
  static final String LOG_LEVEL = "FINEST";

  private static final String TOKEN = "secret";
  private static final long SPLASH_MS = 1000;

  private LateSettings() {}

  /**
   * What the application found when it came to make its settings, and what came of them.
   *
   * @param logging {@code untouched}, or the thread that initialized {@code java.util.logging} and
   *     its stack.
   * @param timeZone {@code unset}, or the default time zone someone had already asked for.
   * @param propertiesSet the system properties set or changed since the application's {@code main}
   *     began.
   * @param mbeanServers how many MBean servers exist; the platform's is one if anything created it.
   * @param zoneAfter the default time zone once the application had set its own.
   * @param levelAfter the root logger's level once the application had named its configuration.
   * @param loadedBefore every class the JVM had loaded when the application began to make its
   *     settings. A class of the JDK that reads a setting once reads it when it is first used, so
   *     one that is here has read it.
   */
  record Found(
      String logging,
      String timeZone,
      List<String> propertiesSet,
      int mbeanServers,
      String zoneAfter,
      String levelAfter,
      Set<String> loadedBefore) {}

  /**
   * @param name names the probe's files.
   * @param window whether the application shows a real window, which needs a display.
   * @param agent whether the agent is attached. Without it, this shows what the application does by
   *     itself.
   * @param directory where to write the application's logging configuration.
   */
  static Found of(String name, boolean window, boolean agent, Path directory) throws Exception {
    Path loggingConfig =
        Files.writeString(
            directory.resolve(name + "-logging.properties"),
            ".level=" + LOG_LEVEL + "\nhandlers=\n");

    int port = ProbeProcess.freePort();

    // The JVM's own record of every class it loads, in the order it loads them.
    Path classesLoaded = directory.resolve(name + "-classes.log");

    ProbeProcess.Launch launch =
        ProbeProcess.named(name)
            .jvmArgument("-Xlog:class+load=info:file=" + classesLoaded)
            .jvmArgument("-Djava.util.logging.manager=" + Probe.RecordingLogManager.class.getName())
            .argument("--timezone", TIME_ZONE)
            .argument("--logging-config", loggingConfig)
            .argument("--settings-on-request", "yes");

    if (window) {
      launch.withWindow();
    }

    if (agent) {
      launch.serving(TOKEN, port);
    } else {
      launch.withoutAgent();
    }

    try (ProbeProcess probe = launch.start()) {
      probe.awaitReady();

      long ready = System.nanoTime();

      // A request that is left half-sent for as long as the application takes to make its settings.
      Socket halfSent = null;

      if (agent) {
        probe.await("the agent to serve", () -> ProbeProcess.serves(port));

        callEveryTool(port, window);

        halfSent = misbehave(port);
      }

      // The application waits out its splash screen with the agent or without it. Without it, it
      // once made its settings at once, before its event thread had first waited for an event,
      // which loads ForkJoinPool: the run with the agent, which had waited, was charged with it.
      long sinceReadyMs = (System.nanoTime() - ready) / 1_000_000;

      Thread.sleep(Math.max(0, SPLASH_MS - sinceReadyMs));

      List<String> answer = probe.ask("make-settings");

      if (halfSent != null) {
        halfSent.close();
      }

      if (window) {
        probe.ask("dispose");
      }

      probe.finish();

      return found(answer, loadedBeforeTheSettings(classesLoaded));
    }
  }

  /**
   * The classes in the JVM's record that come before the one the probe loads as it begins to make
   * its settings.
   */
  private static Set<String> loadedBeforeTheSettings(Path classesLoaded) throws IOException {
    Set<String> before = new LinkedHashSet<>();

    for (String line : Files.readAllLines(classesLoaded)) {
      // [0.123s][info][class,load] java.net.InetAddress source: jrt:/java.base
      int at = line.indexOf("] ", line.indexOf("[class,load"));
      int end = line.indexOf(" source: ");

      if (at < 0 || end < 0) {
        continue;
      }

      String loaded = line.substring(at + 2, end);

      if (loaded.equals(Probe.SettingsBegin.class.getName())) {
        return before;
      }

      before.add(loaded);
    }

    throw new AssertionError("the probe never began to make its settings: " + classesLoaded);
  }

  /** Every tool once, and against a window each doing its real work on the event thread. */
  private static void callEveryTool(int port, boolean window) {
    Map<String, Object> frame = Map.of("role", "frame");
    Map<String, Object> count = Map.of("role", "button", "text", "Count");

    List<AgentClient.Result> results = new ArrayList<>();

    try (AgentClient agent = AgentClient.connect(port, TOKEN)) {
      results.add(agent.call("observe", Map.of()));
      results.add(agent.call("locate", Map.of("query", frame)));
      results.add(agent.call("describe", Map.of("query", count)));
      results.add(agent.call("perform", Map.of("action", "click", "query", count)));
      results.add(agent.call("settle", Map.of("quiet_ms", 10)));
      results.add(agent.call("read", Map.of("query", Map.of("name", "counted"))));
      results.add(agent.call("screenshot", Map.of("query", frame)));

      // And one the schema turns down, which takes another way through the libraries.
      agent.call("locate", Map.of("query", frame, "limit", 501));
    }

    if (window) {
      // With a window to work on, every one of them succeeded.
      assertEquals(
          List.of(),
          results.stream()
              .filter(AgentClient.Result::isError)
              .map(AgentClient.Result::text)
              .toList());
    }
  }

  /**
   * What no client should send, each of which takes another way through the server the agent is
   * built on: what is no HTTP, a HEAD, a request cut off in its headers and one cut off in its
   * body, an answer nobody reads, and a request left half-sent.
   *
   * @return the connection of the request left half-sent, for the caller to close when it is done.
   */
  private static Socket misbehave(int port) throws IOException {
    String authorized = "Host: x\r\nAuthorization: Bearer " + TOKEN + "\r\n";

    ProbeProcess.raw(port, "this is not a request\r\n\r\n");
    ProbeProcess.raw(port, "HEAD /mcp HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");
    ProbeProcess.raw(port, "GET /mcp HTTP/1.1\r\n" + authorized + "Connection: close\r\n\r\n");

    for (String cutShort :
        List.of(
            "POST /mcp HTTP/1.1\r\nHost: x\r\nContent-Le",
            "POST /mcp HTTP/1.1\r\n" + authorized + "Content-Length: 500\r\n\r\n{\"jsonrpc\":")) {

      try (Socket cut = new Socket("127.0.0.1", port)) {
        cut.getOutputStream().write(cutShort.getBytes(StandardCharsets.ISO_8859_1));
        cut.getOutputStream().flush();

        // Reset, as when a client dies.
        cut.setSoLinger(true, 0);
      }
    }

    // The list of tools, asked for and never read.
    String list =
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":{"
            + "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}";

    try (Socket unread = new Socket("127.0.0.1", port)) {
      unread
          .getOutputStream()
          .write(
              ("POST /mcp HTTP/1.1\r\n"
                      + authorized
                      + "MCP-Protocol-Version: 2026-07-28\r\n"
                      + "Mcp-Method: tools/list\r\n"
                      + "Content-Type: application/json\r\n"
                      + "Content-Length: "
                      + list.length()
                      + "\r\n\r\n"
                      + list)
                  .getBytes(StandardCharsets.ISO_8859_1));
      unread.getOutputStream().flush();
      unread.setSoLinger(true, 0);
    }

    Socket halfSent = new Socket("127.0.0.1", port);

    halfSent
        .getOutputStream()
        .write(("POST /mcp HTTP/1.1\r\n" + authorized).getBytes(StandardCharsets.ISO_8859_1));
    halfSent.getOutputStream().flush();

    return halfSent;
  }

  private static Found found(List<String> answer, Set<String> loadedBefore) {
    String logging = "";
    String timeZone = "";
    String propertiesSet = "";
    String mbeanServers = "";
    String after = "";

    for (String line : answer) {
      String[] parts = line.split("\\|", 3);

      if (parts[0].equals("before")) {
        switch (parts[1]) {
          case "logging" -> logging = parts[2];
          case "user.timezone" -> timeZone = parts[2];
          case "properties-set" -> propertiesSet = parts[2];
          case "mbean-servers" -> mbeanServers = parts[2];
          default -> throw new AssertionError("the probe said: " + line);
        }
      } else if (parts[0].equals("after")) {
        after = line.substring("after|".length());
      }
    }

    String names = propertiesSet.substring(1, propertiesSet.length() - 1);

    return new Found(
        logging,
        timeZone,
        names.isEmpty() ? List.of() : List.of(names.split(", ")),
        Integer.parseInt(mbeanServers),
        after.split("\\|")[0],
        after.split("\\|")[1],
        loadedBefore);
  }
}
