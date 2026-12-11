package com.digitalpetri.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A tool as {@code tools/list} lists it, and the handler that answers its calls.
 *
 * @param name the tool's name, unique among a server's tools.
 * @param description what the tool does, for a model to read.
 * @param inputSchema the JSON Schema of its arguments, an object's.
 * @param outputSchema the JSON Schema of its structured content, or null if it has none.
 * @param hints what the tool says of itself. A client must not trust them, and a server's own
 *     checks never rely on them.
 * @param meta what the tool's {@code _meta} carries, or nothing.
 * @param handler what answers a call.
 */
public record Tool(
    String name,
    String description,
    Map<String, Object> inputSchema,
    @Nullable Map<String, Object> outputSchema,
    Hints hints,
    Map<String, Object> meta,
    Handler handler) {

  /** A tool with no output schema and nothing in its {@code _meta}. */
  public Tool(
      String name,
      String description,
      Map<String, Object> inputSchema,
      Hints hints,
      Handler handler) {
    this(name, description, inputSchema, null, hints, Map.of(), handler);
  }

  /** The same tool, with the JSON Schema of its structured content. */
  public Tool withOutputSchema(Map<String, Object> schema) {
    return new Tool(name, description, inputSchema, schema, hints, meta, handler);
  }

  /** The same tool, with what its {@code _meta} carries. */
  public Tool withMeta(Map<String, Object> meta) {
    return new Tool(name, description, inputSchema, outputSchema, hints, meta, handler);
  }

  /** The tool as {@code tools/list} lists it. */
  Map<String, Object> listed() {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put("name", name);
    json.put("description", description);
    json.put("inputSchema", inputSchema);

    if (outputSchema != null) {
      json.put("outputSchema", outputSchema);
    }

    Map<String, Object> annotations = hints.annotations();

    if (!annotations.isEmpty()) {
      json.put("annotations", annotations);
    }

    if (!meta.isEmpty()) {
      json.put(Mcp.META, meta);
    }

    return json;
  }

  /** Answers a call of a tool. */
  @FunctionalInterface
  public interface Handler {

    /**
     * Answers a call. A failure of the tool, a fault in its arguments included, is a result that
     * says so: see {@link ToolResult#error(String)}. Anything thrown is answered as a failure of
     * the tool, too.
     */
    ToolResult call(ToolCall call);
  }

  /**
   * What a tool says of itself. A hint left null is not said, and a client takes the default the
   * protocol gives it.
   *
   * @param readOnly whether the tool changes nothing. The protocol's default is false.
   * @param destructive whether a tool that changes something may undo or remove what was there. The
   *     protocol's default is true.
   * @param idempotent whether calling it again with the same arguments changes nothing more. The
   *     protocol's default is false.
   * @param openWorld whether it reaches beyond the server, to things the server does not hold. The
   *     protocol's default is true.
   */
  public record Hints(
      @Nullable Boolean readOnly,
      @Nullable Boolean destructive,
      @Nullable Boolean idempotent,
      @Nullable Boolean openWorld) {

    /** No hint said. */
    public static final Hints NONE = new Hints(null, null, null, null);

    public Hints withReadOnly(boolean readOnly) {
      return new Hints(readOnly, destructive, idempotent, openWorld);
    }

    public Hints withDestructive(boolean destructive) {
      return new Hints(readOnly, destructive, idempotent, openWorld);
    }

    public Hints withIdempotent(boolean idempotent) {
      return new Hints(readOnly, destructive, idempotent, openWorld);
    }

    public Hints withOpenWorld(boolean openWorld) {
      return new Hints(readOnly, destructive, idempotent, openWorld);
    }

    /** The hints that are said, as a tool's {@code annotations}. */
    Map<String, Object> annotations() {
      Map<String, Object> annotations = new LinkedHashMap<>();

      if (readOnly != null) {
        annotations.put("readOnlyHint", readOnly);
      }

      if (destructive != null) {
        annotations.put("destructiveHint", destructive);
      }

      if (idempotent != null) {
        annotations.put("idempotentHint", idempotent);
      }

      if (openWorld != null) {
        annotations.put("openWorldHint", openWorld);
      }

      return annotations;
    }
  }
}
