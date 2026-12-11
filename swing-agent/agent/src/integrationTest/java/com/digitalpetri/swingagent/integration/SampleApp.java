package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.AgentClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * The sample application in its own JVM, on the Java under test, with the packaged agent attached,
 * and an MCP client connected to it.
 */
final class SampleApp implements AutoCloseable {

  private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

  private static final ObjectMapper JSON = new ObjectMapper();

  private final Process process;
  private final AgentClient agent;
  private final int port;
  private final Path dataFile;
  private final Path log;
  private final Path temporary;

  private SampleApp(
      Process process, AgentClient agent, int port, Path dataFile, Path log, Path temporary) {
    this.process = process;
    this.agent = agent;
    this.port = port;
    this.dataFile = dataFile;
    this.log = log;
    this.temporary = temporary;
  }

  /**
   * Starts the application and waits until the agent serves and the main window is showing.
   *
   * @param name names the files and the directory this application writes, among those of other
   *     test classes.
   * @param plugins where the agent finds the application's plugin, if anywhere.
   * @param options options for the application's JVM, besides those every test's application has.
   */
  static SampleApp start(String name, DrivesSampleApp.Plugins plugins, String... options)
      throws IOException, InterruptedException {
    Path directory =
        Files.createDirectories(Path.of(System.getProperty("swingagent.workDirectory")));

    Path dataFile = directory.resolve("sample-data-" + name + ".json");
    Path log = directory.resolve("sample-app-" + name + ".log");

    // The application's own temporary directory, so that nothing it writes lands in the machine's.
    Path temporary = Files.createDirectories(directory.resolve("tmp-" + name));

    Files.deleteIfExists(dataFile);

    // The sample application shows its window as soon as it starts.
    ProbeProcess.requireWindowsAllowed();

    String token = UUID.randomUUID().toString();
    int port = ProbeProcess.freePort();

    Path agentJar = Path.of(System.getProperty("swingagent.agentJar"));

    if (plugins == DrivesSampleApp.Plugins.BESIDE_THE_AGENT) {
      agentJar = installedWithPlugins(directory.resolve("installed-" + name), agentJar);
    }

    List<String> command =
        new ArrayList<>(
            List.of(
                System.getProperty("swingagent.sampleAppJava"),
                "-javaagent:" + agentJar,
                "-Djava.io.tmpdir=" + temporary,
                "-Dsample.data.file=" + dataFile));

    command.addAll(List.of(options));
    command.addAll(List.of("-jar", System.getProperty("swingagent.sampleAppJar")));

    ProcessBuilder launch = new ProcessBuilder(command);

    launch.environment().keySet().removeIf(variable -> variable.startsWith("SWING_AGENT_"));
    launch.environment().put("SWING_AGENT_TOKEN", token);
    launch.environment().put("SWING_AGENT_PORT", String.valueOf(port));

    if (plugins == DrivesSampleApp.Plugins.NAMED) {
      launch
          .environment()
          .put("SWING_AGENT_PLUGIN_DIR", System.getProperty("swingagent.pluginDirectory"));
    }

    // Whose display this is, is for the application's launcher to say, and here that is this test
    // run. It
    // says that the display is the application's own only where it was told so by name. Otherwise
    // the
    // agent moves no pointer, presses no key and reads no screen, whatever a test asks of it.
    if (Boolean.getBoolean("swingagent.ownDisplay")) {
      launch.environment().put("SWING_AGENT_OWN_DISPLAY", "yes");
    }

    launch.redirectErrorStream(true);
    launch.redirectOutput(log.toFile());

    Process process = launch.start();

    // The application outlives the test JVM unless something ends it. This is the last line of
    // defence, and
    // it asks the application to end rather than killing it, so that it cleans up after itself.
    Runtime.getRuntime().addShutdownHook(new Thread(process::destroy));

    try {
      awaitServer(process, port, log);

      AgentClient agent = AgentClient.connect(port, token);

      awaitWindow(agent, log);

      return new SampleApp(process, agent, port, dataFile, log, temporary);
    } catch (InterruptedException | RuntimeException | Error e) {
      process.destroy();

      throw e;
    }
  }

