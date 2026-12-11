package com.digitalpetri.swingagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * How the agent waits for the application, what it needs of the Java runtime, and how it loads its
 * own classes without unpacking anything.
 */
class AgentTest {

  /** A class of the tests' own, which stands for one of the agent's in a jar made here. */
  private static final String SAMPLE = Sample.class.getName();

  private static final String SAMPLE_FILE = SAMPLE.replace('.', '/') + ".class";

  /** What a class of the agent's is like, for these tests: it can say which loader it is in. */
  public static final class Sample {

    /** For the loader that defines it. */
    public Sample() {}

    @Override
    public String toString() {
      return "loaded by " + getClass().getClassLoader().getName();
    }
  }

  // The agent's classes are defined once, from memory, by a loader whose parent is the platform's,
  // so no file is unpacked.
  @Test
  void definesItsClassesFromMemoryInALoaderOfItsOwn(@TempDir Path directory) throws Exception {
    Map<String, byte[]> classes;

    try (JarFile jar = new JarFile(agentJar(directory).toFile())) {
      classes = Agent.classesIn(jar);
    }

    ClassLoader loader = new Agent.Implementation(classes, null);
    Class<?> loaded = loader.loadClass(SAMPLE);

    assertSame(loader, loaded.getClassLoader());
    assertSame(ClassLoader.getPlatformClassLoader(), loader.getParent());
    assertEquals("loaded by swing-agent", loaded.getConstructor().newInstance().toString());

    // The same name, another class: this one is not the tests' own.
    assertFalse(loaded == Sample.class);
    assertSame(loaded, loader.loadClass(SAMPLE), "a class is defined once");
    assertTrue(classes.isEmpty(), "the bytes of a class that is defined are let go");
  }

  // The agent's classes must never resolve against the application's, which may hold other versions
  // of the same names.
  @Test
  void theLoaderSeesTheJdkAndNothingOfTheApplication(@TempDir Path directory) throws Exception {
    ClassLoader loader;

    try (JarFile jar = new JarFile(agentJar(directory).toFile())) {
      loader = new Agent.Implementation(Agent.classesIn(jar), null);
    }

    assertSame(String.class, loader.loadClass("java.lang.String"));
    assertSame(javax.swing.JButton.class, loader.loadClass("javax.swing.JButton"));

    // What is on the class path of this JVM, as an application's classes are on its own.
    assertThrows(ClassNotFoundException.class, () -> loader.loadClass(Test.class.getName()));
    assertThrows(ClassNotFoundException.class, () -> loader.loadClass(AgentTest.class.getName()));
    assertThrows(ClassNotFoundException.class, () -> loader.loadClass(Agent.class.getName()));
  }

  // Looking for the event thread must start none: an agent that started AWT kept JVMs alive that
  // had no UI.
  @Test
  void findsAnEventThreadOnlyOnceTheApplicationHasStartedOne() throws IOException {
    // In a JVM where nothing has touched AWT, which this one may no longer be.
    try (OtherJvm other = OtherJvm.start("event-thread")) {
      assertEquals("found=false", other.answer());

      // Looking started nothing: asked again there is still none, and no thread of AWT's at all.
      assertEquals("found=false awt-threads=[]", other.answer());

      assertEquals(
          "found=true", other.answer(), "the application's own event thread was not found");
    }
  }

