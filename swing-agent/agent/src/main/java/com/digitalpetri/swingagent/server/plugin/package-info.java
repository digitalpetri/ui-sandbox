/**
 * The agent's plugin host boundary: jar scanning, schema sanitization, tool hosting, and component
 * describer hosting.
 *
 * <p>Classes in this package are the only classes of the agent that name the optional plugin API
 * ({@code com.digitalpetri.swingagent.plugin}). Nothing outside this package may reference any
 * class here; {@link com.digitalpetri.swingagent.server.PluginPoint#of} loads {@link
 * com.digitalpetri.swingagent.server.plugin.PluginHost} by name only when the API jar is present.
 */
@NullMarked
package com.digitalpetri.swingagent.server.plugin;

import org.jspecify.annotations.NullMarked;
