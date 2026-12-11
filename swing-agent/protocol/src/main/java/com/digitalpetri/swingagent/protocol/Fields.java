package com.digitalpetri.swingagent.protocol;

/**
 * The names of the fields of the agent's tools: those a call's arguments take, and those its answer
 * holds. The agent names a field from here wherever it reads or writes one, and a client can too,
 * so that neither writes the text of a name the other reads.
 *
 * <p>A name is the text on the wire, which clients are written against: a field is never renamed
 * here alone.
 */
public final class Fields {

  // ---- what a call's arguments take, as the tools' input schemas name them
  public static final String ACTION = "action";
  public static final String AMOUNT = "amount";
  public static final String APPEND = "append";
  public static final String AT = "at";
  public static final String AT_RELEASE = "atRelease";
  public static final String BESIDE = "beside";
  public static final String BUTTON = "button";
  public static final String CARRIED_BY = "carriedBy";
  public static final String CLASS = "class";
  public static final String COLUMN = "column";
  public static final String COLUMN_COUNT = "columnCount";
  public static final String COUNT = "count";
  public static final String DIRECTION = "direction";
  public static final String HASH = "hash";
  public static final String INDEX = "index";
  public static final String ITEM = "item";
  public static final String ITEM_COUNT = "itemCount";
  public static final String KEY = "key";
  public static final String LABEL = "label";
  public static final String LIMIT = "limit";
  public static final String MATCH = "match";
  public static final String MATCHES = "matches";
  public static final String MAX_ITEMS = "max_items";
  public static final String MAX_NODES = "max_nodes";
  public static final String METHOD = "method";
  public static final String NAME = "name";
  public static final String NTH = "nth";
  public static final String OFFSET = "offset";
  public static final String PATH = "path";
  public static final String QUERY = "query";
  public static final String QUIET_MS = "quiet_ms";
  public static final String REF = "ref";
  public static final String REGION = "region";
  public static final String ROLE = "role";
  public static final String ROOT = "root";
  public static final String ROW = "row";
  public static final String SCALE = "scale";
  public static final String SEEN = "seen";
  public static final String SIZE = "size";
  public static final String STATE = "state";
  public static final String TEXT = "text";
  public static final String TIMEOUT_MS = "timeout_ms";
  public static final String TO = "to";
  public static final String UNTIL = "until";
  public static final String WINDOW = "window";
  public static final String WITHIN = "within";

  // ---- what an answer holds: a result, its nodes, a failure's details, the agent's JVM and its
  // plugins
  public static final String ABOUT = "about";
  public static final String ACCESSIBLE_NAME = "accessibleName";
  public static final String AFTER = "after";
  public static final String ANCESTORS = "ancestors";
  public static final String API = "api";
  public static final String ATTEMPTS = "attempts";
  public static final String AVAILABLE = "available";
  public static final String BEFORE = "before";
  public static final String BLOCKED_BY = "blockedBy";
  public static final String BOUNDS = "bounds";
  public static final String CANDIDATES = "candidates";
  public static final String CHILD_COUNT = "childCount";
  public static final String CHILDREN = "children";
  public static final String CODE = "code";
  public static final String COLUMNS = "columns";
  public static final String DEPTH = "depth";
  public static final String DESCRIBER = "describer";
  public static final String DESCRIBES = "describes";
  public static final String DIRECTORY = "directory";
  public static final String DISPLAY = "display";
  public static final String DROPPED = "dropped";
  public static final String EDITABLE = "editable";
  public static final String ELAPSED_MS = "elapsedMs";
  public static final String ENABLED = "enabled";
  public static final String ERROR = "error";
  public static final String ESCAPE = "escape";
  public static final String EXPANDED = "expanded";
  public static final String EXPECTED = "expected";
  public static final String FROM = "from";
  public static final String IN = "in";
  public static final String ITEMS = "items";
  public static final String JAVA = "java";
  public static final String LAST_LOOK = "lastLook";
  public static final String LEAF = "leaf";
  public static final String LENGTH = "length";
  public static final String LOADED = "loaded";
  public static final String LOOK_AND_FEEL = "lookAndFeel";
  public static final String MASKED = "masked";
  public static final String MATCH_COUNT = "matchCount";
  public static final String MATCHED = "matched";
  public static final String MESSAGE = "message";
  public static final String MISSING = "missing";
  public static final String NEAR = "near";
  public static final String NEXT_OFFSET = "nextOffset";
  public static final String NODE = "node";
  public static final String NODE_COUNT = "nodeCount";
  public static final String NODES = "nodes";
  public static final String OF = "of";
  public static final String OFF = "off";
  public static final String ON = "on";
  public static final String OS = "os";
  public static final String OWN = "own";
  public static final String PART = "part";
  public static final String PID = "pid";
  public static final String PLUGIN = "plugin";
  public static final String PNG = "png";
  public static final String READS = "reads";
  public static final String REFUSED = "refused";
  public static final String RELEASED_FIRST = "releasedFirst";
  public static final String ROW_COUNT = "rowCount";
  public static final String ROWS = "rows";
  public static final String SELECTED = "selected";
  public static final String SELECTED_INDICES = "selectedIndices";
  public static final String SELECTED_PATHS = "selectedPaths";
  public static final String SELECTED_PATHS_COUNT = "selectedPathsCount";
  public static final String SENT = "sent";
  public static final String SETTLED = "settled";
  public static final String SHOWING = "showing";
  public static final String TAKEN = "taken";
  public static final String TAKEN_AFTER_MS = "takenAfterMs";
  public static final String TAKEN_UP = "takenUp";
  public static final String TARGET = "target";
  public static final String TOOLTIP = "tooltip";
  public static final String TRUNCATED = "truncated";
  public static final String UNDER = "under";
  public static final String UNREAD = "unread";
  public static final String VALUE = "value";
  public static final String WAITED_MS = "waitedMs";
  public static final String WHY = "why";
  public static final String WINDOWS = "windows";
  public static final String WORK_WAITING = "workWaiting";

  private Fields() {}
}
