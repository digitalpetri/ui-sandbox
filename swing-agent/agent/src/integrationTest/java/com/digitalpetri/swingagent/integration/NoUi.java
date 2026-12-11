package com.digitalpetri.swingagent.integration;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * An application with no UI at all, as most JVMs of a container are: a server, a build, a launcher
 * that starts another JVM and waits for it. It touches nothing of AWT, says that it runs, and ends
 * when its input does.
 */
public final class NoUi {

  private NoUi() {}

  /**
   * @param args none.
   * @throws IOException if standard input can't be read.
   */
  public static void main(String[] args) throws IOException {
    System.out.println("running");

    BufferedReader input =
        new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    while (input.readLine() != null) {
      // Nothing is asked of it.
    }

    System.out.println("finished");
  }
}
