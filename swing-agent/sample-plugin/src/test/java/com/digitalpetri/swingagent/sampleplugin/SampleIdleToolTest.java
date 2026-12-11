package com.digitalpetri.swingagent.sampleplugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentToolException;
import java.awt.Component;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Headless checks for {@link SamplePlugin.IdleTool}'s idle contract. */
class SampleIdleToolTest {

  private static final AgentContext INLINE_CONTEXT =
      new AgentContext() {
        @Override
        public @Nullable Component resolve(String ref) {
          return null;
        }

        @Override
        public String refOf(Component component) {
          return "c0";
        }

        @Override
        public <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMillis)
            throws AgentToolException {
          try {
            return work.call();
          } catch (AgentToolException e) {
            throw e;
          } catch (Exception e) {
            throw new AgentToolException("internal", String.valueOf(e.getMessage()));
          }
        }
      };

  // Guards the idle tool contract: without wait it answers from the published snapshot without
  // touching the EDT; with wait=true it blocks until work finishes; and when timeout_ms expires
  // while work stays in flight it fails with error code "timeout".
  @Test
  void idleToolFollowsWaitAndTimeoutContract() throws Exception {
    AtomicInteger pending = new AtomicInteger(1);
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<String> status = new AtomicReference<>("Fetching echo...");

    AgentContext noEdtContext =
        new AgentContext() {
          @Override
          public @Nullable Component resolve(String ref) {
            return null;
          }

          @Override
          public String refOf(Component component) {
            return "c0";
          }

          @Override
          public <T extends @Nullable Object> T onEventThread(
              Callable<T> work, long timeoutMillis) {
            throw new AssertionError("status-only call must not block on the EDT");
          }
        };

    SamplePlugin.IdleTool nonBlocking =
        new SamplePlugin.IdleTool(
            noEdtContext,
            pending::get,
            timeoutMs -> done.await(timeoutMs, TimeUnit.MILLISECONDS),
            status::get);

    // Without wait: answers immediately from the published snapshot without calling onEventThread.
    Map<String, Object> busy = nonBlocking.call(Map.of());
    assertEquals(Boolean.FALSE, busy.get("idle"));
    assertEquals(1, busy.get("inFlight"));
    assertEquals("Fetching echo...", busy.get("status"));

    SamplePlugin.IdleTool tool =
        new SamplePlugin.IdleTool(
            INLINE_CONTEXT,
            pending::get,
            timeoutMs -> done.await(timeoutMs, TimeUnit.MILLISECONDS),
            status::get);

    // With wait=true and a short timeout while still busy: fails with code "timeout".
    AgentToolException timedOut =
        assertThrows(
            AgentToolException.class, () -> tool.call(Map.of("wait", true, "timeout_ms", 40)));
    assertEquals("timeout", timedOut.code());

    // When background work finishes before timeout_ms: wait=true returns idle=true, inFlight=0.
    Thread finisher =
        new Thread(() -> {
          try {
            Thread.sleep(50);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          status.set("Echo: done");
          pending.set(0);
          done.countDown();
        });
    finisher.start();

    Map<String, Object> settled = tool.call(Map.of("wait", true, "timeout_ms", 2_000));
    finisher.join(2_000);
    assertFalse(finisher.isAlive());
    assertEquals(Boolean.TRUE, settled.get("idle"));
    assertEquals(0, settled.get("inFlight"));
    assertEquals("Echo: done", settled.get("status"));

    // Invalid arguments are refused with invalid_argument.
    AgentToolException bad =
        assertThrows(AgentToolException.class, () -> tool.call(Map.of("wait", "yes")));
    assertEquals("invalid_argument", bad.code());
    assertTrue(tool.readOnly());
  }

  // Guards the final EDT busy recheck: if new work starts after await returns zero and before the
  // EDT snapshot executes, IdleTool must loop and wait for the restarted work instead of returning
  // the busy snapshot.
  @Test
  void waitRechecksBusyStateOnEdtWhenWorkRestarts() throws Exception {
    AtomicInteger pending = new AtomicInteger(0);
    AtomicInteger awaitCalls = new AtomicInteger(0);
    AtomicInteger edtCalls = new AtomicInteger(0);
    AtomicReference<String> status = new AtomicReference<>("Initial");

    AgentContext restartingContext =
        new AgentContext() {
          @Override
          public @Nullable Component resolve(String ref) {
            return null;
          }

          @Override
          public String refOf(Component component) {
            return "c0";
          }

          @Override
          public <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMillis)
              throws AgentToolException {
            if (edtCalls.incrementAndGet() == 1) {
              // Work restarted before the first EDT recheck ran.
              pending.set(1);
              status.set("Restarted");
            }
            try {
              return work.call();
            } catch (AgentToolException e) {
              throw e;
            } catch (Exception e) {
              throw new AgentToolException("internal", String.valueOf(e.getMessage()));
            }
          }
        };

    SamplePlugin.IdleTool tool =
        new SamplePlugin.IdleTool(
            restartingContext,
            pending::get,
            timeoutMs -> {
              if (awaitCalls.incrementAndGet() >= 2) {
                pending.set(0);
                status.set("Settled");
              }
              return true;
            },
            status::get);

    Map<String, Object> result = tool.call(Map.of("wait", true, "timeout_ms", 2_000));
    assertEquals(Boolean.TRUE, result.get("idle"));
    assertEquals(0, result.get("inFlight"));
    assertEquals("Settled", result.get("status"));
    assertEquals(2, awaitCalls.get());
    assertEquals(2, edtCalls.get());
  }

  // Guards the single-deadline contract across await and the EDT recheck: the EDT hop receives the
  // remaining deadline (neither floored to 100 ms nor capped at 2000 ms), and an edt_timeout from
  // the agent context is translated to the idle contract's "timeout" error code.
  @Test
  void singleDeadlineBoundsEdtRecheckAndTranslatesEdtTimeout() throws Exception {
    AtomicLong seenEdtTimeout = new AtomicLong(-1);

    AgentContext recordingContext =
        new AgentContext() {
          @Override
          public @Nullable Component resolve(String ref) {
            return null;
          }

          @Override
          public String refOf(Component component) {
            return "c0";
          }

          @Override
          public <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMillis)
              throws AgentToolException {
            seenEdtTimeout.set(timeoutMillis);
            try {
              return work.call();
            } catch (AgentToolException e) {
              throw e;
            } catch (Exception e) {
              throw new AgentToolException("internal", String.valueOf(e.getMessage()));
            }
          }
        };

    SamplePlugin.IdleTool tool =
        new SamplePlugin.IdleTool(recordingContext, () -> 0, timeoutMs -> true, () -> "Ready");

    // A 10 ms deadline must not be floored up to 100 ms.
    tool.call(Map.of("wait", true, "timeout_ms", 10));
    assertTrue(
        seenEdtTimeout.get() >= 1 && seenEdtTimeout.get() <= 10,
        "expected EDT budget within 1..10 ms, got " + seenEdtTimeout.get());

    // A 5000 ms deadline must not be capped down at 2000 ms.
    tool.call(Map.of("wait", true, "timeout_ms", 5_000));
    assertTrue(
        seenEdtTimeout.get() > 2_000 && seenEdtTimeout.get() <= 5_000,
        "expected EDT budget above 2000 ms, got " + seenEdtTimeout.get());

    // An edt_timeout on the EDT hop maps to the idle tool contract's "timeout" code.
    AgentContext timingOutContext =
        new AgentContext() {
          @Override
          public @Nullable Component resolve(String ref) {
            return null;
          }

          @Override
          public String refOf(Component component) {
            return "c0";
          }

          @Override
          public <T extends @Nullable Object> T onEventThread(Callable<T> work, long timeoutMillis)
              throws AgentToolException {
            throw new AgentToolException("edt_timeout", "event thread busy");
          }
        };

    SamplePlugin.IdleTool timedOutTool =
        new SamplePlugin.IdleTool(timingOutContext, () -> 0, timeoutMs -> true, () -> "Ready");
    AgentToolException err =
        assertThrows(
            AgentToolException.class,
            () -> timedOutTool.call(Map.of("wait", true, "timeout_ms", 50)));
    assertEquals("timeout", err.code());
  }
}
