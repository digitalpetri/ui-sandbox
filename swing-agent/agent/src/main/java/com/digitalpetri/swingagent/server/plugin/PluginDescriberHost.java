package com.digitalpetri.swingagent.server.plugin;

import com.digitalpetri.swingagent.plugin.AgentPlugin;
import com.digitalpetri.swingagent.plugin.ComponentDescriber;
import com.digitalpetri.swingagent.plugin.Description;
import com.digitalpetri.swingagent.protocol.Fields;
import com.digitalpetri.swingagent.server.plugin.PluginSchemas.Refused;
import com.digitalpetri.swingagent.ui.Described;
import com.digitalpetri.swingagent.ui.Describers;
import java.awt.Component;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * Hosts plugin {@link ComponentDescriber}s as a {@link Describers.Source}, timing every call on the
 * event thread and switching off describers that exceed their budgets or hold a call past timeout.
 */
final class PluginDescriberHost implements Describers.Source {

  /** One describer, with how it has behaved. Asked on the event thread; read from any. */
  static final class Speaker {

    private final String plugin;
    private final Class<?> type;
    private final ComponentDescriber<Component> describer;
    private final long slowNanos;
    private final long tooSlowNanos;
    private final long tooSlowInOneLookNanos;

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger slow = new AtomicInteger();
    private final AtomicInteger thrown = new AtomicInteger();

    private volatile long slowestNanos;
    private volatile long inThisLookNanos;
    private volatile boolean heldACall;
    private volatile @Nullable String off;

    @SuppressWarnings("unchecked")
    Speaker(
        String plugin,
        Class<?> type,
        ComponentDescriber<?> describer,
        long slowNanos,
        long tooSlowNanos,
        long tooSlowInOneLookNanos) {
      this.plugin = plugin;
      this.type = type;
      this.describer = (ComponentDescriber<Component>) describer;
      this.slowNanos = slowNanos;
      this.tooSlowNanos = tooSlowNanos;
      this.tooSlowInOneLookNanos = tooSlowInOneLookNanos;
    }

    @Nullable Description describe(Component component) {
      return describer.describe(component);
    }

    /** Counts a call, and switches the describer off if it took too long. */
    void took(long nanos) {
      calls.incrementAndGet();

      if (nanos > slowNanos) {
        slow.incrementAndGet();
      }

      slowestNanos = Math.max(slowestNanos, nanos);
      inThisLookNanos += nanos;

      if (nanos > tooSlowNanos) {
        switchOff("a call of it took " + nanos / 1_000_000 + " ms");
      } else if (inThisLookNanos > tooSlowInOneLookNanos) {
        switchOff("its calls in one look at the UI took " + inThisLookNanos / 1_000_000 + " ms");
      } else if (heldACall) {
        switchOff("a call of it was still running when a caller's time ran out");
      }
    }

    private void switchOff(String why) {
      if (off == null) {
        off = why;

        System.err.println(
            "[swing-agent] plugin "
                + plugin
                + ": the describer of "
                + type.getName()
                + " is switched off: "
                + why);
      }
    }

    Map<String, Object> described() {
      Map<String, Object> json = new LinkedHashMap<>();
      json.put("type", type.getName());
      json.put("calls", calls.get());
      json.put("slow", slow.get());
      json.put("slowestMs", slowestNanos / 1_000_000);
      json.put("throws", thrown.get());

      String why = off;

      if (why != null) {
        json.put(Fields.OFF, why);
      }

      return json;
    }
  }

  private final long slowNanos;
  private final long tooSlowNanos;
  private final long tooSlowInOneLookNanos;

  /** The describer that speaks for a class, by that class. */
  private final Map<Class<?>, Speaker> speakers = new ConcurrentHashMap<>();

  /**
   * Whether any describer was taken in. Until one is, asking about a component costs this one read.
   */
  private volatile boolean anySpeaks;

