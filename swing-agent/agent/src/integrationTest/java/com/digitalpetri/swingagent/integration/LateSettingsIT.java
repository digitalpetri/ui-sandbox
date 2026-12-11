package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What an application finds when it makes its settings after its UI is up, with the agent serving
 * and every tool called by then. The application here shows no window, so this needs no display;
 * {@link ProbeWindowIT} asks the same of one that does.
 *
 * <p>Waiting for the application's event thread is not enough: a splash screen before an
 * application's own setup is ordinary. So at no time may the agent initialize {@code
 * java.util.logging}, cause the platform MBean server to be created, ask for the default time zone,
 * or set a system property.
 */
class LateSettingsIT {

  /**
   * What the agent still settles, and the contract forbids: nothing. While the agent ran on a
   * servlet container and an MCP library, this named two things they did and nothing could prevent.
   * It is kept, empty, so that whatever the agent comes to settle has to be written here to pass,
   * where it will be seen.
   */
  static final List<String> STILL_SETTLED = List.of();

  /**
   * Classes of the JDK that read a setting once, when they are first used, and keep what they read
   * for good. A setting of the kind an application makes in code: a system property, or a default
   * for the whole JVM.
   *
   * <p>A class here that the JVM has loaded has read its setting. The first four traps catch
   * logging, the MBean server, the time zone and system properties in ways of their own; this list
   * catches the rest by the JVM's own record of what it loaded.
   */
  static final List<String> READ_A_SETTING_ONCE =
      List.of(
          // Networking: java.net.preferIPv4Stack and its kin, net.properties, and the security
          // properties that
          // say how long a name is remembered.
          "java.net.InetAddress",
          "sun.net.NetProperties",
          "java.security.Security",
          "java.net.ProxySelector",
          "java.net.Authenticator",
          "java.net.CookieHandler",
          "java.net.ResponseCache",
          "javax.net.ssl.SSLContext",
          // The JDK's HTTP server's own settings, sun.net.httpserver.*.
          "sun.net.httpserver.ServerConfig",
          // Which HTTP server the JDK makes, com.sun.net.httpserver.HttpServerProvider, and which
          // selectors,
          // java.nio.channels.spi.SelectorProvider: each names a class, and is asked once.
          "com.sun.net.httpserver.spi.HttpServerProvider",
          "java.nio.channels.spi.SelectorProvider$Holder",
          // Locales: java.locale.providers.
          "sun.util.locale.provider.LocaleProviderAdapter",
          // Time zone data: java.time.zone.DefaultZoneRulesProvider, and where the data is read
          // from.
          "java.time.zone.ZoneRulesProvider",
          "sun.util.calendar.ZoneInfoFile",
          // Logging and management, which the other traps catch too.
          "java.util.logging.LogManager",
          "java.lang.management.ManagementFactory",
          // What a Swing application sets up for itself.
          "javax.swing.UIManager",
          "javax.imageio.spi.IIORegistry",
          "java.util.prefs.Preferences",
          "java.util.concurrent.ForkJoinPool");

  /**
   * What is known to be read because the agent is there, each with whose doing it is. The contract
   * states every one of them. It is kept here so that whatever joins them has to be written down to
   * pass.
   */
  static final Map<String, String> KNOWN_TO_BE_READ =
      Map.of(
          "java.net.InetAddress", "the agent opens a socket",
          "sun.net.NetProperties", "the agent opens a socket",
          "java.security.Security", "the agent opens a socket",
          "sun.net.httpserver.ServerConfig", "the agent's server is the JDK's",
          "com.sun.net.httpserver.spi.HttpServerProvider", "the agent's server is the JDK's",
          "java.nio.channels.spi.SelectorProvider$Holder", "the JDK's server waits on a selector",
          "sun.util.locale.provider.LocaleProviderAdapter", "the JDK's server dates every answer",
          "java.time.zone.ZoneRulesProvider", "the JDK's server dates every answer",
          "sun.util.calendar.ZoneInfoFile", "the JDK's server dates every answer");

  private static LateSettings.Found alone;
  private static LateSettings.Found guest;

  @BeforeAll
  static void runTheApplicationWithAndWithoutTheAgent(@TempDir Path temporary) throws Exception {
    CompletableFuture<LateSettings.Found> aloneFuture =
        CompletableFuture.supplyAsync(
            () -> unchecked(() -> LateSettings.of("late-alone", false, false, temporary)));
    guest = LateSettings.of("late-guest", false, true, temporary);
    alone = aloneFuture.get();
  }

