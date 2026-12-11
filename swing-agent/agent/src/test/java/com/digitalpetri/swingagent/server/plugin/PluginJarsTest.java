package com.digitalpetri.swingagent.server.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A plugin directory's jars as they are listed: which wait for a class, which can't be read, and
 * how a class is looked for without being loaded.
 */
class PluginJarsTest {

  @TempDir Path directory;

  // A jar taken in before the application was loaded could not link: one that names a class waits
  // for it.
  @Test
  void theJarsAreSortedIntoThoseThatNameNoClassAndThoseThatWaitForOne() throws IOException {
    jar(directory, "b.jar", null);
    jar(directory, "a.jar", "com.example.Main");
    jar(directory, "d.jar", "com.example.other.Frame$Inner");
    jar(directory, "c.jar", " com.example.Main ");
    jar(directory, "e.jar", "   ");

    Files.writeString(directory.resolve("notes.txt"), "no jar");

    PluginJars.Listing listing = PluginJars.of(directory.toFile());

    assertEquals("read", listing.state());
    assertEquals(List.of(), listing.unread());

    // A jar that names none, or names a blank, is taken in at once.
    assertEquals(List.of("b.jar", "e.jar"), names(listing.atOnce()));

    // Jars that name one class are one group, under one class loader: they may need each other.
    assertEquals(2, listing.waiting().size());
    assertEquals("com.example.Main", listing.waiting().get(0).needs());
    assertEquals(List.of("a.jar", "c.jar"), listing.waiting().get(0).names());
    assertEquals("com.example.other.Frame$Inner", listing.waiting().get(1).needs());
    assertEquals(List.of("d.jar"), listing.waiting().get(1).names());
  }

  // One unreadable jar must not keep the others out.
  @Test
  void aJarThatCanNotBeOpenedIsSaidByItsNameAndTheOthersAreStillRead() throws IOException {
    jar(directory, "good.jar", null);

    Files.writeString(directory.resolve("garbage.jar"), "this is no jar");
    Files.createDirectory(directory.resolve("folder.jar"));

    PluginJars.Listing listing = PluginJars.of(directory.toFile());

    assertEquals("read", listing.state());
    assertEquals(List.of("good.jar"), names(listing.atOnce()));

    assertEquals(2, listing.unread().size(), listing.unread().toString());
    assertEquals("folder.jar", listing.unread().get(0).jar());
    assertEquals("garbage.jar", listing.unread().get(1).jar());

    for (PluginJars.Unread unread : listing.unread()) {
      assertTrue(unread.why().startsWith("it could not be opened: "), unread.why());
    }
  }

  // A jar that can be listed and not read is said, not passed over in silence.
  @Test
  void aJarInADirectoryThatCanBeListedAndNotEnteredIsSaidAndNotPassedOver() throws IOException {
    assumeTrue(permissionsHold(), "needs a file system with permissions, and a user they hold for");

    Path closed = Files.createDirectory(directory.resolve("closed"));

    jar(closed, "plugin.jar", "com.example.Main");

    // Its names can be read and its files can't be reached: what a directory copied by another user
    // is.
    Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("r--------"));

