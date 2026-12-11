package com.digitalpetri.swingagent.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.testing.ClassReferences;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import org.junit.jupiter.api.Test;

/**
 * Checks the agent jar itself. It needs no display.
 *
 * <p>The JVM loads the class the manifest names before the application starts, and aborts if it
 * can't. So a jar that is put together wrongly takes the application down, which no test of the
 * agent's classes would notice.
 */
class AgentJarIT {

  /**
   * What the agent's own classes are all under: its own package, and the MCP endpoint's, which its
   * jar carries in whole as the agent's own.
   */
  private static final List<String> OWN =
      List.of("com/digitalpetri/swingagent/", "com/digitalpetri/mcp/");

  /**
   * The class the entry point loads by name, from the jar under {@code lib/}. Nothing else checks
   * this name.
   */
  private static final String SERVER_CLASS = "com/digitalpetri/swingagent/server/AgentServer.class";

  private static final Path AGENT_JAR = Path.of(System.getProperty("swingagent.agentJar"));

  // The JVM loads the manifest's class before the application starts and aborts if it can't.
  @Test
  void theManifestNamesAnEntryPointThatTheJarHolds() throws IOException {
    try (JarFile jar = new JarFile(AGENT_JAR.toFile())) {
      Attributes manifest = jar.getManifest().getMainAttributes();

      for (String attribute : List.of("Premain-Class", "Agent-Class")) {
        String entryPoint = manifest.getValue(attribute);

        assertTrue(entryPoint != null && !entryPoint.isBlank(), attribute + " is missing");

        assertTrue(
            jar.getEntry(entryPoint.replace('.', '/') + ".class") != null,
            attribute + " names " + entryPoint + ", which is not in the jar; the JVM would abort");
      }

      assertEquals(
          System.getProperty("swingagent.agentVersion"),
          manifest.getValue("Implementation-Version"));
    }
  }

  // The agent is a guest in another JVM: a library it brought settled the application's time zone.
  @Test
  void noClassOfAnyoneElsesIsInTheJar() throws IOException {
    List<String> classes = new ArrayList<>();
    List<String> otherFiles = new ArrayList<>();

    try (JarFile jar = new JarFile(AGENT_JAR.toFile())) {
      for (JarEntry entry : jar.stream().filter(entry -> !entry.isDirectory()).toList()) {
        if (entry.getName().endsWith(".class")) {
          classes.add(entry.getName());
        } else if (entry.getName().endsWith(".jar")) {
          for (String inside : entriesOf(jar, entry)) {
            if (!inside.endsWith("/")) {
              (inside.endsWith(".class") ? classes : otherFiles).add(inside);
            }
          }
        } else {
          otherFiles.add(entry.getName());
        }
      }
    }

    assertTrue(
        classes.size() > 60,
        "found only " + classes.size() + " classes; the scan is looking in the wrong place");

    // The agent runs in someone else's JVM. Whatever library it brought would be one more thing
    // that could
    // settle something there, as a servlet container and a JSON library once did.
    assertEquals(
        List.of(),
        classes.stream().filter(name -> !isOwn(name)).toList(),
        "classes that are not the agent's own");

    // And nothing else is in it that a library would read: no service declaration, no resource. The
    // agent
    // jar's manifest is all. The nested jar's own is not listed: a jar's manifest is read apart
    // from its
    // entries.
    assertEquals(List.of("META-INF/MANIFEST.MF"), otherFiles);
  }

  // A class the jar names and does not hold fails only when the application first reaches that
  // code.
  @Test
  void theAgentsClassesNameTheJdkAndEachOtherAndOneOfThemThePluginApi() throws IOException {
    List<String> own = new ArrayList<>();

    // Each class of the agent's, with the classes it names.
    Map<String, List<String>> namedBy = new LinkedHashMap<>();

    String apiJar;

    try (JarFile jar = new JarFile(AGENT_JAR.toFile())) {
      apiJar = jar.getManifest().getMainAttributes().getValue("Boot-Class-Path");

      for (JarEntry entry : jar.stream().filter(entry -> !entry.isDirectory()).toList()) {
        if (entry.getName().endsWith(".class")) {
          own.add(entry.getName());

          try (InputStream in = jar.getInputStream(entry)) {
            namedBy.put(entry.getName(), List.copyOf(ClassReferences.classesOf(in)));
          }
        } else if (entry.getName().endsWith(".jar")) {
          try (JarInputStream nested = new JarInputStream(jar.getInputStream(entry))) {
            for (JarEntry inside = nested.getNextJarEntry();
                inside != null;
                inside = nested.getNextJarEntry()) {

              if (inside.getName().endsWith(".class")) {
                own.add(inside.getName());
                namedBy.put(inside.getName(), List.copyOf(ClassReferences.classesOf(nested)));
              }
            }
          }
        }
      }
    }

    // The plugin API, which is in the jar beside the agent's and on the bootstrap class path when
    // it is there.
    List<String> api;

    try (JarFile jar = new JarFile(AGENT_JAR.resolveSibling(apiJar).toFile())) {
      api = jar.stream().map(JarEntry::getName).toList();
    }

    Set<String> wrong = new TreeSet<>();

    namedBy.forEach((namer, names) -> {
      for (String name : names) {
        if (name.startsWith(PLUGIN_API)) {
          if (!api.contains(name + ".class")) {
            wrong.add(name + " is named and is not in the plugin API's jar");
          }

          // The agent serves without the API. So only the plugin-host subpackage it loads by name,
          // where the API is there, may name it: any other would fail to load where it is not.
          if (!namer.startsWith(PLUGIN_HOST)) {
            wrong.add(namer + " names the plugin API, and could not load without it");
          }
        } else if (isOwn(name)) {
          // One of the agent's own, which must then be in the jar.
          if (!own.contains(name + ".class")) {
            wrong.add(name + " is named and is not in the jar");
          }
        } else if (name.startsWith("org/jspecify/annotations/")) {
          // Named by annotations alone, which the JVM never loads for itself. The compiler reads
          // them,
          // and they are not in the jar.
          continue;
        } else if (!isOfTheJdk(name)) {
          wrong.add(name + " is neither the agent's nor the JDK's");
        }
      }
    });

    assertEquals(Set.of(), wrong);

    // And nothing outside that subpackage names anything inside it: it is reached by name alone.
    namedBy.forEach((namer, names) -> {
      if (!namer.startsWith(PLUGIN_HOST)) {
        assertTrue(
            names.stream().noneMatch(name -> name.startsWith(PLUGIN_HOST)),
            namer + " names the subpackage that needs the plugin API");
      }
    });
  }

