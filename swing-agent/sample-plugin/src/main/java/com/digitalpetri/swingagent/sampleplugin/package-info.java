/**
 * A plugin for the sample application, and an example of one.
 *
 * <p>The sample application has a picture of a valve that it paints itself. To the agent that is a
 * rectangle: nothing says whether the valve is open, and the only way to turn it is a click at a
 * point. This plugin links against the application's own classes and says what the picture is, so
 * that a caller finds it by its label, reads from its state whether the valve is open, and turns
 * the valve by an item's name. It also adds two tools: one for something the window shows nowhere,
 * and one that puts the valve where it is told, which acts and so is for fixtures alone: the agent
 * offers it only to a client that declares the audience extension.
 */
@NullMarked
package com.digitalpetri.swingagent.sampleplugin;

import org.jspecify.annotations.NullMarked;
