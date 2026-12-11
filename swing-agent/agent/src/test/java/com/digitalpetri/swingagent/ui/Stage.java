package com.digitalpetri.swingagent.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.dnd.DragSource;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import javax.swing.JInternalFrame;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicInternalFrameUI;
import org.jspecify.annotations.Nullable;

/**
 * A UI for tests in a JVM without a display, where no window can be created.
 *
 * <p>Each {@linkplain #window window} is an internal frame that says it is showing, with whatever a
 * test puts in it, made displayable and laid out. To the agent it is the top of the UI, as a real
 * window would be: everything beneath it is real Swing, driven on the real event thread.
 *
 * <p>The event thread ends by itself about a second after it last had something to do when nothing
 * is on screen, and the agent, as it must, then asks it nothing. So a stage keeps it busy for as
 * long as it is open.
 */
public final class Stage implements Roots, AutoCloseable {

  private final List<Window> windows = new CopyOnWriteArrayList<>();
  private final Recorder input = new Recorder();
  private final SwingDriver driver = new SwingDriver(this, input);

  private final Thread keeper = new Thread(this::keepEventThreadAlive, "stage-event-thread-keeper");
  private final Object keeperLock = new Object();

  private volatile boolean open = true;
  private boolean keeperPaused;
  private volatile boolean active = true;
  private volatile Runnable beforeRealInput;
  private volatile Rectangle display;

  private Stage() {
    keeper.setDaemon(true);
    keeper.start();
  }

  /** Opens an empty stage and starts the event thread. */
  public static Stage open() {
    Stage stage = new Stage();
    stage.run(() -> {});

    return stage;
  }

  /**
   * Something that stands where a window would: it has a title and a name, and says it is showing.
   */
  public static final class Window extends JInternalFrame {

    private boolean shown = true;

    Window(String title) {
      super(title);

      // The title bar and its buttons are the look and feel's, and no part of what a test puts on
      // stage.
      ((BasicInternalFrameUI) getUI()).setNorthPane(null);
      setBorder(null);
    }

    @Override
    public boolean isShowing() {
      return shown && isVisible() && isDisplayable();
    }

    /**
     * Does nothing. The look and feel selects an internal frame whenever the mouse is pressed
     * inside it, and selecting one looks for a real window to give focus to, which a stage does not
     * have.
     */
    @Override
    public void setSelected(boolean selected) {}

    /** Shows or hides the window, as {@code setVisible} would a real one. */
    public void setShown(boolean shown) {
      this.shown = shown;
    }

    /**
     * Disposes the window, as a real one would be: it and everything in it stop being displayable.
     */
    public void close() {
      removeNotify();
    }
  }

  /**
   * Puts a window on stage.
   *
   * @param title its title, which the agent reports as its text.
   * @param content fills its content pane. Runs on the event thread.
   * @return the window, 800 by 600 at (100, 50), laid out.
   */
  public Window window(String title, Consumer<Container> content) {
    return get(() -> {
      Window window = new Window(title);

      content.accept(window.getContentPane());

      window.setBounds(100, 50, 800, 600);
      window.setVisible(true);
      window.addNotify();
      window.validate();

      windows.add(window);

      return window;
    });
  }

  /**
   * A text field for a stage. A text component tells its accessibility object where on screen the
   * caret went whenever its text changes, and asks AWT for that place. AWT has no answer for a
   * component that says it is showing and sits in no real window, so this field gives the answer
   * itself.
   */
  public static JTextField textField(String text, int columns) {
    return new JTextField(text, columns) {
      @Override
      public Point getLocationOnScreen() {
        Point location = new Point(0, 0);
        SwingUtilities.convertPointToScreen(location, this);

        return location;
      }
    };
  }

  /** The driver that looks at this stage, as the MCP tools would call it. */
  public SwingDriver driver() {
    return driver;
  }

  /** The real input the agent sent, which on a stage goes nowhere and is only written down. */
  public Recorder input() {
    return input;
  }

  /**
   * Gives the stage a display: the rectangle that covers every screen. A stage has none until it is
   * given one, as a JVM without a display has none.
   */
  public void setDisplay(Rectangle display) {
    this.display = display;
  }

  @Override
  public Rectangle display() {
    return display;
  }

  /**
   * Says whether real input would reach the stage's windows, as when another application is in
   * front.
   */
  public void setActive(boolean active) {
    this.active = active;
  }

