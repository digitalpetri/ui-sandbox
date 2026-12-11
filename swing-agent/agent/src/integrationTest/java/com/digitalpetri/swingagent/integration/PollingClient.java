package com.digitalpetri.swingagent.integration;

import com.digitalpetri.swingagent.testing.AgentClient;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A client that never stops asking what is showing, as one that waits for a window does. Each round
 * is a {@code locate}, an {@code observe} and a {@code settle}.
 */
final class PollingClient implements AutoCloseable {

  private static final long PAUSE_MS = 20;

  private final AtomicInteger rounds = new AtomicInteger();
  private final AtomicBoolean polling = new AtomicBoolean(true);

  private final CountDownLatch ended = new CountDownLatch(1);

  private volatile boolean cutOff;

  private PollingClient() {}

  /** Connects to an agent and starts asking. */
  static PollingClient start(int port, String token) {
    PollingClient client = new PollingClient();

    Thread thread = new Thread(() -> client.poll(port, token), "polling-client");
    thread.setDaemon(true);
    thread.start();

    return client;
  }

  /** How many rounds the agent has answered so far. */
  int rounds() {
    return rounds.get();
  }

  /**
   * Waits for the agent to stop answering, and says whether the client was still asking when it
   * did. If so, the client kept asking for as long as there was an agent to ask.
   */
  boolean wasCutOff() throws InterruptedException {
    return ended.await(ProbeProcess.PATIENCE.toSeconds(), TimeUnit.SECONDS) && cutOff;
  }

  @Override
  public void close() {
    polling.set(false);
  }

  private void poll(int port, String token) {
    try (AgentClient agent = AgentClient.connect(port, token)) {
      while (polling.get()) {
        agent.call("locate", Map.of("query", Map.of("role", "frame")));
        agent.call("observe", Map.of());
        agent.call("settle", Map.of("quiet_ms", 10));

        rounds.incrementAndGet();

        Thread.sleep(PAUSE_MS);
      }
    } catch (RuntimeException e) {
      // The JVM it was talking to ended, which is what the tests that use this are about.
      cutOff = polling.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      ended.countDown();
    }
  }
}
