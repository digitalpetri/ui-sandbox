package com.digitalpetri.swingagent.ui;

import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.ui.ToolException.Code;
import java.awt.Toolkit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Carries out the {@code settle} tool: waits until the UI is quiet.
 *
 * <p>Quiet means two consecutive reads, a pause apart, that each found the event queue empty and
 * that saw the same tree. Work that is still running off the event thread, such as a background
 * load that hasn't posted its result yet, is invisible to this.
 */
final class Settler {

  /** How many tree rows, list items and table rows per component count toward "the same tree". */
  private static final int ITEMS_COMPARED = 50;

  /**
   * About how many characters of one node are compared: its own few texts and the first of its
   * rows.
   */
  private static final int NODE_CHARS = 100_000;

  private static final int MAX_CHANGES_REPORTED = 5;

  private final Refs refs;
  private final Roots roots;

  Settler(Refs refs, Roots roots) {
    this.refs = refs;
    this.roots = roots;
  }

  /**
   * One look at the UI.
   *
   * @param queueEmpty whether the event queue was empty when the read began.
   * @param tree every node's description, keyed by ref.
   */
  record Reading(boolean queueEmpty, Map<String, String> tree) {}

  /**
   * Whether two consecutive readings say the UI is quiet: each found the queue empty, and both saw
   * one tree.
   */
  static boolean agree(Reading earlier, Reading later) {
    return earlier.queueEmpty() && later.queueEmpty() && earlier.tree().equals(later.tree());
  }

  /**
   * @param quietMs the pause between two reads. The deadline must leave room for it, which the
   *     caller checks.
   * @throws ToolException {@code timeout} if the UI kept changing, or was not seen to settle before
   *     the event thread stopped answering; {@code edt_timeout} if the event thread did not answer
   *     at all.
   */
  Map<String, Object> settle(long quietMs, Deadline deadline) throws ToolException {
    long start = System.nanoTime();

    // The last two reads that were answered, the later of them in previous.
    Reading earlier = null;
    Reading previous = null;
    int reads = 0;

    while (true) {
      Reading current;

      try {
        current = Edt.call(this::read, deadline);
      } catch (ToolException e) {
        if (e.isNothingShowing()) {
          return settled(start, reads);
        }

        if (e.code() != Code.EDT_TIMEOUT || previous == null) {
          throw e;
        }

        // The time was up before the event thread took this read, and it had answered an earlier
        // one. So
        // the UI was not seen to settle in the time allowed, which is the wait giving up, and not
        // the
        // call going unanswered. It says what the reads that were answered saw, and where the event
        // thread was kept.
        long waitedMs = (System.nanoTime() - start) / 1_000_000;

        throw new ToolException(
                Code.TIMEOUT,
                "the UI had not settled after "
                    + waitedMs
                    + " ms and "
                    + reads
                    + " reads, and"
                    + " the event thread did not take another read before timeout_ms ("
                    + deadline.budgetMs()
                    + ")")
            .with(Fields.ELAPSED_MS, waitedMs)
            .with(Fields.READS, reads)
            .with("queueEmpty", previous.queueEmpty())
            .with("changed", earlier != null ? changes(earlier.tree(), previous.tree()) : null)
            .with("stuckAt", e.detail("stuckAt"));
      }

      reads++;

      if (previous != null && agree(previous, current)) {
        return settled(start, reads);
      }

      // The next read is a pause away. If what is left of the time can't hold the pause, this was
      // the last
      // read, and the answer says how long the wait really was: less than the time allowed.
      if (deadline.remainingMs() < quietMs) {
        long waitedMs = (System.nanoTime() - start) / 1_000_000;

        throw new ToolException(
                Code.TIMEOUT,
                "the UI had not settled after "
                    + waitedMs
                    + " ms and "
                    + reads
                    + " reads, and"
                    + " another read "
                    + quietMs
                    + " ms later would pass timeout_ms ("
                    + deadline.budgetMs()
                    + ")")
            .with(Fields.ELAPSED_MS, waitedMs)
            .with(Fields.READS, reads)
            .with("queueEmpty", current.queueEmpty())
            .with("changed", previous != null ? changes(previous.tree(), current.tree()) : null);
      }

      earlier = previous;
      previous = current;

      sleep(quietMs);
    }
  }

  /**
   * The answer when the UI is quiet, or when nothing is showing and there is nothing to wait for.
   */
  static Map<String, Object> settled(long startNanos, int reads) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put(Fields.SETTLED, true);
    json.put(Fields.ELAPSED_MS, (System.nanoTime() - startNanos) / 1_000_000);
    json.put(Fields.READS, reads);

    return json;
  }

  private Reading read() {
    // Checked before walking the tree, because the walk asks renderers for text and that can queue
    // repaints.
    boolean queueEmpty = Toolkit.getDefaultToolkit().getSystemEventQueue().peekEvent() == null;

    Map<String, String> tree = new LinkedHashMap<>();

    for (UiNode node : Snapshot.capture(refs, roots).nodes()) {
      tree.put(
          String.valueOf(node.ref),
          Snapshot.describeWithContents(node, ITEMS_COMPARED, new Room(NODE_CHARS)).toString());
    }

    return new Reading(queueEmpty, tree);
  }

  /** The nodes that appeared, disappeared or changed between two readings. */
  private static List<String> changes(Map<String, String> before, Map<String, String> after) {
    List<String> changes = new ArrayList<>();

    for (Map.Entry<String, String> node : after.entrySet()) {
      String earlier = before.get(node.getKey());

      if (earlier == null) {
        changes.add(reported("appeared: ", node.getValue()));
      } else if (!earlier.equals(node.getValue())) {
        changes.add(reported("changed: ", node.getValue()));
      }

      if (changes.size() == MAX_CHANGES_REPORTED) {
        return changes;
      }
    }

    for (Map.Entry<String, String> node : before.entrySet()) {
      if (!after.containsKey(node.getKey())) {
        changes.add(reported("disappeared: ", node.getValue()));
      }

      if (changes.size() == MAX_CHANGES_REPORTED) {
        return changes;
      }
    }

    return changes;
  }

  /** A change as the failure names it: what happened and the start of the node it happened to. */
  private static String reported(String what, String node) {
    return what + Texts.truncate(node, Bounds.TEXT_MAX_CHARS);
  }

  private static void sleep(long millis) throws ToolException {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new ToolException(Code.INTERNAL, "interrupted");
    }
  }
}
