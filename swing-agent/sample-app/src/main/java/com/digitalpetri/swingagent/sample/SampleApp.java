package com.digitalpetri.swingagent.sample;

import com.digitalpetri.mcp.json.Json;
import com.digitalpetri.mcp.json.JsonException;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JToolBar;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import org.jspecify.annotations.Nullable;

/**
 * The sample application: a frame with a menu bar, a tool bar, a tree, an inventory of items with
 * their properties, a log, a modal form that adds an item, and a sign-in form that holds everything
 * a screen masks.
 *
 * <p>That is all of it unless it is asked for more. {@link Settings} lists what it can be asked
 * for: a data file that it keeps up to date, a web page that shows what the window shows, a Process
 * tab with a setpoint, a painted valve and a viewer to start, a clock that runs from the start, an
 * MCP server on loopback, and a toolbar button that fetches an HTTP echo service.
 */
public final class SampleApp {

  /** How often the clock advances when the menu starts it. */
  private static final int CLOCK_TICK_MS = 50;

  private static final int ECHO_TIMEOUT_MS = 5_000;
  private static final int MAX_ECHO_BYTES = 64 * 1024;

  private static final Object WORK_LOCK = new Object();
  private static int inFlightWork;
  private static volatile @Nullable String currentStatus;

  private final JFrame frame = new MainWindow("Sample");

  private final Settings settings = Settings.fromEnvironment();

  private final Model model = new Model();

  private final Inventory inventory = model.inventory();
  private final Journal journal = model.journal();

  private final Viewers viewers = new Viewers(ProcessBuilder.Redirect.INHERIT);

  private final JLabel clock = new JLabel("0");

  private final Timer clockTimer = new Timer(CLOCK_TICK_MS, event -> model.plant().tick());

  private SampleApp() {}

  /** How many background operations are currently in flight. */
  public static int inFlightWork() {
    synchronized (WORK_LOCK) {
      return inFlightWork;
    }
  }

  /** The last status line text published by the application, or null before the window shows. */
  public static @Nullable String currentStatus() {
    return currentStatus;
  }

  static void publishStatus(@Nullable String status) {
    currentStatus = status;
  }

  /**
   * Waits until no background operations are in flight, or {@code timeoutMillis} elapses.
   *
   * @return {@code true} when in-flight work reached zero before the timeout.
   */
  public static boolean awaitInFlightZero(long timeoutMillis) throws InterruptedException {
    long deadline = System.nanoTime() + Math.max(0L, timeoutMillis) * 1_000_000L;

    synchronized (WORK_LOCK) {
      while (inFlightWork > 0) {
        long remainingNs = deadline - System.nanoTime();
        if (remainingNs <= 0L) {
          return false;
        }
        long millis = remainingNs / 1_000_000L;
        int nanos = (int) (remainingNs % 1_000_000L);
        WORK_LOCK.wait(millis, nanos);
      }
      return true;
    }
  }

  static void workStarted() {
    synchronized (WORK_LOCK) {
      inFlightWork++;
    }
  }

  static void workFinished() {
    synchronized (WORK_LOCK) {
      if (inFlightWork > 0) {
        inFlightWork--;
      }
      if (inFlightWork == 0) {
        WORK_LOCK.notifyAll();
      }
    }
  }

  /**
   * Starts the application.
   *
   * @param args ignored.
   */
  public static void main(String[] args) {
    SwingUtilities.invokeLater(() -> {
      // The cross-platform look and feel keeps the menu bar inside the frame on every OS. It has to
      // be in
      // place before the first component is created.
      try {
        UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }

      new SampleApp().show();
    });
  }

  private void show() {
    inventory.add("Temperature", "Analog", "21.5", true);
    inventory.add("Running", "Digital", "true", true);

    settings.complaints().forEach(complaint -> System.err.println("[sample-app] " + complaint));

    settings.dataFile().ifPresent(model::keepUpToDate);
    settings.page().ifPresent(address -> servePage(address, settings.pageGestures()));
    SampleMcp.configuredPort(settings.mcpPort(), settings.dataDir()).ifPresent(this::serveMcp);

    model.plant().onTick(() -> clock.setText(String.valueOf(model.plant().clock())));
    model.onChange(state -> viewers.show(state.items()));

    InventoryPanel inventoryPanel = new InventoryPanel(inventory, journal, this::openNewItemForm);

    JSplitPane content =
        new JSplitPane(
            JSplitPane.HORIZONTAL_SPLIT,
            new JScrollPane(PlantTree.create(journal::note)),
            tabs(inventoryPanel));

    frame.setName("mainWindow");
    frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
    frame.setJMenuBar(menuBar());

    frame.add(toolBar(inventoryPanel), BorderLayout.NORTH);
    frame.add(content, BorderLayout.CENTER);
    frame.add(statusBar(), BorderLayout.SOUTH);

    publishStatus(journal.status().getText());

    frame.setSize(960, 640);
    frame.setLocation(80, 80);
    frame.setVisible(true);
  }

