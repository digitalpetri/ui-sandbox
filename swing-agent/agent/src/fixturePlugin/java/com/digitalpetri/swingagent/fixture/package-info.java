/**
 * A plugin of the integration tests' own, built into a jar that is on no class path: the agent
 * finds it in a plugin directory, and its classes come from the class loader the agent makes over
 * that jar and from nowhere else.
 *
 * <p>The sample application's plugin is the example of a plugin. This one is here to say what a
 * plugin's tool finds around itself when it runs, which no example would.
 */
@NullMarked
package com.digitalpetri.swingagent.fixture;

import org.jspecify.annotations.NullMarked;
