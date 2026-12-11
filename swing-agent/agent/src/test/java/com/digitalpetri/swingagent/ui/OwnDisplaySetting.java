package com.digitalpetri.swingagent.ui;

/**
 * Lets a test outside this package read the name of the setting the tools name when the display may
 * be a person's.
 */
public final class OwnDisplaySetting {

  private OwnDisplaySetting() {}

  /** The setting's name, as a refusal gives it. */
  public static String name() {
    return RealInput.SETTING;
  }
}
