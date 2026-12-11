package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Hands out refs such as {@code c12} for components, and resolves them back.
 *
 * <p>A component keeps its ref for as long as it lives, so a ref from one snapshot stays good in
 * the next. The registry holds components weakly and by identity: it never keeps a disposed dialog
 * alive, and never calls an application's {@code equals}. Confined to the event dispatch thread.
 */
final class Refs {

  private static final Pattern FORM = Pattern.compile("c\\d+");

  private final Map<Key, String> refs = new HashMap<>();
  private final Map<String, Key> components = new HashMap<>();
  private final ReferenceQueue<Component> collected = new ReferenceQueue<>();

  private int next = 1;

  /**
   * True if {@code text} is written the way refs are, whether or not it is one that was handed out.
   */
  static boolean hasFormOfRef(String text) {
    return FORM.matcher(text).matches();
  }

  /** The component's ref: the one it already has, or a new one. */
  String of(Component component) {
    forgetCollected();

    String ref = refs.get(new Key(component, null));

    if (ref == null) {
      ref = "c" + next++;

      Key key = new Key(component, collected);
      refs.put(key, ref);
      components.put(ref, key);
    }

    return ref;
  }

  /** The component behind {@code ref}, or null if the ref is unknown or its component is gone. */
  @Nullable Component resolve(String ref) {
    Key key = components.get(ref);

    return key != null ? key.get() : null;
  }

  private void forgetCollected() {
    for (Reference<?> key = collected.poll(); key != null; key = collected.poll()) {
      String ref = refs.remove(key);

      if (ref != null) {
        components.remove(ref);
      }
    }
  }

  /** A weak map key that compares components by identity. */
  private static final class Key extends WeakReference<Component> {

    private final int hash;

    Key(Component component, @Nullable ReferenceQueue<Component> queue) {
      super(component, queue);

      this.hash = System.identityHashCode(component);
    }

    @Override
    public int hashCode() {
      return hash;
    }

    @Override
    public boolean equals(@Nullable Object other) {
      if (this == other) {
        return true;
      }

      Component component = get();

      return component != null && other instanceof Key key && key.get() == component;
    }
  }
}
