package com.digitalpetri.swingagent.sampleplugin;

import com.digitalpetri.swingagent.plugin.AgentContext;
import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.AgentTool;
import com.digitalpetri.swingagent.plugin.AgentToolException;
import com.digitalpetri.swingagent.plugin.ComponentDescriber;
import com.digitalpetri.swingagent.plugin.Description;
import com.digitalpetri.swingagent.sample.SampleApp;
import com.digitalpetri.swingagent.sample.ValveMimic;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * What the sample application's plugin tells the agent: what the painted valve is, and how often it
 * was turned. And one thing it does for fixtures alone: it puts the valve where it is told.
 *
 * <p>The agent finds this class through {@code META-INF/services}, in a jar of its plugin
 * directory.
 */
public final class SamplePlugin implements AgentPlugin {

  /** The item of the picture that a click turns the valve by. */
  static final String VALVE = "Valve";

  /** Makes the plugin. The agent does, once. */
  public SamplePlugin() {}

  @Override
  public String id() {
    return "sample";
  }

  @Override
  public String version() {
    return "1";
  }

  @Override
  public List<AgentTool> tools(AgentContext context) {
    return List.of(new ValveTool(context), new IdleTool(context));
  }

  @Override
  public List<AgentTool.ForFixtures> toolsForFixtures(AgentContext context) {
    return List.of(new SetValveTool(context));
  }

  @Override
  public List<ComponentDescriber<?>> describers() {
    return List.of(new ValveDescriber());
  }

  /**
   * Says what the picture of the valve shows. It reads two things the picture has to hand and
   * returns, as a describer must: it is asked every time the agent looks at the window.
   *
   * <p>The picture paints no letters, so it has no text. Whether the valve is open, which the
   * picture shows by a color, is its state: {@code "open"} or {@code "closed"}.
   */
  private static final class ValveDescriber implements ComponentDescriber<ValveMimic> {

    @Override
    public Class<ValveMimic> type() {
      return ValveMimic.class;
    }

    @Override
    public Description describe(ValveMimic mimic) {
      return Description.builder()
          .label("Valve")
          .state(mimic.isOpen() ? "open" : "closed")
          .item(VALVE, mimic.valve())
          .build();
    }
  }

  /** How long a tool waits for its turn of the event thread. */
  private static final long ON_THE_EVENT_THREAD_MS = 2_000;

  /** Says what the window shows nowhere: how often the valve has been turned. */
  private static final class ValveTool implements AgentTool {

    private final AgentContext context;

    ValveTool(AgentContext context) {
      this.context = context;
    }

    @Override
    public String name() {
      return "valve";
    }

    @Override
    public String description() {
      return "Says what the sample application's valve is: whether it is open, and how often it has"
          + " been turned since the application started, which the window shows nowhere."
          + " With it comes the ref of the picture of the valve, for the agent's own tools."
          + " Fails with not_found where the picture is not showing.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      Map<String, Object> schema = new LinkedHashMap<>();
      schema.put("type", "object");
      schema.put("properties", Map.of());
      schema.put("additionalProperties", false);

      return schema;
    }

    @Override
    public boolean readOnly() {
      return true;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException {
      if (!arguments.isEmpty()) {
        throw new AgentToolException("invalid_argument", "the tool takes no arguments");
      }

      // Whatever touches a component goes to the event thread through the agent, which bounds the
      // wait.
      return context.onEventThread(
          () -> {
            ValveMimic mimic = showingValve();

            Map<String, Object> valve = new LinkedHashMap<>();
            valve.put("open", mimic.isOpen());
            valve.put("turns", mimic.turns());
            valve.put("ref", context.refOf(mimic));

            return valve;
          },
          ON_THE_EVENT_THREAD_MS);
    }
  }

  /**
   * Implements the sandbox idle tool contract ({@code sample_idle}): reports whether background
   * work is in flight, and when {@code wait} is true waits until in-flight work reaches zero and
   * the event dispatch thread has processed queued updates.
   */
  static final class IdleTool implements AgentTool {

    private static final String WAIT = "wait";
    private static final String TIMEOUT_MS = "timeout_ms";

    private static final int DEFAULT_TIMEOUT_MS = 10_000;
    private static final int MAX_TIMEOUT_MS = 40_000;
    private static final long TOOL_TIMEOUT_MS = 45_000;