  /**
   * Serves the page and says on standard output where it is. An application that can't serve its
   * page says so and is otherwise what it would have been.
   */
  private void servePage(Settings.Address address, boolean gestures) {
    try {
      Page page = Page.start(model, address, gestures);

      System.out.println("[sample-app] page at " + page.address());
      System.out.flush();
    } catch (IOException | RuntimeException | LinkageError e) {
      // A LinkageError is a Java runtime that was put together without the JDK's HTTP server.
      System.err.println(
          "[sample-app] could not serve the page on "
              + address.host()
              + ":"
              + address.port()
              + ": "
              + e);
    }
  }

  /**
   * Starts the application's own MCP server on loopback and logs its URL. Failure leaves the window
   * running normally.
   */
  private void serveMcp(int port) {
    try {
      SampleMcp mcp = SampleMcp.start(model, port, settings.dataDir());

      System.out.println("[sample-app] MCP server at " + mcp.address());
      System.out.flush();
    } catch (IOException | RuntimeException | LinkageError e) {
      System.err.println("[sample-app] could not serve MCP on 127.0.0.1:" + port + ": " + e);
    }
  }

  /** Fetches the configured echo service on a background thread and updates the UI on the EDT. */
  private void fetchEcho(URI url) {
    journal.note("Fetching echo...");
    workStarted();

    Thread worker =
        new Thread(
            () -> {
              String echoId = null;
              String error = null;

              try {
                echoId = requestEchoId(url);
              } catch (IOException | RuntimeException e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
              }

              String finalId = echoId;
              String finalError = error;

              try {
                SwingUtilities.invokeLater(() -> {
                  try {
                    if (finalError != null) {
                      journal.record("Echo error: " + finalError);
                    } else if (finalId != null) {
                      recordEchoItem(finalId);
                      journal.record("Echo: " + finalId);
                    }
                  } finally {
                    workFinished();
                  }
                });
              } catch (RuntimeException | Error e) {
                workFinished();
                throw e;
              }
            },
            "sample-echo-fetch");
    worker.setDaemon(true);
    worker.start();
  }

  private void recordEchoItem(String echoId) {
    for (int row = 0; row < inventory.getRowCount(); row++) {
      Item existing = inventory.item(row);
      if ("Echo".equals(existing.name())) {
        inventory.replace(row, existing.withValue(echoId));
        return;
      }
    }
    inventory.add("Echo", "Text", echoId, true);
  }