  /** The describer that is being asked at this moment, on the event thread; null between calls. */
  private volatile @Nullable Speaker asked;

  PluginDescriberHost(long slowNanos, long tooSlowNanos, long tooSlowInOneLookNanos) {
    this.slowNanos = slowNanos;
    this.tooSlowNanos = tooSlowNanos;
    this.tooSlowInOneLookNanos = tooSlowInOneLookNanos;
  }

  List<Speaker> speakersOf(AgentPlugin plugin, String id) throws Refused {
    List<ComponentDescriber<?>> offered = plugin.describers();

    if (offered == null) {
      throw new Refused("it gave no list of describers");
    }

    if (offered.size() > PluginHost.MAX_DESCRIBERS) {
      throw new Refused(
          "it has "
              + offered.size()
              + " describers; at most "
              + PluginHost.MAX_DESCRIBERS
              + " are asked");
    }

    List<Speaker> itsSpeakers = new ArrayList<>();
    Set<Class<?>> types = new HashSet<>();

    for (ComponentDescriber<?> describer : offered) {
      Class<?> type = describer != null ? describer.type() : null;

      if (type == null || !Component.class.isAssignableFrom(type)) {
        throw new Refused("a describer of its names no class of components");
      }

      if (!types.add(type) || speakers.containsKey(type)) {
        throw new Refused("a describer speaks for " + type.getName() + " already");
      }

      itsSpeakers.add(
          new Speaker(id, type, describer, slowNanos, tooSlowNanos, tooSlowInOneLookNanos));
    }

    return itsSpeakers;
  }

  void install(List<Speaker> itsSpeakers) {
    for (Speaker speaker : itsSpeakers) {
      speakers.put(speaker.type, speaker);
    }

    anySpeaks = anySpeaks || !itsSpeakers.isEmpty();
  }

  @Override
  public @Nullable Described of(Component component) {
    if (!anySpeaks) {
      return null;
    }

    Speaker speaker = speakerFor(component.getClass());

    if (speaker == null) {
      return null;
    }

    String off = speaker.off;

    if (off != null) {
      return Described.off(speaker.plugin, off);
    }

    long began = System.nanoTime();

    asked = speaker;

    try {
      Description said = speaker.describe(component);

      return said != null ? asTheAgents(speaker.plugin, said) : null;
    } catch (RuntimeException | LinkageError | AssertionError e) {
      speaker.thrown.incrementAndGet();

      return Described.failed(speaker.plugin, e);
    } finally {
      asked = null;

      speaker.took(System.nanoTime() - began);
    }
  }

  @Override
  public void lookBegins() {
    if (anySpeaks) {
      for (Speaker speaker : speakers.values()) {
        speaker.inThisLookNanos = 0;
      }
    }
  }

  @Override
  public void aCallRanOut() {
    Speaker speaker = asked;

    if (speaker != null) {
      speaker.heldACall = true;
    }
  }

  /**
   * The describer of the most specific class a component's class is or extends; null if none speaks
   * for it.
   */
  private @Nullable Speaker speakerFor(Class<?> componentClass) {
    for (Class<?> type = componentClass;
        type != null && type != Object.class;
        type = type.getSuperclass()) {
      Speaker speaker = speakers.get(type);

      if (speaker != null) {
        return speaker;
      }
    }

    return null;
  }

  private static Described asTheAgents(String plugin, Description said) {
    List<Described.Item> items = new ArrayList<>();

    // One more than is taken, so that a description with too many is seen to have too many and is
    // refused.
    for (Description.Item item : said.items()) {
      if (items.size() > 1000) {
        break;
      }

      items.add(
          new Described.Item(item.text(), item.bounds(), item.isEnabled(), item.isSelected()));
    }

    return new Described(
        plugin,
        said.text(),
        said.state(),
        said.label(),
        said.role(),
        said.masked(),
        items,
        null,
        null);
  }
}