    try {
      PluginJars.Listing listing = PluginJars.of(closed.toFile());

      assertEquals("read", listing.state());
      assertEquals(List.of(), listing.atOnce());
      assertEquals(List.of(), listing.waiting());

      assertEquals(1, listing.unread().size());
      assertEquals("plugin.jar", listing.unread().get(0).jar());
      assertTrue(
          listing.unread().get(0).why().startsWith("it could not be opened: "),
          listing.unread().get(0).why());
    } finally {
      Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("rwx------"));
    }
  }

  // The default directory beside the agent is often absent, which is no news; one that can't be
  // listed is.
  @Test
  void aDirectoryThatIsNotThereIsNoneAndOneThatCanNotBeListedSaysWhy() throws IOException {
    assertEquals("none", PluginJars.of(directory.resolve("no-such").toFile()).state());

    // Something that is there and is no directory was meant to be one.
    Path file = Files.writeString(directory.resolve("plugins"), "a file");

    assertEquals("not read: it is no directory", PluginJars.of(file.toFile()).state());

    assumeTrue(permissionsHold(), "needs a file system with permissions, and a user they hold for");

    Path closed = Files.createDirectory(directory.resolve("closed"));

    jar(closed, "plugin.jar", null);

    Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("---------"));

    try {
      PluginJars.Listing listing = PluginJars.of(closed.toFile());

      assertEquals("not read: it can't be listed", listing.state());
      assertEquals(List.of(), listing.atOnce());

      // A directory behind it is not "not there": that can't be told, and the state says what is in
      // the way.
      assertEquals(
          "not read: " + closed + " can't be entered",
          PluginJars.of(closed.resolve("plugins").toFile()).state());
    } finally {
      Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("rwx------"));
    }
  }

  // A manifest's class name that is no class name refuses its jar, rather than waiting for a class
  // that can't come.
  @Test
  void aNameThatIsNoClassesRefusesItsJar() throws IOException {
    jar(directory, "path.jar", "com/example/Main");
    jar(directory, "words.jar", "the main class");
    jar(directory, "long.jar", "a".repeat(PluginJars.MAX_CLASS_NAME_CHARS + 1));
    jar(directory, "fine.jar", "a".repeat(PluginJars.MAX_CLASS_NAME_CHARS));

    PluginJars.Listing listing = PluginJars.of(directory.toFile());

    assertEquals(List.of("fine.jar"), listing.waiting().get(0).names());
    assertEquals(1, listing.waiting().size());

    assertEquals(
        List.of("long.jar", "path.jar", "words.jar"),
        listing.unread().stream().map(PluginJars.Unread::jar).toList());

    for (PluginJars.Unread unread : listing.unread()) {
      assertEquals("its manifest's Swing-Agent-Needs-Class is no class's name", unread.why());
    }
  }

  // The directory is bounded and read in a stated order, so which plugins load does not depend on
  // the file system.
  @Test
  void thirtyTwoJarsAreReadInTheOrderOfTheirNamesAndTheRestAreSaidOnce() throws IOException {
    for (int i = 0; i < PluginJars.MAX_JARS + 3; i++) {
      jar(directory, String.format("plugin-%02d.jar", i), i % 2 == 0 ? null : "com.example.Main");
    }

    PluginJars.Listing listing = PluginJars.of(directory.toFile());

    assertEquals(PluginJars.MAX_JARS / 2, listing.atOnce().size());
    assertEquals(PluginJars.MAX_JARS / 2, listing.waiting().get(0).jars().size());
    assertEquals(
        "plugin-31.jar", listing.waiting().get(0).names().get(PluginJars.MAX_JARS / 2 - 1));

    assertEquals(1, listing.unread().size());
    assertNull(listing.unread().get(0).jar());
    assertEquals(
        "the plugin directory holds more than 32 jars; the rest are not read",
        listing.unread().get(0).why());
  }

  // Looking for the class a jar waits for must never load it: that would run the application's code
  // early.
  @Test
  void aClassIsLookedForAsAFileInTheOrderOfTheCandidatesAndIsNeverLoaded() {
    Asked without = new Asked(false);
    Asked first = new Asked(true);
    Asked second = new Asked(true);

    assertSame(
        first, PluginJars.firstThatHas(List.of(without, first, second), "com.example.Main$Inner"));

    // Each was asked for the class's file, until one had it.
    assertEquals(List.of("com/example/Main$Inner.class"), without.askedFor);
    assertEquals(List.of("com/example/Main$Inner.class"), first.askedFor);
    assertEquals(List.of(), second.askedFor);

    // Loading it would run the application's static initializers when the agent chose, and not the
    // application.
    assertEquals(List.of(), without.loaded);
    assertEquals(List.of(), first.loaded);

    assertNull(PluginJars.firstThatHas(List.of(without), "com.example.Main"));

    // A class loader that throws when asked has not got it, and the next is still asked.
    ClassLoader broken =
        new ClassLoader(null) {
          @Override
          public URL getResource(String name) {
            throw new IllegalStateException("closed");
          }
        };

    assertSame(second, PluginJars.firstThatHas(List.of(broken, second), "com.example.Main"));
  }

  // What the tests are made of.

  /** A class loader that notes what it is asked. */
  private static final class Asked extends ClassLoader {

    final List<String> askedFor = new ArrayList<>();
    final List<String> loaded = new ArrayList<>();

    private final boolean has;

    Asked(boolean has) {
      super(null);

      this.has = has;
    }

    @Override
    public @Nullable URL getResource(String name) {
      askedFor.add(name);

      return has ? PluginJarsTest.class.getResource("PluginJarsTest.class") : null;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      loaded.add(name);

      throw new ClassNotFoundException(name);
    }
  }

  /**
   * Writes a jar with a manifest, which names the class the jar needs where one is given, and with
   * a line for each plugin the jar declares.
   */
  static Path jar(Path directory, String name, @Nullable String needs, String... plugins)
      throws IOException {
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");

    if (needs != null) {
      manifest.getMainAttributes().putValue(PluginJars.NEEDS_CLASS, needs);
    }

    Path file = directory.resolve(name);

    try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(file), manifest)) {
      if (plugins.length > 0) {
        jar.putNextEntry(
            new ZipEntry("META-INF/services/com.digitalpetri.swingagent.plugin.AgentPlugin"));
        jar.write(String.join("\n", plugins).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        jar.closeEntry();
      }
    }

    return file;
  }

  /**
   * Whether taking a permission away keeps this process out: not on every file system, and not for
   * root.
   */
  private static boolean permissionsHold() {
    return FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
        && !"root".equals(System.getProperty("user.name"));
  }

  private static List<String> names(List<File> jars) {
    return jars.stream().map(File::getName).toList();
  }
}
