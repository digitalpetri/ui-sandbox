package com.digitalpetri.swingagent.sample;

import javax.swing.DefaultListModel;
import javax.swing.JLabel;

/**
 * Where the application says what just happened: the status line, and for events worth keeping, the
 * log.
 */
final class Journal {

  private final JLabel status = new JLabel("Ready");
  private final DefaultListModel<String> log = new DefaultListModel<>();

  Journal() {
    status.setName("status");
  }

  JLabel status() {
    return status;
  }

  DefaultListModel<String> log() {
    return log;
  }

  /** Shows a message on the status line. */
  void note(String message) {
    status.setText(message);
    SampleApp.publishStatus(message);
  }

  /** Shows an event on the status line and keeps it in the log. */
  void record(String event) {
    log.addElement(event);
    status.setText(event);
    SampleApp.publishStatus(event);
  }

  void clear() {
    log.clear();
    status.setText("Log cleared");
    SampleApp.publishStatus("Log cleared");
  }
}
