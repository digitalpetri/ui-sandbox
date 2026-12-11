package com.digitalpetri.mcp;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a server serves through the endpoint: who it is, its tools, and what its answers carry
 * besides what the protocol asks of every answer.
 *
 * <p>A server whose tools never change gives them with {@link #of}. One whose tools differ by
 * caller, or come and go, says which there are on each request.
 */
public interface Served {

  /** The server's name, as every result says who answers. */
  String name();

  /** The server's version, beside its name. */
  String version();

  /** What a model should know about the server as a whole, as discovery says. */
  String instructions();

  /**
   * The tools there are for a caller, in the order {@code tools/list} lists them, which is the same
   * order every time for the same tools. A call finds its tool among these, by name.
   */
  List<Tool> tools(Client client);

  /**
   * The extensions the server supports, each by its identifier with its settings, as discovery's
   * capabilities name them. None by default.
   */
  default Map<String, Object> extensions() {
    return Map.of();
  }

  /**
   * Asked before a request that has passed every check of the endpoint's is answered: a moment for
   * the server to look at what may have changed since the last.
   */
  default void beforeAnswering() {}

  /** What the {@code _meta} of every result carries besides who answers, in its order. */
  default Map<String, Object> meta() {
    return Map.of();
  }

  /** What the {@code _meta} of discovery's result carries besides, in its order. */
  default Map<String, Object> discovered(Client client) {
    return Map.of();
  }

  /** What the refusal of a tool there is not carries as its {@code data}, or null for nothing. */
  default @Nullable Map<String, Object> unknownTool() {
    return null;
  }

  /** Lets go of what is served, once the server has stopped. */
  default void close() {}

  /**
   * A server whose tools are always the same, for every caller.
   *
   * @param tools the tools, in the order they are listed.
   * @throws IllegalArgumentException if two tools have the same name.
   */
  static Served of(String name, String version, String instructions, List<Tool> tools) {
    List<Tool> fixed = List.copyOf(tools);
    Set<String> names = new HashSet<>();

    for (Tool tool : fixed) {
      if (!names.add(tool.name())) {
        throw new IllegalArgumentException("two tools are named " + tool.name());
      }
    }

    return new Served() {
      @Override
      public String name() {
        return name;
      }

      @Override
      public String version() {
        return version;
      }

      @Override
      public String instructions() {
        return instructions;
      }

      @Override
      public List<Tool> tools(Client client) {
        return fixed;
      }
    };
  }
}