  private interface ThrowingSupplier<T> {
    T get() throws Exception;
  }

  private static <T> T unchecked(ThrowingSupplier<T> supplier) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  // The control: without the agent the probe finds nothing settled, so what the others find is the
  // agent's doing.
  @Test
  void byItselfTheApplicationFindsNothingSettledAndGetsTheSettingsItMakes() {
    // Without this, nothing below would say anything about the agent.
    assertEquals("untouched", alone.logging());
    assertEquals("unset", alone.timeZone());
    assertEquals(0, alone.mbeanServers());

    assertEquals(LateSettings.TIME_ZONE, alone.zoneAfter());
    assertEquals(LateSettings.LOG_LEVEL, alone.levelAfter());
  }

  // Three seconds after the first window, with no client, logging had been initialized through the
  // agent's thread pool.
  @Test
  void withTheAgentServingLoggingIsStillTheApplicationsToSetUp() {
    assertEquals(
        "untouched",
        guest.logging(),
        "java.util.logging was initialized before the application did");
    assertEquals(LateSettings.LOG_LEVEL, guest.levelAfter());
  }

  // A queue's class asked the platform MBean server how references are laid out, which created it.
  @Test
  void withTheAgentServingNoMBeanServerHasBeenCreated() {
    assertEquals(0, guest.mbeanServers());
  }

  // A servlet container the agent once brought set a system property: the application's to set.
  @Test
  void theAgentSetsNoSystemProperty() {
    assertEquals(STILL_SETTLED, setByTheAgent(alone, guest));
  }

  // A JSON library the agent once brought settled the application's time zone.
  @Test
  void withTheAgentServingTheTimeZoneIsStillTheApplicationsToSet() {
    // The JDK sets user.timezone when the default zone is first asked for. Nobody has asked: the
    // application
    // finds none there, and the one it then names is the one it gets.
    assertEquals("unset", guest.timeZone());
    assertEquals(LateSettings.TIME_ZONE, guest.zoneAfter());
  }

  // The agent's HTTP server loads the JDK's networking and locale providers: a stated limit, held
  // so it does not grow.
  @Test
  void whatTheJdkHasReadOnceBecauseTheAgentIsThereIsKnown() {
    // Each is in use before the application's settings with the agent, and not without it.
    assertEquals(
        List.of(),
        readOnceBecauseOfTheAgent(alone, alone),
        "the application by itself is compared with itself");

    List<String> read = readOnceBecauseOfTheAgent(alone, guest);

    // Nothing but what is known and written down. On one Java or another a class of these is not
    // there.
    List<String> news = new ArrayList<>(read);
    news.removeAll(KNOWN_TO_BE_READ.keySet());

    assertEquals(List.of(), news, "the JDK has read a setting once that nobody has written down");

    // And the ones the contract names are there on every Java, so that this does not pass by
    // finding nothing.
    assertTrue(
        read.containsAll(
            List.of(
                "java.net.InetAddress",
                "sun.net.httpserver.ServerConfig",
                "com.sun.net.httpserver.spi.HttpServerProvider",
                "java.nio.channels.spi.SelectorProvider$Holder",
                "sun.util.locale.provider.LocaleProviderAdapter",
                "sun.util.calendar.ZoneInfoFile")),
        read.toString());
  }

  /**
   * The classes of the JDK that read a setting once and are in use before the application makes its
   * settings with the agent in its JVM, and not without it.
   */
  static List<String> readOnceBecauseOfTheAgent(
      LateSettings.Found alone, LateSettings.Found guest) {
    List<String> read = new ArrayList<>();

    for (String watched : READ_A_SETTING_ONCE) {
      if (guest.loadedBefore().contains(watched) && !alone.loadedBefore().contains(watched)) {
        read.add(watched);
      }
    }

    return read;
  }

  /**
   * The properties set in the application's JVM with the agent in it that the application does not
   * set alone.
   */
  static List<String> setByTheAgent(LateSettings.Found alone, LateSettings.Found guest) {
    List<String> byTheAgent = new ArrayList<>(guest.propertiesSet());
    byTheAgent.removeAll(alone.propertiesSet());

    return byTheAgent;
  }
}
