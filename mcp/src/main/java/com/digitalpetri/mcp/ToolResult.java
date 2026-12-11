package com.digitalpetri.mcp;

import com.digitalpetri.mcp.json.Json;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What a tool answers a call with.
 *
 * @param content what the result says, in its order.
 * @param structuredContent the result as one JSON object, as the tool's output schema describes it,
 *     or null if it has none.
 * @param isError whether the tool failed. A failure is a result, which a model reads, and not an
 *     error of the protocol's.
 * @param afterSending run once the result is out of hand: sent whole, or given up on.
 */
public record ToolResult(
    List<Content> content,
    @Nullable Map<String, Object> structuredContent,
    boolean isError,
    Runnable afterSending) {

  /** A result with nothing to let go of once it is sent. */
  public ToolResult(
      List<Content> content, @Nullable Map<String, Object> structuredContent, boolean isError) {
    this(content, structuredContent, isError, () -> {});
  }

  /** A result that is one text. */
  public static ToolResult text(String text) {
    return new ToolResult(List.of(Content.text(text)), null, false);
  }

  /** A failure of the tool, which says what went wrong. */
  public static ToolResult error(String message) {
    return new ToolResult(List.of(Content.text(message)), null, true);
  }

  /**
   * A result that is one JSON object: as structured content, and as its JSON text too, for a client
   * that reads only text, as the revision asks.
   *
   * @param value the object, made of what {@link Json} writes.
   */
  public static ToolResult structured(Map<String, Object> value) {
    return new ToolResult(List.of(Content.text(Json.write(value))), value, false);
  }
}
