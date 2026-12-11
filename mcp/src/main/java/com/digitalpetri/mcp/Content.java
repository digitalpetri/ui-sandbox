package com.digitalpetri.mcp;

/** A piece of a tool's result, as its {@code content} lists it. */
public sealed interface Content {

  /** A text. */
  static Text text(String text) {
    return new Text(text);
  }

  /** A PNG picture. */
  static Image png(Picture picture) {
    return new Image("image/png", picture);
  }

  /**
   * Text, for a model to read.
   *
   * @param text the text.
   */
  record Text(String text) implements Content {}

  /**
   * A picture, which is sent as Base64 a piece at a time and is never held as one text.
   *
   * @param mimeType what kind of picture it is, such as {@code image/png}.
   * @param picture its bytes.
   */
  record Image(String mimeType, Picture picture) implements Content {}
}
