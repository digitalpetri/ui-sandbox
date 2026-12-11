package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import org.jspecify.annotations.Nullable;

/**
 * Where the agent's own code asks what a plugin says of a component.
 *
 * <p>There is one for the JVM, as there is one agent in a JVM. With no plugin, and where the plugin
 * API is not there at all, nothing is said of any component and asking costs one field read.
 */
public final class Describers {

  /** What says something of components: the plugins that were taken in. */
  public interface Source {

    /**
     * What a plugin says of a component; null if no describer speaks for its class. Called on the
     * event thread. It never throws: a describer that throws is reported in what is returned.
     */
    @Nullable Described of(Component component);

    /**
     * Told that a look at the UI begins: every describer's time within one look is counted from
     * here.
     */
    default void lookBegins() {}

    /** Told that a caller ran out of time while work of its was on the event thread. */
    default void aCallRanOut() {}
  }

  private static final Source NONE = component -> null;

  private static volatile Source source = NONE;

  private Describers() {}

  /** Says who is asked from now on; null for nobody. */
  public static void use(@Nullable Source describers) {
    source = describers != null ? describers : NONE;
  }

  static @Nullable Described of(Component component) {
    return source.of(component);
  }

  static void lookBegins() {
    source.lookBegins();
  }

  static void aCallRanOut() {
    source.aCallRanOut();
  }
}
