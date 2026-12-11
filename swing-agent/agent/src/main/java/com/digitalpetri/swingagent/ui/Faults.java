package com.digitalpetri.swingagent.ui;

/**
 * Tells what a component threw from what the JVM threw.
 *
 * <p>The agent asks components about themselves, and a component is the application's code: it may
 * throw anything. Whatever it throws is that component's fault and is reported with it, an {@link
 * Error} included, such as a failed assertion or a class that is missing. The rest of the UI is
 * read all the same.
 *
 * <p>One kind is no component's fault: the JVM's own distress, a {@link VirtualMachineError}, such
 * as running out of memory or of stack. Nothing more can be asked then, and it is left to the call
 * as a whole.
 */
final class Faults {

  private Faults() {}

  /**
   * Throws on what is the JVM's own, and returns for what a component threw.
   *
   * @param thrown what was caught where a component was asked about itself.
   */
  static void unlessTheJvms(Throwable thrown) {
    if (thrown instanceof VirtualMachineError distress) {
      throw distress;
    }
  }
}
