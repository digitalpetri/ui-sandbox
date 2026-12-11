/**
 * The entry point of the Swing agent: an MCP server that runs inside a Swing application's JVM.
 *
 * <p>{@link com.digitalpetri.swingagent.Agent} is the one class an application's class loader ever
 * sees. Everything else loads in a class loader of the agent's own.
 */
@NullMarked
package com.digitalpetri.swingagent;

import org.jspecify.annotations.NullMarked;
