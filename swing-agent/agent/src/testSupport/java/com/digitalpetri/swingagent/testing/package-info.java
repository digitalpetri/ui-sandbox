/**
 * What the agent's unit tests and integration tests share: a small MCP client of their own, which
 * speaks to an agent the way any client would, and helpers for reading the JSON the tools return.
 *
 * <p>{@link com.digitalpetri.swingagent.testing.McpClient} and {@link
 * com.digitalpetri.swingagent.testing.McpException} are the client. They depend on the JDK's HTTP
 * client and Jackson, and on nothing of the agent's.
 */
@NullMarked
package com.digitalpetri.swingagent.testing;

import org.jspecify.annotations.NullMarked;
