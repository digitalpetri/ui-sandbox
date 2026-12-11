/**
 * JSON, read and written by this module itself.
 *
 * <p>A server built on this module may be a guest in an application's JVM, and must bring no
 * library into it, a JSON library included: one such library asked for the JVM's default time zone
 * as it initialized, which settles the zone for the application. What is here is RFC 8259 and
 * nothing more: one value in, one value out, with the bounds a server needs on what it reads.
 */
@NullMarked
package com.digitalpetri.mcp.json;

import org.jspecify.annotations.NullMarked;
