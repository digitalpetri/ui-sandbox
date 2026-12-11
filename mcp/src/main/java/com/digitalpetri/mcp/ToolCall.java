package com.digitalpetri.mcp;

import java.util.Map;

/**
 * One call of a tool, as its handler gets it.
 *
 * @param arguments the call's arguments, as JSON is read: see {@link
 *     com.digitalpetri.mcp.json.Json}. They are not checked against the tool's input schema: that
 *     is the handler's to do.
 * @param client who calls.
 */
public record ToolCall(Map<String, Object> arguments, Client client) {}