  /** Whether a class is one of the agent's own. */
  private static boolean isOwn(String name) {
    return OWN.stream().anyMatch(name::startsWith);
  }

  /** The plugin API's package. */
  private static final String PLUGIN_API = "com/digitalpetri/swingagent/plugin/";

  /** The agent subpackage that names the plugin API, loaded reflectively by {@code PluginPoint}. */
  private static final String PLUGIN_HOST = "com/digitalpetri/swingagent/server/plugin/";

  /**
   * Whether a class is one the Java runtime itself has, which is all that the agent's class loader
   * can see.
   */
  private static boolean isOfTheJdk(String name) {
    try {
      Class.forName(name.replace('/', '.'), false, ClassLoader.getPlatformClassLoader());

      return true;
    } catch (ClassNotFoundException | LinkageError e) {
      return false;
    }
  }

  // Two copies of a class would be two sets of types, and an entry point under lib/ would be loaded
  // twice.
  @Test
  void theServerTheEntryPointStartsIsInExactlyOneNestedJarAndTheEntryPointIsInNone()
      throws IOException {
    List<String> holdingServer = new ArrayList<>();
    List<String> holdingEntryPoint = new ArrayList<>();

    try (JarFile jar = new JarFile(AGENT_JAR.toFile())) {
      String entryPoint =
          jar.getManifest().getMainAttributes().getValue("Premain-Class").replace('.', '/')
              + ".class";

      for (JarEntry library :
          jar.stream().filter(entry -> entry.getName().endsWith(".jar")).toList()) {
        List<String> classes = classesOf(jar, library);

        if (classes.contains(SERVER_CLASS)) {
          holdingServer.add(library.getName());
        }

        if (classes.contains(entryPoint)) {
          holdingEntryPoint.add(library.getName());
        }
      }
    }

    assertEquals(1, holdingServer.size(), "nested jars holding the server: " + holdingServer);
    assertEquals(
        List.of(),
        holdingEntryPoint,
        "the entry point must load in the application's class loader only");
  }

  // What the agent jar holds is on the application's class path, where its libraries look for
  // services and settings.
  @Test
  void theAgentJarsOwnClassPathHoldsTheEntryPointAndNothingAnApplicationsLibrariesWouldRead()
      throws IOException {
    try (JarFile jar = new JarFile(AGENT_JAR.toFile())) {
      List<String> own =
          jar.stream()
              .filter(entry -> !entry.isDirectory())
              .map(JarEntry::getName)
              .filter(name -> !name.startsWith("lib/"))
              .sorted()
              .toList();

      // The agent jar is on the application's class path. A service declaration there would be
      // found by
      // the application's own libraries, and a class there could be loaded by the application.
      for (String name : own) {
        assertTrue(
            name.equals("META-INF/MANIFEST.MF")
                || name.matches("com/digitalpetri/swingagent/Agent(\\$[^/]*)?\\.class"),
            name + " is on the application's class path");
      }
    }
  }

  private static List<String> entriesOf(JarFile jar, JarEntry library) throws IOException {
    List<String> entries = new ArrayList<>();

    try (JarInputStream nested = new JarInputStream(jar.getInputStream(library))) {
      for (JarEntry entry = nested.getNextJarEntry();
          entry != null;
          entry = nested.getNextJarEntry()) {
        entries.add(entry.getName());
      }
    }

    return entries;
  }

  private static List<String> classesOf(JarFile jar, JarEntry library) throws IOException {
    List<String> classes = new ArrayList<>();

    try (JarInputStream nested = new JarInputStream(jar.getInputStream(library))) {
      for (JarEntry entry = nested.getNextJarEntry();
          entry != null;
          entry = nested.getNextJarEntry()) {
        if (entry.getName().endsWith(".class")) {
          classes.add(entry.getName());
        }
      }
    }

    return classes;
  }
}