  /**
   * The wait is held up on purpose, where a busy machine holds it up by chance: before it starts,
   * in the middle of a look while it still looks often, and in the middle of a look once it looks
   * seldom.
   *
   * <p>What is measured is the pause between the end of one look and the beginning of the next,
   * which being held up can only lengthen. Which pause the wait owes is set by the wait's own
   * clock, which starts some time after the test's: so a look is taken for a late one only when it
   * ended a whole {@code slowAfterMs} after the first look began, by when the wait's clock has
   * surely passed it too. An earlier version of this test took every look after 200 ms of its own
   * clock for a late one, and failed on a busy machine with "two late looks were 24 ms apart": the
   * wait, started 25 ms after the test's clock, was still looking often, and rightly.
   */
  @Test
  void howeverTheThreadIsHeldUpTwoLooksAreNeverCloserThanThePauseOwedBetweenThem()
      throws Exception {
    long pollMs = 15;
    long slowAfterMs = 80;
    long slowPollMs = 60;

    List<long[]> looks = new ArrayList<>();

    long start = System.nanoTime();

    // Held between the test's clock and the wait's.
    Thread.sleep(25);

    Agent.awaitEventThread(
        () -> {
          long began = System.nanoTime() - start;

          // Held in the middle of the third look, and of the sixth for longer than a long pause.
          hold(looks.size() == 2 ? 35 : looks.size() == 5 ? 90 : 0);

          looks.add(new long[] {began, System.nanoTime() - start});

          return looks.size() >= 8;
        },
        pollMs,
        slowAfterMs,
        slowPollMs);

    assertEquals(8, looks.size(), "it stopped looking");

    // In nanoseconds, as the looks were timed. The wait counts whole milliseconds, so a look is
    // taken for a
    // late one only when it ended a millisecond more than the time for it after the first look
    // began.
    long millisecond = 1_000_000;

    long firstLookBegan = looks.get(0)[0];
    int longPauses = 0;

    for (int i = 1; i < looks.size(); i++) {
      long pause = looks.get(i)[0] - looks.get(i - 1)[1];
      long previousEnded = looks.get(i - 1)[1];

      // Never less than the short pause, whatever came before.
      assertTrue(
          pause >= (pollMs - 1) * millisecond,
          "look " + (i + 1) + " came " + pause / millisecond + " ms after the one before");

      // And never less than the long one, once the wait's own clock has surely passed the time for
      // it.
      if (previousEnded - firstLookBegan >= (slowAfterMs + 1) * millisecond) {
        assertTrue(
            pause >= (slowPollMs - 1) * millisecond,
            "look "
                + (i + 1)
                + " came "
                + pause / millisecond
                + " ms after a look that ended "
                + previousEnded / millisecond
                + " ms in: it made up for lost time");

        longPauses++;
      }
    }

    // The look that was held for longer than a long pause is among them: nothing was made up after
    // it.
    assertTrue(longPauses >= 2, "only " + longPauses + " long pauses were owed");
  }

  private static void hold(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * A jar made the way the agent jar is: a jar of classes nested under {@code lib/}, and beside it
   * things that are not the agent's classes.
   */
  private static Path agentJar(Path directory) throws IOException {
    Path nested = directory.resolve("nested.jar");

    try (OutputStream out = Files.newOutputStream(nested);
        JarOutputStream jar = new JarOutputStream(out);
        InputStream sample = AgentTest.class.getClassLoader().getResourceAsStream(SAMPLE_FILE)) {

      jar.putNextEntry(new JarEntry(SAMPLE_FILE));
      jar.write(sample.readAllBytes());
      jar.closeEntry();

      jar.putNextEntry(new JarEntry("META-INF/notes.txt"));
      jar.write("not a class".getBytes(StandardCharsets.UTF_8));
      jar.closeEntry();
    }

    Path agentJar = directory.resolve("agent.jar");

    try (OutputStream out = Files.newOutputStream(agentJar);
        JarOutputStream jar = new JarOutputStream(out)) {

      jar.putNextEntry(new JarEntry("lib/swing-agent-impl.jar"));
      jar.write(Files.readAllBytes(nested));
      jar.closeEntry();

      // A jar that is not under lib/, and a class that is not in a nested jar: neither is the
      // agent's.
      jar.putNextEntry(new JarEntry("elsewhere/other.jar"));
      jar.write(Files.readAllBytes(nested));
      jar.closeEntry();

      jar.putNextEntry(new JarEntry("lib/Loose.class"));
      jar.write(new byte[] {1, 2, 3});
      jar.closeEntry();
    }

    Files.delete(nested);

    return agentJar;
  }
}
