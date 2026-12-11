package com.digitalpetri.swingagent.sample;

import java.net.URI;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * What the application was asked to be beside its window. Read once, at startup.
 *
 * <p>Each setting is a system property or an environment variable, and the property wins. With none
 * of them the application is the window it always was: it listens nowhere, writes no file, runs no
 * clock and prints nothing.
 *
 * <table>
 *   <caption>The settings</caption>
 *   <tr><th>Property</th><th>Variable</th><th>What it switches on</th></tr>
 *   <tr><td>{@code sample.data.file}</td><td>{@code SAMPLE_DATA_FILE}</td>
 *       <td>The data file, at this path.</td></tr>
 *   <tr><td>{@code sample.data.dir}</td><td>{@code SAMPLE_DATA_DIR}</td>
 *       <td>The application's fresh data directory, where rendered MCP settings may sit.</td></tr>
 *   <tr><td>{@code sample.mcp.port}</td><td>{@code SAMPLE_MCP_PORT}</td>
 *       <td>The sample MCP server on {@code 127.0.0.1} at this port. 0 is any free port.</td></tr>
 *   <tr><td>{@code sample.echo.url}</td><td>{@code SAMPLE_ECHO_URL}</td>
 *       <td>The HTTP echo service URL; adds a Fetch Echo button to the toolbar.</td></tr>
 *   <tr><td>{@code sample.page.port}</td><td>{@code SAMPLE_PAGE_PORT}</td>
 *       <td>The page, on this port. 0 is any free port.</td></tr>
 *   <tr><td>{@code sample.page.host}</td><td>{@code SAMPLE_PAGE_HOST}</td>
 *       <td>The interface the page listens on. {@code 127.0.0.1} unless given.</td></tr>
 *   <tr><td>{@code sample.process.tab}</td><td>{@code SAMPLE_PROCESS_TAB}</td>
 *       <td>{@code on}: the Process tab, with the setpoint, the painted valve and the viewer.</td></tr>
 *   <tr><td>{@code sample.process.spare}</td><td>{@code SAMPLE_PROCESS_SPARE}</td>
 *       <td>{@code on}: the Process tab has a spare part, which a listener of the application's own
 *       drags onto a line.</td></tr>
 *   <tr><td>{@code sample.process.drags.lost}</td><td>{@code SAMPLE_PROCESS_DRAGS_LOST}</td>
 *       <td>How many drags out of each of the Process tab's sources come to nothing before one is
 *       taken up, from 0 to 9: the application has nothing to hand over for them.</td></tr>
 *   <tr><td>{@code sample.page.gestures}</td><td>{@code SAMPLE_PAGE_GESTURES}</td>
 *       <td>{@code on}: the page's surfaces for a context menu, a click with a key held, a drag and a
 *       scroll.</td></tr>
 *   <tr><td>{@code sample.reports.menu}</td><td>{@code SAMPLE_REPORTS_MENU}</td>
 *       <td>{@code on}: the Reports menu, whose summary window comes a moment after it is asked for, with an
 *       item that keeps the event thread and one that covers the window.</td></tr>
 *   <tr><td>{@code sample.clock.ms}</td><td>{@code SAMPLE_CLOCK_MS}</td>
 *       <td>The clock runs from the start, advancing every so many milliseconds.</td></tr>
 * </table>
 *
 * @param dataFile the file to keep up to date, if one was named.
 * @param dataDir the fresh data directory, if one was named.
 * @param mcpPort where to serve the sample MCP server on loopback, if a port was named.
 * @param echoUrl the HTTP echo service URL, if one was named.
 * @param page where to serve the page, if a port was named.
 * @param processTab whether the window has its Process tab.
 * @param processSpare whether the Process tab has its spare part.
 * @param dragsLost how many drags out of each source of the Process tab come to nothing first.
 * @param pageGestures whether the page has its surfaces for gestures.
 * @param reportsMenu whether the window has its Reports menu.
 * @param clockMillis how often the clock advances from the start, if it is to run from the start.
 * @param complaints what was wrong with a setting that could not be used, one line each. Such a
 *     setting is off.
 */
