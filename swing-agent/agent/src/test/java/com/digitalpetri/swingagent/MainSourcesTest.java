package com.digitalpetri.swingagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.mcp.McpServer;
import com.digitalpetri.swingagent.testing.ClassReferences;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Checks what the agent's own classes refer to, and the classes of the MCP endpoint it carries.
 * Some parts of the JDK are shared by the whole JVM and are set up by whoever touches them first,
 * so the agent must not touch them at all.
 */
class MainSourcesTest {

  private record ScannedClass(String fileName, String latin1, Set<String> references) {}

  private static List<ScannedClass> scannedClasses;

  @BeforeAll
  static void scanClasses() throws IOException, URISyntaxException {
    List<ScannedClass> scanned = new ArrayList<>();

    // The agent's own classes, and the endpoint's, which the agent's jar carries in whole.
    scan(Agent.class, 30, scanned);
    scan(McpServer.class, 10, scanned);

    scannedClasses = scanned;
  }

  /**
   * Scans the classes that came from where a class came from: a directory of classes, or a jar.
   *
   * @param atLeast how many classes there must be, or the scan looked in the wrong place.
   */
  private static void scan(Class<?> from, int atLeast, List<ScannedClass> scanned)
      throws IOException, URISyntaxException {
    Path source = Path.of(from.getProtectionDomain().getCodeSource().getLocation().toURI());

    if (Files.isDirectory(source)) {
      scanTree(source, atLeast, scanned);
    } else {
      try (FileSystem jar = FileSystems.newFileSystem(source)) {
        scanTree(jar.getPath("/"), atLeast, scanned);
      }
    }
  }

  private static void scanTree(Path classes, int atLeast, List<ScannedClass> scanned)
      throws IOException {
    List<Path> found;
    try (Stream<Path> files = Files.walk(classes)) {
      found = files.filter(path -> path.toString().endsWith(".class")).toList();
    }

    assertTrue(
        found.size() > atLeast, "only " + found.size() + " classes were found under " + classes);

    for (Path file : found) {
      byte[] bytes = Files.readAllBytes(file);
      Set<String> refs;
      try (InputStream in = new ByteArrayInputStream(bytes)) {
        refs = ClassReferences.of(in);
      }
      scanned.add(
          new ScannedClass(
              file.getFileName().toString(), new String(bytes, StandardCharsets.ISO_8859_1), refs));
    }
  }

  // Both are set up once for the whole JVM by whoever touches them first, which must be the
  // application.
  @Test
  void theAgentDoesNotUseImageIoOrJavaUtilLogging() throws IOException, URISyntaxException {
    // A class file names every class it refers to in plain text, with slashes.
    assertEquals(List.of(), classesNaming(List.of("javax/imageio/", "java/util/logging/")));
  }

  // What the JVM settles once, such as the time zone, is the application's to settle: the agent
  // must not touch it first.
  @Test
  void theAgentSettlesNothingForTheWholeJvmItself() throws IOException, URISyntaxException {
    // What the agent's libraries do is another test's, in a JVM of its own. This is the agent's own
    // code.
    assertEquals(
        List.of(),
        referencesTo(
            List.of(
                "java/lang/System.setProperty",
                "java/lang/System.setProperties",
                "java/lang/System.clearProperty",
                "java/util/TimeZone.getDefault",
                "java/util/TimeZone.setDefault",
                "java/time/ZoneId.systemDefault",
                "java/lang/management/ManagementFactory.",
                "java/util/Locale.setDefault",
                "java/lang/Thread.setDefaultUncaughtExceptionHandler",
                "javax/swing/UIManager.setLookAndFeel")));
  }

  // Formatting through a locale loads the JDK's locale providers before the application has made
  // its settings.
  @Test
  void theAgentFormatsNothingThroughALocale() throws IOException, URISyntaxException {
    // What the JDK knows of locales is set up once, by whoever formats something first, from a
    // setting that
    // is the application's to make. And a number formatted for the application's locale may come
    // out in
    // digits no caller reads. So the agent writes its numbers and its lines by hand.
    assertEquals(
        List.of(),
        referencesTo(
            List.of(
                "java/lang/String.format",
                "java/lang/String.formatted",
                "java/io/PrintStream.printf",
                "java/io/PrintStream.format",
                "java/io/PrintWriter.printf",
                "java/io/PrintWriter.format",
                "java/util/Formatter.",
                "java/util/Locale.getDefault")));

    assertEquals(
        List.of(),
        classesNaming(
            List.of(
                "java/util/Formatter",
                "java/time/format/",
                "java/text/NumberFormat",
                "java/text/DecimalFormat",
                "java/text/MessageFormat",
                "java/text/ChoiceFormat",
                "java/text/DateFormat",
                "java/text/SimpleDateFormat",
                "java/text/Collator",
                "java/text/BreakIterator")));
  }

  // An answer that depended on free memory would differ from call to call, and a collection is the
  // application's to start.
  @Test
  void theAgentNeverAsksHowMuchMemoryIsFreeAndNeverCollectsGarbage()
      throws IOException, URISyntaxException {
    // Free memory counts garbage as used, so an answer built on it changed with what earlier calls
    // left
    // behind. And a collection is the application's to ask for.
    assertEquals(
        List.of(),
        referencesTo(
            List.of(
                "java/lang/Runtime.freeMemory",
                "java/lang/Runtime.totalMemory",
                "java/lang/Runtime.maxMemory",
                "java/lang/Runtime.gc",
                "java/lang/System.gc")));
  }

  // A killed JVM must leave nothing behind, and an agent that once unpacked its libraries had to
  // clean them up.
  @Test
  void theAgentWritesNoFileAndRemovesNone() throws IOException, URISyntaxException {
    // It unpacks nothing, so it has nothing to write, to lock or to clean up. What reads a file is
    // the JVM,
    // which reads the agent jar; the agent opens that jar to read its own classes out of it, and
    // nothing else.
    assertEquals(
        List.of(),
        classesNaming(
            List.of(
                "java/nio/file/Files",
                "java/nio/channels/FileChannel",
                "java/nio/channels/FileLock",
                "java/io/FileOutputStream",
                "java/io/FileWriter",
                "java/io/RandomAccessFile",
                "java/io/FileInputStream",
                "java/io/FileReader")));

    assertEquals(
        List.of(),
        referencesTo(
            List.of(
                "java/io/File.delete",
                "java/io/File.createTempFile",
                "java/io/File.createNewFile",
                "java/io/File.mkdir",
                "java/io/File.renameTo",
                "java/io/File.set")));
  }

  /** The agent's classes that name a class or package, each with what it names. */
  private static List<String> classesNaming(List<String> forbidden) {
    List<String> offenders = new ArrayList<>();

    for (ScannedClass scanned : scannedClasses) {
      for (String reference : forbidden) {
        if (scanned.latin1().contains(reference)) {
          offenders.add(scanned.fileName() + " refers to " + reference);
        }
      }
    }

    return offenders;
  }

  /** The agent's classes that refer to a method or field, each with what it refers to. */
  private static List<String> referencesTo(List<String> forbidden) {
    List<String> offenders = new ArrayList<>();

    for (ScannedClass scanned : scannedClasses) {
      for (String reference : scanned.references()) {
        if (forbidden.stream().anyMatch(reference::startsWith)) {
          offenders.add(scanned.fileName() + " refers to " + reference);
        }
      }
    }

    return offenders;
  }
}