    @FunctionalInterface
    interface IdleAwaiter {
      boolean await(long timeoutMillis) throws InterruptedException;
    }

    private final AgentContext context;
    private final IntSupplier inFlight;
    private final IdleAwaiter awaiter;
    private final Supplier<@Nullable String> statusSupplier;

    IdleTool(AgentContext context) {
      this(
          context, SampleApp::inFlightWork, SampleApp::awaitInFlightZero, SampleApp::currentStatus);
    }

    IdleTool(AgentContext context, IntSupplier inFlight, IdleAwaiter awaiter) {
      this(context, inFlight, awaiter, () -> null);
    }

    IdleTool(
        AgentContext context,
        IntSupplier inFlight,
        IdleAwaiter awaiter,
        Supplier<@Nullable String> statusSupplier) {
      this.context = context;
      this.inFlight = inFlight;
      this.awaiter = awaiter;
      this.statusSupplier = statusSupplier;
    }

    @Override
    public String name() {
      return "idle";
    }

    @Override
    public String description() {
      return "Reports whether background work in the sample application is idle. Without wait, "
          + "answers immediately with {idle, inFlight, status}. With wait=true, waits up to "
          + "timeout_ms (default 10000) until no background work is in flight and the event "
          + "dispatch thread has processed queued updates, or fails with timeout.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      Map<String, Object> waitProp = new LinkedHashMap<>();
      waitProp.put("type", "boolean");
      waitProp.put(
          "description",
          "When true, wait until background work finishes and the event thread drains queued"
              + " updates.");

      Map<String, Object> timeoutProp = new LinkedHashMap<>();
      timeoutProp.put("type", "integer");
      timeoutProp.put("minimum", 1);
      timeoutProp.put("maximum", MAX_TIMEOUT_MS);
      timeoutProp.put(
          "description", "How long to wait in milliseconds when wait is true (default 10000).");

      Map<String, Object> properties = new LinkedHashMap<>();
      properties.put(WAIT, waitProp);
      properties.put(TIMEOUT_MS, timeoutProp);

      Map<String, Object> schema = new LinkedHashMap<>();
      schema.put("type", "object");
      schema.put("properties", properties);
      schema.put("additionalProperties", false);

      return schema;
    }

    @Override
    public boolean readOnly() {
      return true;
    }