  /** Runs something on the event thread and waits for it. */
  public void run(Runnable onEventThread) {
    get(() -> {
      onEventThread.run();

      return null;
    });
  }

  /** Computes something on the event thread and waits for it. */
  public <T> T get(Callable<T> onEventThread) {
    if (EventQueue.isDispatchThread()) {
      return call(onEventThread);
    }

    List<T> result = new ArrayList<>(1);

    try {
      EventQueue.invokeAndWait(() -> result.add(call(onEventThread)));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();

      throw new AssertionError("interrupted while on stage", e);
    } catch (InvocationTargetException e) {
      throw new AssertionError("the event thread failed", e.getCause());
    }

    return result.get(0);
  }

  private static <T> T call(Callable<T> callable) {
    try {
      return callable.call();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** Waits until the event thread has run everything posted to it so far. */
  public void drain() {
    run(() -> {});
  }

  /**
   * Handle returned by {@link #suspendKeepAlive()} so callers can use try-with-resources without a
   * checked {@link Exception}.
   */
  @FunctionalInterface
  public interface KeepAliveSuspension extends AutoCloseable {
    @Override
    void close();
  }

  /**
   * Suspends the background keep-alive posts that keep the headless event thread from auto-exiting
   * and drains any already queued event. Use around an action whose {@code pending} flag is
   * asserted {@code false}, so a keep-alive event cannot arrive mid-action on the event queue.
   */
  public KeepAliveSuspension suspendKeepAlive() {
    synchronized (keeperLock) {
      keeperPaused = true;
    }

    drain();

    return () -> {
      synchronized (keeperLock) {
        keeperPaused = false;
        keeperLock.notifyAll();
      }
    };
  }

  @Override
  public List<Component> showing() {
    List<Component> showing = new ArrayList<>();

    for (Window window : windows) {
      if (window.isShowing()) {
        showing.add(window);
      }
    }

    return showing;
  }

  @Override
  public boolean anyDisplayable() {
    return windows.stream().anyMatch(Component::isDisplayable);
  }

  @Override
  public boolean isActive(Component top) {
    Runnable once = beforeRealInput;
    beforeRealInput = null;

    if (once != null) {
      once.run();
    }

    return active;
  }

  /** Whether the stage's windows were active as the action was planned: asks nothing to happen. */
  @Override
  public boolean isActiveAsPlanned(Component top) {
    return active;
  }

  /**
   * Has something happen on the event thread at the moment the agent asks whether its real input
   * would arrive: after it has aimed, and before it looks again and sends. That is when a busy
   * application changes under it.
   */
  public void beforeRealInput(Runnable change) {
    beforeRealInput = change;
  }

  @Override
  public void close() {
    run(() -> windows.forEach(Window::close));

    synchronized (keeperLock) {
      open = false;
      keeperPaused = false;
      keeperLock.notifyAll();
    }
    keeper.interrupt();
  }

  private void keepEventThreadAlive() {
    while (open) {
      synchronized (keeperLock) {
        while (open && keeperPaused) {
          try {
            keeperLock.wait();
          } catch (InterruptedException e) {
            return;
          }
        }

        if (!open) {
          return;
        }

        EventQueue.invokeLater(() -> {});
      }

      try {
        Thread.sleep(100);
      } catch (InterruptedException e) {
        return;
      }
    }
  }

  /** Real input that is written down instead of sent. */
  public static final class Recorder implements RealInput {

    /**
     * What was sent, in order, such as {@code click 1x button 1 at 120,80} or {@code type Speed}.
     */
    public final List<String> sent = new CopyOnWriteArrayList<>();

    /** A drag whose button is still held: written down when it is let go, or given up. */
    private volatile String held;

    /** Every area of the screen that was captured, in order. */
    public final List<Rectangle> captured = new CopyOnWriteArrayList<>();

    /**
     * The watches the drags that follow are handed, in order: what a test says was heard of each
     * gesture. A drag for which none is left is handed one that hears nothing, as where there is no
     * display.
     */
    final Deque<DragWatch> watches = new ConcurrentLinkedDeque<>();

    /** Every component that was to take the press of a drag that was watched, in order. */
    final List<Component> watched = new CopyOnWriteArrayList<>();

    /** How long this pretend keyboard takes for each character it types. */
    public volatile int typingMsPerCharacter = 20;

    /**
     * Runs on the thread that sends, before anything is written down as sent. A test makes it
     * throw.
     */
    public volatile Runnable beforeSending = () -> {};

    /**
     * What the next click's presses arrive as, where a test has the display count them apart; null
     * for a click that arrives as asked. It is taken by the next click.
     */
    public volatile RealInput.@Nullable Apart nextClickApart;

    /** How the next click fails, where a test has it fail; taken by the next click. */
    public volatile @Nullable ToolException nextClickFails;

    /** Whom to tell when the next action's first input is written down as sent, or null. */
    private volatile @Nullable LongConsumer toldOfTheFirstInput;

    @Override
    public void tellTheFirstInput(@Nullable LongConsumer told) {
      toldOfTheFirstInput = told;
    }

    /** Writes down what was sent, the first input of an action among it. */
    private void sent(String what) {
      firstInputNow();
      sent.add(what);
    }

    /** Tells whoever asked, once, that an action's first input goes now. */
    private void firstInputNow() {
      LongConsumer told = toldOfTheFirstInput;

      if (told != null) {
        toldOfTheFirstInput = null;
        told.accept(System.nanoTime());
      }
    }

    @Override
    public RealInput.Clicked click(Point screen, int button, int clicks, Deadline deadline)
        throws ToolException {
      beforeSending.run();

      ToolException failure = nextClickFails;
      nextClickFails = null;

      if (failure != null) {
        throw failure;
      }

      sent("click " + clicks + "x button " + button + " at " + screen.x + "," + screen.y);

      RealInput.Apart apart = nextClickApart;
      nextClickApart = null;

      return new RealInput.Clicked(apart, null);
    }

    @Override
    public void move(Point screen, Deadline deadline) {
      beforeSending.run();

      sent("move to " + screen.x + "," + screen.y);
    }

    @Override
    public void wheel(Point screen, int notches, boolean sideways, Deadline deadline) {
      beforeSending.run();

      sent("wheel " + notches + (sideways ? " sideways" : "") + " at " + screen.x + "," + screen.y);
    }

    @Override
    public void dragTo(Point from, Point to, Deadline deadline) {
      beforeSending.run();
      firstInputNow();

      held = "drag from " + from.x + "," + from.y + " to " + to.x + "," + to.y;
    }

    @Override
    public void release() {
      sent.add(String.valueOf(held));

      held = null;
    }

    @Override
    public DragWatch watchADrag(Component pressed, Point farEnd, Set<DragSource> sources) {
      watched.add(pressed);

      DragWatch next = watches.poll();

      return next != null ? next : DragWatch.deaf();
    }

    @Override
    public void giveUp(Point back, boolean escape, Deadline deadline) {
      sent.add(
          held
              + ", given up"
              + (escape ? " with Escape" : "")
              + " and let go at "
              + back.x
              + ","
              + back.y);

      held = null;
    }

    @Override
    public void key(Keys.Stroke stroke, Deadline deadline) {
      sent("key " + stroke.keyCode() + " modifiers " + stroke.modifiers());
    }

    @Override
    public void type(String text, Deadline deadline) {
      sent("type " + text);
    }

    @Override
    public long typingMs(String text) {
      return (long) text.length() * typingMsPerCharacter;
    }

    @Override
    public BufferedImage capture(Rectangle screenArea) {
      captured.add(new Rectangle(screenArea));

      BufferedImage image =
          new BufferedImage(screenArea.width, screenArea.height, BufferedImage.TYPE_INT_RGB);

      for (int y = 0; y < screenArea.height; y++) {
        for (int x = 0; x < screenArea.width; x++) {
          image.setRGB(x, y, screenColor(screenArea.x + x, screenArea.y + y));
        }
      }

      return image;
    }

    /**
     * The colour this pretend screen has at a point: red rises a step with every eight pixels
     * across, green with every eight pixels down. A capture that takes the wrong part of the screen
     * has the wrong colours.
     */
    public static int screenColor(int x, int y) {
      return ((x / 8 & 0xFF) << 16) | ((y / 8 & 0xFF) << 8);
    }
  }

  /** A tool's arguments, from alternating names and values. */
  public static Arguments arguments(Object... namesAndValues) {
    return new Arguments(map(namesAndValues));
  }

  /** A JSON object, from alternating names and values, in the order given. */
  public static Map<String, Object> map(Object... namesAndValues) {
    Map<String, Object> map = new java.util.LinkedHashMap<>();

    for (int i = 0; i < namesAndValues.length; i += 2) {
      map.put((String) namesAndValues[i], namesAndValues[i + 1]);
    }

    return map;
  }
}
