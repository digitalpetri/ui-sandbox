package com.digitalpetri.swingagent.sample;

import javax.swing.JFrame;

/**
 * The application's main window, as a class of the application's own.
 *
 * <p>It adds nothing to a frame. It is a class so that the window says which class loader the
 * application is in: a launcher that loads an application in a class loader of its own shows a
 * window whose class comes from that loader, and whoever has to find the application's classes can
 * ask the window.
 */
final class MainWindow extends JFrame {

  private static final long serialVersionUID = 1L;

  MainWindow(String title) {
    super(title);
  }
}
