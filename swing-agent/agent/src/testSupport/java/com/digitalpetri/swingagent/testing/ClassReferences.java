package com.digitalpetri.swingagent.testing;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads, from a compiled class, which fields and methods of other classes it refers to.
 *
 * <p>That is everything the class could read or call by name, whether or not it ever does. A test
 * that wants to know a library can't reach something, a system property for one, asks this of every
 * class in the library.
 */
public final class ClassReferences {

  private static final int UTF8 = 1;
  private static final int CLASS = 7;
  private static final int FIELD = 9;
  private static final int METHOD = 10;
  private static final int INTERFACE_METHOD = 11;

  private static final Pattern IN_DESCRIPTOR =
      Pattern.compile("L([A-Za-z_$][\\w$]*(?:/[\\w$]+)+)[;<]");

  private ClassReferences() {}

  /**
   * The fields and methods a class refers to.
   *
   * @param classFile the class file's bytes.
   * @return each as {@code owner.name}, the owner with slashes: {@code
   *     java/lang/System.getProperty}.
   * @throws IOException if the bytes are not a class file.
   */
  public static Set<String> of(InputStream classFile) throws IOException {
    Pool pool = Pool.read(classFile);

    Set<String> references = new TreeSet<>();

    for (int i = 1; i < pool.tags.length; i++) {
      if (pool.tags[i] == FIELD || pool.tags[i] == METHOD || pool.tags[i] == INTERFACE_METHOD) {
        String owner = pool.texts[pool.first[pool.first[i]]];
        String name = pool.texts[pool.first[pool.second[i]]];

        references.add(owner + "." + name);
      }
    }

    return references;
  }

  /**
   * The classes a class names: those it refers to, and those in the types of its fields, its
   * methods and its annotations.
   *
   * @param classFile the class file's bytes.
   * @return each with slashes: {@code java/lang/String}. Arrays are given as what they hold, and
   *     primitives are left out.
   * @throws IOException if the bytes are not a class file.
   */
  public static Set<String> classesOf(InputStream classFile) throws IOException {
    Pool pool = Pool.read(classFile);

    Set<String> classes = new TreeSet<>();

    for (int i = 1; i < pool.tags.length; i++) {
      if (pool.tags[i] == CLASS) {
        String name = pool.texts[pool.first[i]];

        // An array's class is named by its descriptor, which the pass below reads.
        if (!name.startsWith("[")) {
          classes.add(name);
        }
      }

      // A descriptor or a signature names a class as L, its name with slashes, and a semicolon or
      // the
      // start of its type arguments. Text that only looks like one names nothing that could be
      // loaded,
      // and is reported all the same: better a false alarm than a class missed.
      if (pool.tags[i] == UTF8) {
        Matcher named = IN_DESCRIPTOR.matcher(pool.texts[i]);

        while (named.find()) {
          classes.add(named.group(1));
        }
      }
    }

    return classes;
  }

  /**
   * A class file's constant pool: for each entry its tag, its text if it is text, and what it
   * points to.
   */
  private record Pool(int[] tags, String[] texts, int[] first, int[] second) {

    static Pool read(InputStream classFile) throws IOException {
      DataInputStream in = new DataInputStream(classFile);

      in.readInt();
      in.readUnsignedShort();
      in.readUnsignedShort();

      int count = in.readUnsignedShort();

      int[] tags = new int[count];
      String[] texts = new String[count];
      int[] first = new int[count];
      int[] second = new int[count];

      for (int i = 1; i < count; i++) {
        tags[i] = in.readUnsignedByte();

        switch (tags[i]) {
          case UTF8 -> texts[i] = in.readUTF();
          case 3, 4 -> in.readInt();
          case 5, 6 -> {
            // A long or a double takes two places in the pool.
            in.readLong();
            i++;
          }
          case CLASS, 8, 16, 19, 20 -> first[i] = in.readUnsignedShort();
          case FIELD, METHOD, INTERFACE_METHOD, 12, 17, 18 -> {
            first[i] = in.readUnsignedShort();
            second[i] = in.readUnsignedShort();
          }
          case 15 -> {
            in.readUnsignedByte();
            in.readUnsignedShort();
          }
          default -> throw new IOException("not a class file: constant pool tag " + tags[i]);
        }
      }

      return new Pool(tags, texts, first, second);
    }
  }
}
