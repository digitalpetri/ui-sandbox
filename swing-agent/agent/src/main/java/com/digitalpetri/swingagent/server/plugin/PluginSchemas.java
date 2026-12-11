package com.digitalpetri.swingagent.server.plugin;

import com.digitalpetri.mcp.json.Json;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Plugin and tool identifier validation, text bounds, refusal signaling, and defensive JSON schema
 * sanitization for {@link PluginHost}.
 */
final class PluginSchemas {

  /** A plugin's id and a tool's name. */
  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,31}");

  static final int MAX_REFUSALS = 32;
  static final int MAX_DESCRIPTION_CHARS = 4_000;
  static final int MAX_SCHEMA_CHARS = 65_536;
  static final int MAX_VERSION_CHARS = 64;

  private PluginSchemas() {}

  /** Why a plugin is refused. */
  static final class Refused extends Exception {

    private static final long serialVersionUID = 1L;

    /** Why, as discovery says it to every caller: the message, unless that says too much. */
    final String published;

    Refused(String why) {
      this(why, why);
    }

    /**
     * @param why why, as it is written on standard error.
     * @param published why, as discovery says it: without what not every caller is to be told.
     */
    Refused(String why, String published) {
      super(why);

      this.published = published;
    }
  }

  static boolean isValidName(@Nullable String name) {
    return name != null && NAME.matcher(name).matches();
  }

  static String cut(String text, int limit) {
    return text.length() <= limit ? text : text.substring(0, limit);
  }

  /**
   * Validates and defensively copies a plugin tool's JSON input schema by round-tripping it through
   * JSON serialization so nothing mutable of the plugin's own is served.
   */
  static Map<String, Object> sanitizeSchema(@Nullable Map<String, Object> schema, String servedAs)
      throws Refused {
    if (schema == null || !"object".equals(schema.get("type"))) {
      throw new Refused("the schema of its tool " + servedAs + " is no object's");
    }

    try {
      String written = Json.write(schema);

      if (written.length() > MAX_SCHEMA_CHARS) {
        throw new Refused(
            "the schema of its tool "
                + servedAs
                + " is "
                + written.length()
                + " characters as JSON; at most "
                + MAX_SCHEMA_CHARS);
      }

      return asObject(Json.parse(written));
    } catch (Refused e) {
      throw e;
    } catch (Exception | StackOverflowError e) {
      throw new Refused("the schema of its tool " + servedAs + " is no JSON: " + e);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asObject(Object parsed) throws Refused {
    if (parsed instanceof Map<?, ?> map) {
      return (Map<String, Object>) map;
    }

    throw new Refused("a schema is no object");
  }
}