record Settings(
    Optional<InventoryFile> dataFile,
    Optional<Path> dataDir,
    OptionalInt mcpPort,
    Optional<URI> echoUrl,
    Optional<Address> page,
    boolean processTab,
    boolean processSpare,
    int dragsLost,
    boolean pageGestures,
    boolean reportsMenu,
    OptionalInt clockMillis,
    List<String> complaints) {

  static final String DATA_DIR = "sample.data.dir";
  static final String MCP_PORT = "sample.mcp.port";
  static final String ECHO_URL = "sample.echo.url";
  static final String PAGE_PORT = "sample.page.port";
  static final String PAGE_GESTURES = "sample.page.gestures";
  static final String PAGE_HOST = "sample.page.host";
  static final String PROCESS_TAB = "sample.process.tab";
  static final String PROCESS_SPARE = "sample.process.spare";
  static final String DRAGS_LOST = "sample.process.drags.lost";
  static final String REPORTS_MENU = "sample.reports.menu";
  static final String CLOCK_MILLIS = "sample.clock.ms";

  /** Loopback: the page is for this machine unless someone says otherwise. */
  static final String DEFAULT_HOST = "127.0.0.1";

  /** A clock faster than this would do nothing but repaint, and one slower is not seen to run. */
  private static final int FASTEST_CLOCK_MILLIS = 10;

  private static final int SLOWEST_CLOCK_MILLIS = 60_000;

  private static final List<String> ON = List.of("on", "true", "yes", "1");
  private static final List<String> OFF = List.of("off", "false", "no", "0");

  /**
   * Where the page listens.
   *
   * @param host an interface's address or name.
   * @param port the port, or 0 for any free one.
   */
  record Address(String host, int port) {}

  Settings {
    complaints = List.copyOf(complaints);
  }

  /** The settings this process was started with. */
  static Settings fromEnvironment() {
    return read(System::getProperty, System::getenv);
  }

  /**
   * Reads the settings.
   *
   * @param properties a system property by its name, or null.
   * @param variables an environment variable by its name, or null.
   */
  static Settings read(
      UnaryOperator<@Nullable String> properties, UnaryOperator<@Nullable String> variables) {
    UnaryOperator<@Nullable String> setting =
        property -> {
          String value = properties.apply(property);

          if (value == null || value.isBlank()) {
            value = variables.apply(variable(property));
          }

          return value == null || value.isBlank() ? null : value.trim();
        };

    List<String> complaints = new ArrayList<>();

    return new Settings(
        InventoryFile.configured(
            properties.apply(InventoryFile.PROPERTY), variables.apply(InventoryFile.VARIABLE)),
        dataDir(setting, complaints),
        port(MCP_PORT, setting, complaints),
        echoUrl(setting, complaints),
        page(setting, complaints),
        flag(PROCESS_TAB, setting, complaints),
        flag(PROCESS_SPARE, setting, complaints),
        dragsLost(setting, complaints),
        flag(PAGE_GESTURES, setting, complaints),
        flag(REPORTS_MENU, setting, complaints),
        clockMillis(setting, complaints),
        complaints);
  }

  /**
   * The environment variable that stands for a property: {@code sample.page.port} is {@code
   * SAMPLE_PAGE_PORT}.
   */
  static String variable(String property) {
    return property.toUpperCase(Locale.ROOT).replace('.', '_');
  }

  private static Optional<Path> dataDir(
      UnaryOperator<@Nullable String> setting, List<String> complaints) {
    String value = setting.apply(DATA_DIR);

    if (value == null) {
      return Optional.empty();
    }

    try {
      return Optional.of(Path.of(value));
    } catch (InvalidPathException e) {
      complaints.add(variable(DATA_DIR) + " is not a valid path: " + value);

      return Optional.empty();
    }
  }

  private static OptionalInt port(
      String property, UnaryOperator<@Nullable String> setting, List<String> complaints) {
    String value = setting.apply(property);

    if (value == null) {
      return OptionalInt.empty();
    }

    if (!value.matches("\\d{1,5}") || Integer.parseInt(value) > 65_535) {
      complaints.add(variable(property) + " is not a port from 0 to 65535: " + value);

      return OptionalInt.empty();
    }

    return OptionalInt.of(Integer.parseInt(value));
  }

  private static Optional<URI> echoUrl(
      UnaryOperator<@Nullable String> setting, List<String> complaints) {
    String value = setting.apply(ECHO_URL);

    if (value == null) {
      return Optional.empty();
    }

    try {
      URI uri = URI.create(value);
      String scheme = uri.getScheme();

      if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
          || uri.getHost() == null) {
        complaints.add(variable(ECHO_URL) + " must be an http(s) URL with a host: " + value);

        return Optional.empty();
      }

      return Optional.of(uri);
    } catch (IllegalArgumentException e) {
      complaints.add(variable(ECHO_URL) + " is not a valid URL: " + value);

      return Optional.empty();
    }
  }

  private static Optional<Address> page(
      UnaryOperator<@Nullable String> setting, List<String> complaints) {
    OptionalInt port = port(PAGE_PORT, setting, complaints);

    if (port.isEmpty()) {
      return Optional.empty();
    }

    String host = setting.apply(PAGE_HOST);

    return Optional.of(new Address(host != null ? host : DEFAULT_HOST, port.getAsInt()));
  }

  /** A face that is on only when its setting says so. */
  private static boolean flag(
      String property, UnaryOperator<@Nullable String> setting, List<String> complaints) {
    String value = setting.apply(property);

    if (value == null || OFF.contains(value.toLowerCase(Locale.ROOT))) {
      return false;
    }

    if (ON.contains(value.toLowerCase(Locale.ROOT))) {
      return true;
    }

    complaints.add(variable(property) + " is neither on nor off: " + value);

    return false;
  }

  /** How many drags come to nothing first: none, unless a setting says a number of one digit. */
  private static int dragsLost(UnaryOperator<@Nullable String> setting, List<String> complaints) {
    String value = setting.apply(DRAGS_LOST);

    if (value == null) {
      return 0;
    }

    if (value.matches("\\d")) {
      return Integer.parseInt(value);
    }

    complaints.add(variable(DRAGS_LOST) + " is not a number from 0 to 9: " + value);

    return 0;
  }

  private static OptionalInt clockMillis(
      UnaryOperator<@Nullable String> setting, List<String> complaints) {
    String value = setting.apply(CLOCK_MILLIS);

    if (value == null) {
      return OptionalInt.empty();
    }

    if (value.matches("\\d{1,5}")) {
      int millis = Integer.parseInt(value);

      if (millis >= FASTEST_CLOCK_MILLIS && millis <= SLOWEST_CLOCK_MILLIS) {
        return OptionalInt.of(millis);
      }
    }

    complaints.add(
        variable(CLOCK_MILLIS)
            + " is not a number of milliseconds from "
            + FASTEST_CLOCK_MILLIS
            + " to "
            + SLOWEST_CLOCK_MILLIS
            + ": "
            + value);

    return OptionalInt.empty();
  }
}
