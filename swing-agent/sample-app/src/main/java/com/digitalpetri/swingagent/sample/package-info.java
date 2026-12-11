/**
 * A small Swing application for the agent to drive.
 *
 * <p>It mixes the habits of real applications on purpose: some components have names and some have
 * nothing that identifies them, one field is tied to its label and one merely sits next to it, two
 * buttons share a caption, one tree node loads its children late, one component paints itself, a
 * property table shows the same key in two rows, a text area is taller than its scroll pane, and a
 * strip is wider than the window. It also writes its data to a file, so that a test can check a
 * result without trusting the UI.
 *
 * <p>Asked to, it is more than a window, so that one test can cross every kind of surface without a
 * larger application: a web page that shows what the window shows, a setpoint that is written on
 * either and seen on both, a clock that never stands still, a valve that is only painted, and a
 * second application that it starts. Each is switched on by a setting of its own, which {@link
 * com.digitalpetri.swingagent.sample.Settings} lists. With none of them it is the window it always
 * was.
 */
@NullMarked
package com.digitalpetri.swingagent.sample;

import org.jspecify.annotations.NullMarked;