  static String requestEchoId(URI url) throws IOException {
    HttpURLConnection conn = (HttpURLConnection) url.toURL().openConnection();
    conn.setRequestMethod("GET");
    conn.setConnectTimeout(ECHO_TIMEOUT_MS);
    conn.setReadTimeout(ECHO_TIMEOUT_MS);
    conn.setRequestProperty("Accept", "application/json");

    try {
      int status = conn.getResponseCode();
      if (status < 200 || status >= 300) {
        throw new IOException("HTTP " + status);
      }

      byte[] body;
      try (InputStream in = conn.getInputStream()) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int read;
        while ((read = in.read(buf)) >= 0) {
          if (out.size() + read > MAX_ECHO_BYTES) {
            throw new IOException("echo response exceeded " + MAX_ECHO_BYTES + " bytes");
          }
          out.write(buf, 0, read);
        }
        body = out.toByteArray();
      }

      return extractEchoId(body);
    } finally {
      conn.disconnect();
    }
  }

  static String extractEchoId(byte[] body) throws IOException {
    try {
      Object parsed = Json.parse(body);
      if (parsed instanceof Map<?, ?> map && map.get("id") instanceof String id && !id.isBlank()) {
        return id.trim();
      }
    } catch (JsonException ignored) {
      // Fall back to plain text below.
    }

    String text = new String(body, StandardCharsets.UTF_8).strip();
    int newline = text.indexOf('\n');
    String line = (newline >= 0 ? text.substring(0, newline) : text).trim();
    if (line.isEmpty()) {
      throw new IOException("empty echo response");
    }
    return line;
  }

  /** Starts a viewer: a second application, in a JVM of its own. */
  private void openViewer() {
    try {
      viewers.open(inventory.items());

      journal.record("Opened a viewer");
    } catch (IOException e) {
      journal.record("Could not open a viewer");

      System.err.println("[sample-app] could not start a viewer: " + e);
    }
  }

  private void openNewItemForm() {
    new NewItemDialog(frame, inventory, journal::record).setVisible(true);
  }

  private JMenuBar menuBar() {
    JMenuItem newItem = new JMenuItem("New Item…");
    newItem.addActionListener(event -> openNewItemForm());

    JMenuItem signIn = new JMenuItem("Sign In…");
    signIn.addActionListener(event -> new SignInDialog(frame, journal::record).setVisible(true));

    JMenuItem exit = new JMenuItem("Exit");
    exit.addActionListener(event -> System.exit(0));

    JMenu file = new JMenu("File");
    file.add(newItem);
    file.add(signIn);
    file.addSeparator();
    file.add(exit);

    JCheckBoxMenuItem runClock = new JCheckBoxMenuItem("Run Clock");
    runClock.addActionListener(event -> {
      if (runClock.isSelected()) {
        clockTimer.start();
      } else {
        clockTimer.stop();
      }
    });

    // Asked to, the clock runs from the start, as often as it was asked to. The menu still stops
    // it.
    settings
        .clockMillis()
        .ifPresent(millis -> {
          clockTimer.setInitialDelay(millis);
          clockTimer.setDelay(millis);
          clockTimer.start();

          runClock.setSelected(true);
        });

    JMenu view = new JMenu("View");
    view.add(runClock);

    JMenuBar menuBar = new JMenuBar();
    menuBar.add(file);
    menuBar.add(view);

    if (settings.reportsMenu()) {
      menuBar.add(Reports.menu(frame, inventory, journal::record));
    }

    return menuBar;
  }

  private JToolBar toolBar(InventoryPanel inventoryPanel) {
    // Shares its caption with a button in the inventory panel.
    JButton refresh = new JButton("Refresh");
    refresh.addActionListener(event -> journal.record("Refreshed from tool bar"));

    JButton delete = new JButton("Delete");
    delete.setEnabled(false);
    delete.addActionListener(event -> inventoryPanel.deleteSelected());

    inventoryPanel.onSelectionChange(() -> delete.setEnabled(inventoryPanel.selectedRow() >= 0));

    // No caption: only its tooltip says what it does.
    JButton clearLog = new JButton(Glyph.SQUARE);
    clearLog.setToolTipText("Clear Log");
    clearLog.addActionListener(event -> journal.clear());

    JToolBar toolBar = new JToolBar();
    toolBar.setName("toolbar");
    toolBar.setFloatable(false);
    toolBar.add(refresh);
    toolBar.add(delete);
    toolBar.add(clearLog);

    settings
        .echoUrl()
        .ifPresent(url -> {
          JButton fetchEcho = new JButton("Fetch Echo");
          fetchEcho.setName("fetchEcho");
          fetchEcho.addActionListener(event -> fetchEcho(url));
          toolBar.add(fetchEcho);
        });

    return toolBar;
  }

  private JTabbedPane tabs(InventoryPanel inventoryPanel) {
    JList<String> log = new JList<>(journal.log());
    log.setName("log");

    JTabbedPane tabs = new JTabbedPane();
    tabs.setName("tabs");
    tabs.addTab("Items", inventoryPanel);
    tabs.addTab("Log", new JScrollPane(log));
    tabs.addTab("Notes", new NotesPanel(journal::record));

    if (settings.processTab()) {
      tabs.addTab(
          "Process",
          new ProcessPanel(model, this::openViewer, settings.processSpare(), settings.dragsLost()));
    }

    return tabs;
  }

  private JPanel statusBar() {
    // Says which Java the application runs on, so that a test can tell without asking the launcher.
    JLabel runtime = new JLabel("Java " + System.getProperty("java.version"));
    runtime.setName("runtime");

    clock.setName("clock");

    JPanel indicators = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
    indicators.add(runtime);
    indicators.add(clock);

    JPanel bar = new JPanel(new BorderLayout());
    bar.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
    bar.add(journal.status(), BorderLayout.CENTER);
    bar.add(indicators, BorderLayout.EAST);

    return bar;
  }
}
