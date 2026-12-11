package com.digitalpetri.swingagent.ui;

import java.util.Map;

/**
 * A captured image.
 *
 * @param description where the pixels came from, and how.
 * @param png the encoded image, in the blocks it was written in.
 * @param taken to be run once the image has been taken, or dropped: it lets the next one be made.
 */
public record Screenshot(Map<String, Object> description, Blocks png, Runnable taken) {

  /** An image that nobody waits behind. */
  Screenshot(Map<String, Object> description, Blocks png) {
    this(description, png, () -> {});
  }
}
