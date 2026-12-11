package com.digitalpetri.swingagent.server.plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The jars of a plugin directory, read without running anything of theirs: which are there, which
 * can be opened, and which class each says it needs before it can be taken in.
 *
 * <p>A plugin links against the application, and an application's classes are not always there when
 * its first window is: a launcher shows a window of its own, and makes the class loader that holds
 * the application later. So a jar may say in its manifest which class it links against, and it is
 * taken in once a class loader of the application's has that class's file. A jar that names none is
 * taken in at once.
 */
final class PluginJars {

  /** The main attribute of a jar's manifest that names the class the jar's plugins link against. */
  static final String NEEDS_CLASS = "Swing-Agent-Needs-Class";

  static final int MAX_JARS = 32;

  /** A manifest larger than this is not read: nothing of a jar is taken into memory unbounded. */
  static final long MAX_MANIFEST_BYTES = 4L * 1024 * 1024;

  static final int MAX_CLASS_NAME_CHARS = 512;

  private static final Pattern CLASS_NAME =
      Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*(\\.[\\p{L}_$][\\p{L}\\p{N}_$]*)*");

  private static final int MAX_WHY_CHARS = 300;

  private PluginJars() {}

  /**
   * Jars that wait for one class, and are taken in together under one class loader once it is
   * there.
   *
   * @param needs the class's name, as the jars' manifests spell it.
   * @param jars the jars that named it, in the order of their names.
   */
  record Group(String needs, List<File> jars) {

    Group {
      jars = List.copyOf(jars);
    }

    /** The jars by their file names. */
    List<String> names() {
      return jars.stream().map(File::getName).toList();
    }
  }

  /**
   * A jar that is not taken in, or something else about the directory that its owner should know.
   *
   * @param jar the jar's file name, or null where it is about the directory.
   */
  record Unread(@Nullable String jar, String why) {}

  /**
   * What a directory holds.
   *
   * @param state {@code read}; {@code none} where there is no such directory; or {@code not read:}
   *     and why.
   * @param atOnce the jars that name no class, in the order of their names.
   * @param waiting the jars that name a class, by that class, in the order in which the classes
   *     were first named.
   * @param unread the jars that could not be read, and each one's reason.
   */
  record Listing(String state, List<File> atOnce, List<Group> waiting, List<Unread> unread) {

    static final String READ = "read";
    static final String NONE = "none";

    boolean isRead() {
      return state.equals(READ);
    }

    private static Listing unreadable(String state) {
      return new Listing(state, List.of(), List.of(), List.of());
    }
  }

  /**
   * Lists a directory's jars and reads each one's manifest. Nothing of a jar runs, and no class is
   * loaded.
   *
   * <p>The jars are the entries whose names end in {@code .jar}, in the order of their names,
   * {@value #MAX_JARS} at most. A directory that is there and can't be listed is said, and so is a
   * jar that can't be opened: a jar that is passed over in silence looks to its author like a
   * plugin that does nothing.
   */
  static Listing of(File directory) {
    String[] names = directory.list();

    if (names == null) {
      return Listing.unreadable(whyNotListed(directory));
    }

    List<File> jars = new ArrayList<>();

    Arrays.sort(names);

    for (String name : names) {
      if (name.endsWith(".jar")) {
        jars.add(new File(directory, name));
      }
    }

    List<File> atOnce = new ArrayList<>();
    Map<String, List<File>> waiting = new LinkedHashMap<>();
    List<Unread> unread = new ArrayList<>();

    int taken = 0;

    for (File jar : jars) {
      String name = jar.getName();

      if (taken == MAX_JARS) {
        unread.add(
            new Unread(
                null,
                "the plugin directory holds more than "
                    + MAX_JARS
                    + " jars; the rest are not read"));

        break;
      }

      String needs;

      try {
        needs = needsOf(jar);
      } catch (IOException | RuntimeException e) {
        unread.add(new Unread(name, "it could not be opened: " + cut(String.valueOf(e))));

        continue;
      }

      if (needs == null) {
        atOnce.add(jar);
        taken++;
      } else if (needs.length() > MAX_CLASS_NAME_CHARS || !CLASS_NAME.matcher(needs).matches()) {
        unread.add(new Unread(name, "its manifest's " + NEEDS_CLASS + " is no class's name"));
      } else {
        waiting.computeIfAbsent(needs, named -> new ArrayList<>()).add(jar);
        taken++;
      }
    }

    List<Group> groups = new ArrayList<>();

    waiting.forEach((needs, itsJars) -> groups.add(new Group(needs, itsJars)));

    return new Listing(Listing.READ, List.copyOf(atOnce), List.copyOf(groups), List.copyOf(unread));
  }

  /**
   * Why a directory gave no list: it is not there, which is no plugins and nothing to say, or it is
   * there and out of reach, which its owner should know.
   */
  private static String whyNotListed(File directory) {
    if (directory.isDirectory()) {
      return "not read: it can't be listed";
    }

    if (directory.exists()) {
      return "not read: it is no directory";
    }

    // Not there, or behind a directory that can't be entered: to this process the two look the same
    // from
    // here, and the nearest directory that is there says which.
    for (File above = directory.getAbsoluteFile().getParentFile();
        above != null;
        above = above.getParentFile()) {
      if (above.exists()) {
        return above.isDirectory() && !above.canExecute()
            ? "not read: " + cut(above.getPath()) + " can't be entered"
            : Listing.NONE;
      }
    }

    return Listing.NONE;
  }

  /**
   * The class a jar's manifest says the jar needs, or null where it names none.
   *
   * @throws IOException where the jar can't be opened or is no jar.
   */
  static @Nullable String needsOf(File file) throws IOException {
    // Opened without verifying: whether a jar is signed is not asked here.
    try (JarFile jar = new JarFile(file, false)) {
      JarEntry entry = jar.getJarEntry(JarFile.MANIFEST_NAME);

      if (entry != null && entry.getSize() > MAX_MANIFEST_BYTES) {
        throw new IOException("its manifest is larger than " + MAX_MANIFEST_BYTES + " bytes");
      }

      Manifest manifest = jar.getManifest();

      if (manifest == null) {
        return null;
      }

      String named = manifest.getMainAttributes().getValue(NEEDS_CLASS);

      return named == null || named.isBlank() ? null : named.trim();
    }
  }

  /**
   * The first of some class loaders that has a class's file, or null if none has. The class is
   * looked for as a file and never loaded: loading one runs the application's static initializers
   * at a moment of the agent's choosing, and before the application meant them to run.
   *
   * @param candidates the class loaders, in the order in which they are asked.
   * @param className the class's binary name, such as {@code com.example.Main}.
   */
  static @Nullable ClassLoader firstThatHas(Iterable<ClassLoader> candidates, String className) {
    String file = className.replace('.', '/') + ".class";

    for (ClassLoader candidate : candidates) {
      try {
        if (candidate.getResource(file) != null) {
          return candidate;
        }
      } catch (RuntimeException | LinkageError e) {
        // A class loader that can't be asked has not got it.
      }
    }

    return null;
  }

  private static String cut(String text) {
    return text.length() <= MAX_WHY_CHARS ? text : text.substring(0, MAX_WHY_CHARS);
  }
}