    @Override
    public long timeoutMillis() {
      return TOOL_TIMEOUT_MS;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException {
      for (String key : arguments.keySet()) {
        if (!WAIT.equals(key) && !TIMEOUT_MS.equals(key)) {
          throw new AgentToolException("invalid_argument", "unknown argument: " + key);
        }
      }

      boolean wait = false;
      if (arguments.containsKey(WAIT)) {
        if (!(arguments.get(WAIT) instanceof Boolean flag)) {
          throw new AgentToolException("invalid_argument", "wait must be a boolean");
        }
        wait = flag;
      }

      int timeoutMs = DEFAULT_TIMEOUT_MS;
      if (arguments.containsKey(TIMEOUT_MS)) {
        timeoutMs = parseTimeoutMs(arguments.get(TIMEOUT_MS));
      }

      if (!wait) {
        return publishedSnapshot();
      }

      long deadline = System.nanoTime() + timeoutMs * 1_000_000L;

      while (true) {
        long remainingNs = deadline - System.nanoTime();
        if (remainingNs <= 0) {
          throw timeoutException(timeoutMs);
        }

        long remainingMs = Math.max(1L, (remainingNs + 999_999L) / 1_000_000L);
        try {
          if (!awaiter.await(remainingMs)) {
            throw timeoutException(timeoutMs);
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AgentToolException("timeout", "interrupted while waiting for idle");
        }

        long leftForEdtNs = deadline - System.nanoTime();
        if (leftForEdtNs <= 0) {
          throw timeoutException(timeoutMs);
        }
        long edtBudgetMs = Math.max(1L, (leftForEdtNs + 999_999L) / 1_000_000L);

        Map<String, Object> state = snapshotOnEventThread(edtBudgetMs, timeoutMs);
        if (Boolean.TRUE.equals(state.get("idle"))) {
          return state;
        }
      }
    }

    private AgentToolException timeoutException(int timeoutMs) {
      return new AgentToolException(
          "timeout",
          "sample application did not become idle within "
              + timeoutMs
              + " ms (inFlight="
              + inFlight.getAsInt()
              + ")");
    }

    private Map<String, Object> publishedSnapshot() {
      int pending = inFlight.getAsInt();
      String status = statusSupplier.get();

      Map<String, Object> result = new LinkedHashMap<>();
      result.put("idle", pending == 0);
      result.put("inFlight", pending);
      if (status != null) {
        result.put("status", status);
      }
      return result;
    }

    private Map<String, Object> snapshotOnEventThread(long edtTimeoutMs, int totalTimeoutMs)
        throws AgentToolException {
      try {
        return context.onEventThread(this::publishedSnapshot, edtTimeoutMs);
      } catch (AgentToolException e) {
        if ("edt_timeout".equals(e.code())) {
          throw timeoutException(totalTimeoutMs);
        }
        throw e;
      }
    }

    private static int parseTimeoutMs(@Nullable Object raw) throws AgentToolException {
      if (raw instanceof Integer i && i >= 1 && i <= MAX_TIMEOUT_MS) {
        return i;
      }
      if (raw instanceof Long l && l >= 1 && l <= MAX_TIMEOUT_MS) {
        return l.intValue();
      }
      throw new AgentToolException(
          "invalid_argument", "timeout_ms must be an integer from 1 to " + MAX_TIMEOUT_MS);
    }
  }

  /**
   * Puts the valve where it is told: open or closed. It acts, so it is for fixtures alone, and says
   * so by its type: only a client that declares the audience extension is offered it.
   *
   * <p>It holds no way of its own to the valve: it turns it as a click on the picture does, through
   * the application, so the application's journal and its data file say what was done.
   */
  private static final class SetValveTool implements AgentTool.ForFixtures {

    private static final String OPEN = "open";

    private final AgentContext context;

    SetValveTool(AgentContext context) {
      this.context = context;
    }

    @Override
    public String name() {
      return "set_valve";
    }

    @Override
    public String description() {
      return "Puts the sample application's valve where it is told, open or closed, by turning it"
          + " as a click on its picture does. A valve that is there already is left alone."
          + " Answers what the valve is afterwards, and how often it has been turned since"
          + " the application started. For a client that sets the application up, and states"
          + " where the valve is to be before it begins. Fails with not_found where the"
          + " picture is not showing.";
    }

    @Override
    public Map<String, Object> inputSchema() {
      Map<String, Object> open = new LinkedHashMap<>();
      open.put("type", "boolean");
      open.put("description", "Whether the valve is to be open.");

      Map<String, Object> schema = new LinkedHashMap<>();
      schema.put("type", "object");
      schema.put("properties", Map.of(OPEN, open));
      schema.put("required", List.of(OPEN));
      schema.put("additionalProperties", false);

      return schema;
    }

    @Override
    public boolean readOnly() {
      return false;
    }

    @Override
    public Map<String, Object> call(Map<String, Object> arguments) throws AgentToolException {
      if (arguments.size() != 1 || !(arguments.get(OPEN) instanceof Boolean open)) {
        throw new AgentToolException(
            "invalid_argument", "the tool takes \"open\", true or false, and nothing else");
      }

      return context.onEventThread(
          () -> {
            ValveMimic mimic = showingValve();

            if (mimic.isOpen() != open) {
              mimic.turn();
            }

            Map<String, Object> valve = new LinkedHashMap<>();
            valve.put("open", mimic.isOpen());
            valve.put("turns", mimic.turns());

            return valve;
          },
          ON_THE_EVENT_THREAD_MS);
    }
  }

  /**
   * The picture of the valve that is showing, in whichever window. On the event thread.
   *
   * @throws AgentToolException if none is showing.
   */
  private static ValveMimic showingValve() throws AgentToolException {
    for (Window window : Window.getWindows()) {
      ValveMimic found = window.isShowing() ? in(window) : null;

      if (found != null) {
        return found;
      }
    }

    throw new AgentToolException("not_found", "no picture of the valve is showing");
  }

  private static @Nullable ValveMimic in(Container container) {
    for (Component child : container.getComponents()) {
      if (child instanceof ValveMimic mimic && mimic.isShowing()) {
        return mimic;
      }

      ValveMimic deeper = child instanceof Container inner ? in(inner) : null;

      if (deeper != null) {
        return deeper;
      }
    }

    return null;
  }
}
