/**
 * The MCP server: the endpoint that speaks the protocol's stateless revision, on the JDK's own HTTP
 * server, and the seven tools with their input schemas.
 *
 * <p>Everything here loads in the agent's own class loader, never in the application's, and is made
 * of the JDK and the agent's own code alone.
 */
@NullMarked
package com.digitalpetri.swingagent.server;

import org.jspecify.annotations.NullMarked;
