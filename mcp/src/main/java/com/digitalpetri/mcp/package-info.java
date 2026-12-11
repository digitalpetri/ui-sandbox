/**
 * An MCP server on the JDK alone: the stateless revision 2026-07-28 of the Model Context Protocol,
 * over its Streamable HTTP transport, for a server that offers tools.
 *
 * <p>A server says what it serves as {@link com.digitalpetri.mcp.Served}: its name, its {@link
 * com.digitalpetri.mcp.Tool}s, and what its answers carry besides. {@link
 * com.digitalpetri.mcp.McpServer} serves it. Reading a request, refusing one, the threads that do
 * it and the watch kept on them, and writing an answer or an error are here, once.
 *
 * <p>It needs nothing but the JDK, so that a server built on it can be a guest in someone else's
 * JVM and bring no library into it. What such a guest must not do, it does not do: it sets nothing
 * for the whole JVM, formats nothing through a locale, writes no file, and logs nothing.
 */
@NullMarked
package com.digitalpetri.mcp;

import org.jspecify.annotations.NullMarked;
