/**
 * Everything that touches Swing: the snapshot of what is showing, queries and scopes, the actions
 * and the three ways to carry them out, {@code settle}, {@code read} and screenshots.
 *
 * <p>{@link com.digitalpetri.swingagent.ui.SwingDriver} is the entry point, and the only class here
 * that a server thread calls. It links against JDK types only, never against an application's
 * classes.
 */
@NullMarked
package com.digitalpetri.swingagent.ui;

import org.jspecify.annotations.NullMarked;