  /**
   * Installs the agent somewhere of its own as whoever ships it would: its jar, the plugin API's
   * beside it, and a directory named {@code plugins} beside both, with the sample application's
   * plugin in it.
   *
   * @return the agent's jar there.
   */
  private static Path installedWithPlugins(Path installation, Path agentJar) throws IOException {
    Path plugins = Files.createDirectories(installation.resolve("plugins"));

    copyJars(agentJar.getParent(), installation);
    copyJars(Path.of(System.getProperty("swingagent.pluginDirectory")), plugins);

    return installation.resolve(agentJar.getFileName());
  }

  private static void copyJars(Path from, Path to) throws IOException {
    try (Stream<Path> jars = Files.list(from)) {
      for (Path jar : jars.filter(file -> file.toString().endsWith(".jar")).toList()) {
        Files.copy(jar, to.resolve(jar.getFileName()), StandardCopyOption.REPLACE_EXISTING);
      }
    }
  }

  /** The MCP client connected to the application's agent. */
  AgentClient agent() {
    return agent;
  }

  int port() {
    return port;
  }

  /** Everything the application and the agent in it wrote to stdout and stderr so far. */
  List<String> log() throws IOException {
    return Files.readAllLines(log);
  }

  /**
   * The items the application last wrote to its data file. This is what the application holds, read
   * without asking the UI.
   */
  JsonNode items() throws IOException {
    return JSON.readTree(dataFile.toFile()).get("items");
  }

  /**
   * Everything the application last wrote to its data file: its items, its setpoint, whether its
   * valve is open.
   */
  JsonNode state() throws IOException {
    return JSON.readTree(dataFile.toFile());
  }

  /** One item from the data file, by name. */
  JsonNode item(String name) throws IOException {
    for (JsonNode item : items()) {
      if (item.get("name").asText().equals(name)) {
        return item;
      }
    }

    throw new AssertionError("the data file holds no item named " + name + ": " + items());
  }

  /**
   * Waits for the UI to go quiet. After this, whatever the last action changed is in the data file
   * too.
   */
  void settle() {
    agent.ok("settle", Map.of());
  }

  /**
   * Ends the application the way a user's quitting it would, so that the JVM exits normally and the
   * agent in it cleans up, and checks that it did.
   */
  @Override
  public void close() throws IOException {
    agent.close();
    process.destroy();

    if (!exited()) {
      process.destroyForcibly();

      throw new AssertionError("the sample application did not exit when asked to; see " + log);
    }

    try (Stream<Path> left = Files.list(temporary)) {
      assertEquals(
          List.of(),
          left.map(file -> file.getFileName().toString()).sorted().toList(),
          "the agent left files in the application's temporary directory");
    }
  }

  private boolean exited() {
    try {
      return process.waitFor(SHUTDOWN_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      return false;
    }
  }

  private static void awaitServer(Process process, int port, Path log) throws InterruptedException {
    long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();

    while (true) {
      assertTrue(process.isAlive(), "the sample application exited; see " + log);

      // The agent's own refusal of a request without the token, and nobody else's answer.
      if (ProbeProcess.serves(port)) {
        return;
      }

      assertTrue(System.nanoTime() < deadline, "the agent did not start listening; see " + log);

      Thread.sleep(100);
    }
  }

  private static void awaitWindow(AgentClient agent, Path log) throws InterruptedException {
    long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();
    Map<String, Object> frame = Map.of("query", Map.of("role", "frame"));

    while (agent.ok("locate", frame).get("matchCount").asInt() == 0) {
      assertTrue(
          System.nanoTime() < deadline, "the sample application showed no window; see " + log);

      Thread.sleep(100);
    }

    agent.ok("settle", Map.of());
  }
}
