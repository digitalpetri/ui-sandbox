package com.digitalpetri.swingagent.sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Headless checks for {@link Viewers}' in-flight work accounting. */
class ViewersWorkTest {

  // Guards sample_idle visibility of viewer-feed writes: Viewers.show must increment
  // SampleApp.inFlightWork before submitting to its feed executor, keep it elevated while the
  // write is in progress, decrement it once the write finishes, and release it if executor
  // submission fails.
  @Test
  @SuppressWarnings("unchecked")
  void viewerFeedCountsInFlightWorkAcrossWriteAndSubmissionFailure() throws Exception {
    int baseline = SampleApp.inFlightWork();
    Viewers viewers = new Viewers(ProcessBuilder.Redirect.INHERIT);

    CountDownLatch writing = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    OutputStream blockingStream =
        new OutputStream() {
          @Override
          public void write(int b) {
            writing.countDown();
            try {
              if (!release.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("blocking write was not released");
              }
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          }
        };

    Class<?> viewerClass = Class.forName(Viewers.class.getName() + "$Viewer");
    Constructor<?> ctor = viewerClass.getDeclaredConstructor(Process.class, DataOutputStream.class);
    ctor.setAccessible(true);

    Field viewersField = Viewers.class.getDeclaredField("viewers");
    viewersField.setAccessible(true);
    ((List<Object>) viewersField.get(viewers))
        .add(ctor.newInstance(null, new DataOutputStream(blockingStream)));

    Field startedField = Viewers.class.getDeclaredField("started");
    startedField.setAccessible(true);
    ((AtomicInteger) startedField.get(viewers)).set(1);

    Field feedingField = Viewers.class.getDeclaredField("feeding");
    feedingField.setAccessible(true);
    ExecutorService feeding = (ExecutorService) feedingField.get(viewers);

    try {
      viewers.show(List.of());
      assertTrue(writing.await(5, TimeUnit.SECONDS), "viewer write did not begin");
      assertTrue(SampleApp.inFlightWork() > baseline, "in-flight count must include active write");
      assertFalse(SampleApp.awaitInFlightZero(40), "idle await must not succeed while writing");
    } finally {
      release.countDown();
    }

    assertTrue(SampleApp.awaitInFlightZero(5_000), "in-flight count must drain after write");
    assertEquals(baseline, SampleApp.inFlightWork());

    // Submission failure on a shut-down feed executor must not leak the in-flight count.
    feeding.shutdownNow();
    assertThrows(RejectedExecutionException.class, () -> viewers.show(List.of()));
    assertEquals(baseline, SampleApp.inFlightWork());
  }
}
