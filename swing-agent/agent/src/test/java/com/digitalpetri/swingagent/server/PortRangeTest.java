package com.digitalpetri.swingagent.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.ui.SwingDriver;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;

/**
 * A server given a range of ports takes the first that is free. That is how several applications,
 * each with the agent and all with the same settings, come to serve side by side.
 */
class PortRangeTest {

  private static final String TOKEN = "port-range-token";

  private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

  // A port held by something that is no agent is passed over, as one an agent holds is.
  @Test
  void aPortSomethingElseHoldsIsPassedOver() throws Exception {
    int first = freeRange(2);

    // Not an agent: whatever else listens there.
    try (ServerSocket other = new ServerSocket()) {
      other.bind(new InetSocketAddress(LOOPBACK, first));

      try (AgentServer server = open(first, first + 1)) {
        assertEquals(first + 1, server.port());
      }
    }
  }

  // Every JVM of a container starts with the same range: a port is taken by binding, so two at once
  // never share one.
  @Test
  void serversStartedAtTheSameInstantWithTheSameRangeEachGetAPortOfTheirOwn() throws Exception {
    int servers = 6;
    int first = freeRange(servers);

    CyclicBarrier together = new CyclicBarrier(servers);
    ExecutorService starters = Executors.newFixedThreadPool(servers);
    List<AgentServer> started = new ArrayList<>();

    try {
      List<Future<AgentServer>> starting = new ArrayList<>();

      for (int i = 0; i < servers; i++) {
        Callable<AgentServer> start =
            () -> {
              together.await();

              return open(first, first + servers - 1);
            };

        starting.add(starters.submit(start));
      }

      for (Future<AgentServer> one : starting) {
        started.add(one.get());
      }

      // As many ports as servers, and all of the range.
      assertEquals(
          servers,
          started.stream().map(AgentServer::port).distinct().count(),
          started.stream().map(AgentServer::port).toList().toString());

      for (AgentServer server : started) {
        assertTrue(server.port() >= first && server.port() < first + servers, server.port() + "");
      }
    } finally {
      starters.shutdownNow();

      for (AgentServer server : started) {
        server.close();
      }
    }
  }

  private static AgentServer open(int firstPort, int lastPort) throws Exception {
    return AgentServer.open(
        new AgentConfig("127.0.0.1", firstPort, lastPort, TOKEN), new SwingDriver());
  }

  /**
   * So many ports in a row that are free at this moment, below the ports the system hands out by
   * itself.
   */
  private static int freeRange(int ports) throws IOException {
    for (int attempt = 0; attempt < 50; attempt++) {
      int first = 30_000 + ThreadLocalRandom.current().nextInt(2000);

      if (allFree(first, ports)) {
        return first;
      }
    }

    throw new IOException("found no " + ports + " free ports in a row");
  }

  private static boolean allFree(int first, int ports) throws IOException {
    for (int port = first; port < first + ports; port++) {
      try (ServerSocket socket = new ServerSocket()) {
        socket.setReuseAddress(false);
        socket.bind(new InetSocketAddress(LOOPBACK, port));
      } catch (BindException e) {
        return false;
      }
    }

    return true;
  }
}
