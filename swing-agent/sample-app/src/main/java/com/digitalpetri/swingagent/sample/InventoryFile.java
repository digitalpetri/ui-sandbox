package com.digitalpetri.swingagent.sample;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import org.jspecify.annotations.Nullable;

/**
 * Writes what the application holds to a JSON file, so that a test can check a result without
 * asking the UI: the items, the setpoint and the valve.
 *
 * <p>The file is replaced in one move, so a reader never sees half of it. The application has no
 * dependencies, which is why the JSON is written by hand.
 */
final class InventoryFile {

  /** The system property that names the file. It wins over the environment variable. */
  static final String PROPERTY = "sample.data.file";

  /** The environment variable that names the file. */
  static final String VARIABLE = "SAMPLE_DATA_FILE";

  /** Written by its owner, read by everyone: {@code rw-r--r--}. */
  private static final Set<PosixFilePermission> READ_BY_ALL =
      PosixFilePermissions.fromString("rw-r--r--");

  private final Path file;

  InventoryFile(Path file) {
    this.file = file.toAbsolutePath();
  }

  /** The file this process was asked to write, if it was asked. */
  static Optional<InventoryFile> fromEnvironment() {
    return configured(System.getProperty(PROPERTY), System.getenv(VARIABLE));
  }

  /**
   * The file named by the system property, or else by the environment variable; empty if neither
   * names one.
   */
  static Optional<InventoryFile> configured(@Nullable String property, @Nullable String variable) {
    String path = isSet(property) ? property : variable;

    return isSet(path) ? Optional.of(new InventoryFile(Path.of(path.trim()))) : Optional.empty();
  }

  Path path() {
    return file;
  }

  /** Replaces the file with the state, whole: a reader gets the file as it was or as it is now. */
  void write(Published.State state) throws IOException {
    Path directory = file.getParent();
    Files.createDirectories(directory);

    Path draft = Files.createTempFile(directory, file.getFileName().toString(), ".tmp");

    try {
      Files.writeString(draft, render(state), StandardCharsets.UTF_8);
      letOthersRead(draft);
      Files.move(draft, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(draft);
    }
  }

  /**
   * Makes a file readable by everyone, where the file system knows of owners and others. The file
   * is there to be read by somebody else, who may well be another user: a check that runs on the
   * host of a container. A draft is made for its owner alone, and the file that replaces the old
   * one is the draft.
   */
  private static void letOthersRead(Path draft) throws IOException {
    PosixFileAttributeView permissions =
        Files.getFileAttributeView(draft, PosixFileAttributeView.class);

    if (permissions != null) {
      permissions.setPermissions(READ_BY_ALL);
    }
  }

  /**
   * The state as a JSON document: {@code {"items": [{"id": ..., "name": ..., ...}], "setpoint":
   * 42.5, "valve": "closed", "gestures": [{"kind": "drop", "what": "Pump", "where": "Line 2"}]}}.
   *
   * <p>The setpoint is a number, written as the plant writes it. The valve is {@code open} or
   * {@code closed}.
   */
  static String render(Published.State state) {
    StringJoiner entries = new StringJoiner(",\n", "\n", "\n  ").setEmptyValue("");

    for (Item item : state.items()) {
      entries.add(render(item));
    }

    StringJoiner gestures = new StringJoiner(",\n", "\n", "\n  ").setEmptyValue("");

    for (Gesture gesture : state.gestures()) {
      gestures.add(
          "    {\"kind\": "
              + quote(gesture.kind())
              + ", \"what\": "
              + quote(gesture.what())
              + ", \"where\": "
              + quote(gesture.where())
              + "}");
    }

    return "{\n"
        + "  \"items\": ["
        + entries
        + "],\n"
        + "  \"setpoint\": "
        + state.setpoint()
        + ",\n"
        + "  \"valve\": "
        + quote(state.valveOpen() ? "open" : "closed")
        + ",\n"
        + "  \"gestures\": ["
        + gestures
        + "]\n"
        + "}\n";
  }

  private static String render(Item item) {
    String alarm =
        "{\"enabled\": "
            + item.alarm().enabled()
            + ", \"limit\": "
            + quote(item.alarm().limit())
            + "}";

    return "    {\n"
        + "      \"id\": "
        + quote(item.id())
        + ",\n"
        + "      \"name\": "
        + quote(item.name())
        + ",\n"
        + "      \"type\": "
        + quote(item.type())
        + ",\n"
        + "      \"value\": "
        + quote(item.value())
        + ",\n"
        + "      \"enabled\": "
        + item.enabled()
        + ",\n"
        + "      \"alarm\": "
        + alarm
        + "\n"
        + "    }";
  }

  /** A JSON string literal. */
  static String quote(String text) {
    StringBuilder json = new StringBuilder("\"");

    for (int i = 0; i < text.length(); i++) {
      char character = text.charAt(i);

      switch (character) {
        case '"' -> json.append("\\\"");
        case '\\' -> json.append("\\\\");
        case '\n' -> json.append("\\n");
        case '\r' -> json.append("\\r");
        case '\t' -> json.append("\\t");
        default -> {
          if (character < ' ') {
            json.append(String.format("\\u%04x", (int) character));
          } else {
            json.append(character);
          }
        }
      }
    }

    return json.append('"').toString();
  }

  private static boolean isSet(@Nullable String value) {
    return value != null && !value.isBlank();
  }
}
