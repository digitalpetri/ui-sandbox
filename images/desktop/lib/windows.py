"""The windows on the display: which there are, what is at a point, how to move one, and how
to put one in a place named by a word.

One implementation for two callers: the `window` command, for anyone with `docker exec`, and
the control server, for a caller over HTTP.

What counts as a window here is what the window manager manages: the list it keeps on the
root window, bottom of the stack first. A menu that is open, or a tooltip, is not in it.
Such a window is a popup, and `at` finds it.
"""

import time

from display import Display, DisplayError

# How long `raise_window` waits for the window manager to act.
SETTLE_SECONDS = 3.0

# How long `place` and `put` may take, every step together: the control server answers every
# call within 5 s, and a window may have to be made ordinary before it is moved.
PLACE_SECONDS = 4.0

# How long `put` rests before it looks once more at a window that came to rest beside its
# place, and how much of PLACE_SECONDS it keeps for that look. Measured: about one place in
# 500 of a Swing window on Java 17 came to rest moved and not yet resized, and was in its
# place half a second later.
SECOND_LOOK_SECONDS = 0.5
KEPT_FOR_THE_SECOND_LOOK = 0.7

# How long `place` waits for a window to get where it was sent before it takes where the
# window is for the answer. A window manager may hold a window to a size of its own.
COMPLY_SECONDS = 0.5

# The places a window is put in by name, as the window helper and the control server name them.
PLACES = ("maximized", "centered", "left_half", "right_half")

# The size of a centered window's frame where none is given: most of a display of 1920 by
# 1080, with the desktop showing round it.
CENTERED = (1600, 900)

# The two states a maximised window has, as `list` words them.
MAXIMIZED = {"maximized_vert", "maximized_horz"}

# What a request to change a window's state asks, from the EWMH.
REMOVE = 0
ADD = 1

# Which of the size hints a window gives, from Xutil.h.
MIN_SIZE = 1 << 4
MAX_SIZE = 1 << 5
SIZE_STEPS = 1 << 6

# From X.h.
INPUT_OUTPUT = 1
IS_VIEWABLE = 2
NORTH_WEST_GRAVITY = 1

# In a request to the window manager: the request comes from a tool, not from an application
# that wants its own window in front. A window manager may turn the second kind down.
FROM_A_TOOL = 2

NO_FRAME = {"left": 0, "right": 0, "top": 0, "bottom": 0}

# How many owners up a popup is followed to a managed window: a menu of a menu of a menu.
MOST_OWNERS = 8


class WindowError(DisplayError):
    """Something a caller can act on: no such window, more than one, one that will not move."""


class NoSuchWindow(WindowError):
    """An id that is no managed window's."""


class NotPlaced(WindowError):
    """A window that did not take the place it was given. It holds the window as it is."""

    def __init__(self, message, window):
        super().__init__(message)

        self.window = window


class Windows:
    """The display's windows. It asks on the connection it is given, or on one of its own."""

    def __init__(self, display=None):
        self._display = display or Display()

    def list(self):
        """Every managed window as the contract's fields, bottom of the stack first."""
        active = self._active()
        windows = []

        for window in self._managed():
            described = self._describe(window)

            # None: it was closed since the window manager listed it.
            if described is not None:
                described["active"] = window == active
                described["stack"] = len(windows)

                windows.append(described)

        return windows

    def active(self):
        """The id of the active window, or None when no window is."""
        active = self._active()

        return _id(active) if active else None

    def at(self, x, y):
        """What is on top at a point: a managed window, a popup, or the bare desktop."""
        display = self._display
        frames = self._frames()

        _, top_levels = display.tree(display.root) or (0, [])

        for top_level in reversed(top_levels):
            attributes = display.attributes(top_level)

            if attributes is None or attributes.map_state != IS_VIEWABLE or attributes.class_ != INPUT_OUTPUT:
                continue

            border = attributes.border_width

            if not _inside(x, y, attributes.x, attributes.y, attributes.width + 2 * border, attributes.height + 2 * border):
                continue

            if top_level in frames:
                window = self._one(_id(frames[top_level]))
                own_area = _inside(x, y, window["x"], window["y"], window["width"], window["height"])

                return {"kind": "window", "part": "client" if own_area else "frame", "window": window}

            popup = self._popup(top_level, self.list())

            if popup is not None:
                return {"kind": "popup", "window": popup}

        return {"kind": "desktop"}

    def in_rectangle(self, x, y, width, height):
        """Every window that shows inside a rectangle, managed or not, front to back, each
        with the part of the rectangle it covers.

        A point tells what is on top there. A rectangle can hold a window that no corner and
        no side of it touches, a menu or a tooltip wholly inside, and whoever takes a
        picture of the rectangle has to know of it.

        What a window covers is what its place on the display shares with the rectangle, the
        window manager's frame included: a title bar is as much another window's as what is
        under it. Front to back is the order the display itself keeps, so whoever asks can
        work out what one window hides of another. A window that another hides wholly is
        listed all the same: it lies there.
        """
        display = self._display
        frames = self._frames()
        windows = self.list()
        managed = {window["id"]: window for window in windows}

        _, top_levels = display.tree(display.root) or (0, [])
        found = []

        for top_level in reversed(top_levels):
            attributes = display.attributes(top_level)

            if attributes is None or attributes.map_state != IS_VIEWABLE or attributes.class_ != INPUT_OUTPUT:
                continue

            border = attributes.border_width
            covers = _shared(
                (x, y, width, height),
                (attributes.x, attributes.y, attributes.width + 2 * border, attributes.height + 2 * border),
            )

            if covers is None:
                continue

            if top_level in frames:
                # None: it was closed since the window manager listed it.
                window = managed.get(_id(frames[top_level]))

                if window is not None:
                    found.append({"kind": "window", "window": window, "covers": covers})
            else:
                popup = self._popup(top_level, windows)

                if popup is not None:
                    found.append({"kind": "popup", "window": popup, "covers": covers})

        return found

    def _popup(self, top_level, windows):
        """A window the window manager does not manage, as a popup is described: an
        application's menu, list or tooltip, which it was told to leave alone, or a menu of
        its own. None if it has gone."""
        popup = self._describe(top_level)

        if popup is None:
            return None

        for field in ("active", "showing", "stack"):
            del popup[field]

        popup["belongsTo"] = self._belongs_to(top_level, windows)

        return popup

    def display_size(self):
        """The display's width and height, as they are now."""
        width, height, _ = self._display.geometry()

        return width, height

    def the_one(self, by, value):
        """The one window that matches, as `list` describes it.

        `by` is "id", "class", "title" or "pid". A class and a title are matched whole: part
        of a title is a guess, and a guess finds the wrong window sooner or later. Anything
        but exactly one match is an error that says how many there were.

        An application's frame and its own dialogs are one match. A dialog has its frame's
        class and its process, so whoever looks for the application by either finds both,
        and could never raise it with a dialog open. Where the windows that match all
        belong to one of them, as a dialog belongs to its owner, that one is the match: the
        window none of the others belongs to. Two that do not belong to one another are
        still two.
        """
        windows = self.list()
        matches = [window for window in windows if window[by] == value]

        if not matches and by == "id":
            raise NoSuchWindow(f"no managed window has the id {value}")

        matched = {window["id"] for window in matches}

        own = [
            window for window in matches
            if not any(owner in matched for owner in self._owners(windows, window["id"]))
        ]

        if len(own) != 1:
            apart = "" if len(own) == len(matches) else f", and {len(own)} of them belong to none of the others"

            raise WindowError(f"{len(matches)} windows match {by} {value}{apart}")

        return own[0]

    def raise_window(self, by, value):
        """Brings the one window that matches to the front, and returns it once it has come
        to rest as the active window. Which window matches is `the_one`'s rule.

        A window with a modal dialog of its own does not become the active one: the keyboard
        goes to the dialog, as it would for a person who clicked the window. The window
        manager sees to that for a dialog that says it is modal. A Java application sees to
        it itself: measured, its modal dialog tells the window manager no such thing. Either
        way it is not a failure. The answer is then the window, not active, with
        `blockedBy`: the id of the dialog that is. Any other window ending up active is
        an error.
        """
        identifier = self.the_one(by, value)["id"]

        # Asked of the window manager, the way a taskbar asks: it shows the window if it was
        # minimised, raises it and gives it the focus.
        self._display.send_to_window_manager(int(identifier, 16), "_NET_ACTIVE_WINDOW", FROM_A_TOOL)

        # The window manager acts a moment after it is asked, and a window that was
        # minimised is active before it is back in its place: the window manager slides it
        # there over a fifth of a second. The answer is the first look that finds the window
        # showing, with the keyboard where it belongs, and the same as the look before.
        # So which window is active is what was seen last, after everything came to rest.
        deadline = time.monotonic() + SETTLE_SECONDS
        before = None

        while time.monotonic() <= deadline:
            windows = self.list()
            now = next((window for window in windows if window["id"] == identifier), None)

            if now is None:
                raise WindowError(f"{identifier} was closed while it was being raised")

            blocked_by = None if now["active"] else self._blocking(windows, identifier)

            if now["showing"] and (now["active"] or blocked_by):
                answer = now if blocked_by is None else {**now, "blockedBy": blocked_by}

                if answer == before:
                    return answer

                before = answer
            else:
                before = None

            # Often while waiting for the window manager to act, and then one unhurried
            # look to see that nothing moves any more.
            time.sleep(0.04 if before is not None else 0.01)

        raise WindowError(f"{identifier} did not become the active window, and no dialog of its own did")

    @classmethod
    def _blocking(cls, windows, identifier):
        """The id of the active window, if it is a dialog of the given window: owned by it,
        or by a dialog of it. Measured: with a modal dialog of a modal dialog, the window
        manager gives the keyboard to the innermost. None if another window is active, or
        none is."""
        active = next((window["id"] for window in windows if window["active"]), None)

        return active if identifier in cls._owners(windows, active) else None

    @staticmethod
    def _owners(windows, identifier):
        """The windows a window belongs to, nearest first: its owner, its owner's owner, and
        so on. A window is not counted among its own."""
        owners = {window["id"]: window["owner"] for window in windows}
        found = []
        owner = owners.get(identifier)

        # No further than there are windows: owners that lead in a circle lead nowhere.
        for _ in windows:
            if owner is None or owner == identifier:
                break

            found.append(owner)
            owner = owners.get(owner)

        return found

    def place(self, identifier, x, y, width=None, height=None):
        """Puts the top left of a window's own area at a point, resizes it if asked, and
        returns the window as it is afterwards, wherever that is.

        A window that was maximised is made ordinary first: the window manager holds a
        maximised window where it is. The application is told where its window is at the
        end: see `_told`.
        """
        window = self.the_one("id", identifier)
        deadline = time.monotonic() + PLACE_SECONDS

        window = self._ordinary(window, deadline)
        window = self._send_to(window, x, y, width, height, (x, y), deadline)

        # A window that came to rest beside the mark, because its frame was not what it
        # said, is sent once more, by as far the other way.
        if (window["x"], window["y"]) != (x, y):
            window = self._send_to(window, 2 * x - window["x"], 2 * y - window["y"], width, height, (x, y), deadline)

        return self._told(window)

    def put(self, by, value, place, size=None):
        """Puts the one window that matches in a place named by a word, and returns it once it
        is there and at rest. Which window matches is `the_one`'s rule.

        The places are `PLACES`. Each is worked out from the display's size as it is now, by
        `frame_of`, and is where the window's frame goes, title bar and borders included: the
        window as a person sees it. `size` is a centered window's, (width, height), and
        `CENTERED` where none is given.

        `maximized` is the window manager's own maximised state. Any other place first makes
        a maximised window ordinary again. The window is not raised and is not given the
        keyboard: a caller that wants either raises it afterwards.

        A window that does not take the place is an error, `NotPlaced`, that holds the
        window as it is: one that is not showing, which nothing is done to; one that may not
        be as small or as large as the place, or grows by steps that do not add up to it; a
        dialog of a fixed size. A window that came to rest beside the place is looked at once
        more, `SECOND_LOOK_SECONDS` later, before it is an error. A window is answered as in
        its place only once it has been seen there at rest; one that changes its own size
        after that is not followed.
        """
        display_width, display_height, _ = self._display.geometry()
        wanted = frame_of(place, size, display_width, display_height)

        window = self.the_one(by, value)
        identifier = window["id"]
        named = place if size is None else f"{place} {size[0]}x{size[1]}"

        if not window["showing"]:
            raise NotPlaced(f"{identifier} is not showing, so it was not put {named}", window)

        last = time.monotonic() + PLACE_SECONDS
        deadline = last - KEPT_FOR_THE_SECOND_LOOK

        if place == "maximized":
            window = self._maximized(window, deadline)
        else:
            window = self._ordinary(window, deadline)
            window = self._frame_at(window, wanted, deadline)

        window = self._told(window)
        why = _why_not(window, place, wanted)

        if why:
            time.sleep(SECOND_LOOK_SECONDS)

            window = self._at_rest(identifier, last, lambda now: True)
            why = _why_not(window, place, wanted)

            # It got there after it was told where it was.
            if not why:
                window = self._told(window)

        if why:
            raise NotPlaced(f"{identifier} did not take the place {named}: {why}{self._limits(window)}", window)

        return window

    def _maximized(self, window, deadline):
        """Has the window manager maximise a window, and returns it once it has come to rest:
        maximised, or as it was if the window manager would not."""
        if _is_maximized(window):
            return window

        return self._change_state(window, ADD, deadline, _is_maximized)

    def _ordinary(self, window, deadline):
        """Has the window manager take a window's maximised state back, and returns it once
        it has come to rest. A window that is not maximised in either direction is left."""
        if not set(window["state"]) & MAXIMIZED:
            return window

        return self._change_state(window, REMOVE, deadline, lambda now: not set(now["state"]) & MAXIMIZED)

    def _change_state(self, before, action, deadline, done):
        """Asks the window manager to add or remove both maximised states of a window, the
        way a taskbar asks, and returns the window once it has come to rest."""
        identifier = before["id"]
        display = self._display

        display.send_to_window_manager(
            int(identifier, 16), "_NET_WM_STATE", action,
            display.atom("_NET_WM_STATE_MAXIMIZED_VERT"), display.atom("_NET_WM_STATE_MAXIMIZED_HORZ"), FROM_A_TOOL,
        )

        started = time.monotonic()

        # A window manager may refuse: a window of a fixed size can't be maximised. One that
        # has not changed the window by now will not.
        return self._at_rest(
            identifier, deadline, lambda now: done(now) or time.monotonic() > started + COMPLY_SECONDS
        )

    def _frame_at(self, window, wanted, deadline):
        """Asks the window manager to put a window's frame on a rectangle, and returns the
        window once it has come to rest, wherever that is.

        The window manager is told where the window's own area goes, inside the frame by the
        frame's extents. A frame that turns out to have other extents once the window is
        there is sent once more.
        """
        x, y, width, height = wanted

        for _ in range(2):
            frame = window["frame"]
            inner_width = width - frame["left"] - frame["right"]
            inner_height = height - frame["top"] - frame["bottom"]

            # A frame that leaves the window no room at all: the window can't take the place.
            if inner_width < 1 or inner_height < 1:
                break

            mark = (x + frame["left"], y + frame["top"])
            window = self._send_to(window, *mark, inner_width, inner_height, mark, deadline)

            if window["frame"] == frame:
                break

        return window

    def _told(self, window):
        """Tells the application where its window is, and returns the window as it is then.

        A window manager tells an application where its window is after it moved the window,
        and not after it also gave the window another size: ICCCM leaves the application to
        ask then. Java 17 does not ask. Measured on this image, with a Swing frame moved and
        resized by `place`: Java 17 kept the place the window had before, hundreds of pixels
        away, for as long as it was looked at, and so did every component Java reports a place
        for; Java 25 asks, and was right. Told here, Java 17 is right once it has read the
        message. The display shows nothing of it: the message moves nothing.

        Whether the application has read the message when this returns, the display can't
        show. Java does not answer the window manager's ping, which an application answers
        only once it has read what came before. Measured over the control server's wire,
        straight after the answer: Java 17 had not yet, in 6 of 330 places, and was right 13 to
        105 ms later; with its event thread kept busy, up to 626 ms.
        """
        identifier = window["id"]

        self._display.tell_where(int(identifier, 16), window["x"], window["y"], window["width"], window["height"])

        return self._one(identifier)

    def _limits(self, window):
        """What a window says of its own size that keeps it from a place, as the end of a
        sentence; or nothing when it says nothing of the kind."""
        hints = self._display.property(int(window["id"], 16), "WM_NORMAL_HINTS") or []

        if len(hints) < 11:
            return ""

        flags = hints[0]
        limits = []

        if flags & MIN_SIZE and hints[5] > 0 and hints[6] > 0:
            limits.append(f"it may be no smaller than {hints[5]}x{hints[6]}")

        if flags & MAX_SIZE and hints[7] > 0 and hints[8] > 0:
            limits.append(f"it may be no larger than {hints[7]}x{hints[8]}")

        if flags & SIZE_STEPS and (hints[9] > 1 or hints[10] > 1):
            limits.append(f"it grows by steps of {hints[9]}x{hints[10]}")

        return "".join(f"; {limit}" for limit in limits)

    def _send_to(self, before, x, y, width, height, mark, deadline):
        """Asks the window manager to move a window, and returns it once it has come to
        rest: at the mark, or wherever else the window manager put it."""
        identifier = before["id"]

        # Which of the four numbers are given, and that they say where the corner of the
        # window's frame goes: the window's own area is inside the frame by the frame's
        # left and top. The request could say where the own area goes instead, with static
        # gravity, and the window lands there too. But measured, the window manager then
        # keeps another place for it in mind: at the next move by the pointer the window
        # jumped down by the height of its title bar.
        request = NORTH_WEST_GRAVITY | (1 << 8) | (1 << 9) | (FROM_A_TOOL << 12)

        if width is not None:
            request |= (1 << 10) | (1 << 11)

        frame = before["frame"]

        self._display.send_to_window_manager(
            int(identifier, 16), "_NET_MOVERESIZE_WINDOW", request,
            x - frame["left"], y - frame["top"], width or 0, height or 0,
        )

        started = time.monotonic()

        def acted(window):
            arrived = (window["x"], window["y"]) == mark and (
                width is None or (window["width"], window["height"]) == (width, height)
            )

            # A window manager may hold a window where it is, or to a size of its own. One
            # that has not moved the window by now will not.
            return arrived or window != before or time.monotonic() > started + COMPLY_SECONDS

        return self._at_rest(identifier, deadline, acted)

    def _at_rest(self, identifier, deadline, ready):
        """A window, once it is ready and two looks in a row find it the same. One that is not
        by the deadline is an error that says where it was at the last look."""
        before = None

        while time.monotonic() <= deadline:
            now = self._one(identifier)

            if ready(now) and now == before:
                return now

            before = now
            time.sleep(0.04)

        where = "" if before is None else f": its frame was {_rectangle(_outline(before))} at the last look"

        raise WindowError(f"{identifier} did not come to rest in time{where}")

    def _one(self, identifier):
        for described in self.list():
            if described["id"] == identifier:
                return described

        raise WindowError(f"{identifier} was closed while it was being looked at")

    def _belongs_to(self, popup, windows):
        """The id of the managed window a popup belongs to, or None when the display has
        none it could be.

        A popup that names its owner belongs to it, or to the managed window its owner
        belongs to: measured, a Swing menu and a combo box's list that reach outside their
        window name the window they come from. A popup that names none, as a browser's own
        menu does, belongs to a managed window of the program that made it: the one with
        the keyboard, if that is one of them, and otherwise the one in front. A menu opens
        from the window that has the keyboard, and a click that opens one gives its window
        the keyboard first.
        """
        display = self._display
        managed = {window["id"] for window in windows}

        owner = popup

        for _ in range(MOST_OWNERS):
            owner = (display.property(owner, "WM_TRANSIENT_FOR") or [0])[0]

            if not owner or owner == display.root:
                break

            if _id(owner) in managed:
                return _id(owner)

        program = display.client(popup)
        its_own = [
            window for window in windows
            if window["showing"] and display.client(int(window["id"], 16)) == program
        ]

        if not its_own:
            return None

        # The list is bottom first, so the last is the one in front.
        return next((window["id"] for window in its_own if window["active"]), its_own[-1]["id"])

    def _describe(self, window):
        display = self._display
        attributes = display.attributes(window)

        if attributes is None:
            return None

        # Where the window's own area is on the display, without the window manager's frame.
        x, y = display.position(window)

        # WM_CLASS holds two names: the instance, which a command line can set, and the class.
        names = (display.property(window, "WM_CLASS") or "").split("\0")
        pid = display.property(window, "_NET_WM_PID")

        owner = (display.property(window, "WM_TRANSIENT_FOR") or [0])[0]
        owner = owner if owner and owner != display.root else None

        types = self._words(window, "_NET_WM_WINDOW_TYPE", "_NET_WM_WINDOW_TYPE_")
        extents = display.property(window, "_NET_FRAME_EXTENTS")

        return {
            "id": _id(window),
            "title": display.property(window, "_NET_WM_NAME") or display.property(window, "WM_NAME") or "",
            "class": names[1] if len(names) > 1 else "",
            "pid": pid[0] if pid else None,
            "x": x,
            "y": y,
            "width": attributes.width,
            "height": attributes.height,
            "active": False,
            "showing": attributes.map_state == IS_VIEWABLE,
            "stack": 0,
            # A window that lists no type is a dialog if it has an owner: the rule every
            # window manager follows.
            "type": types[0] if types else ("dialog" if owner else "normal"),
            "state": self._words(window, "_NET_WM_STATE", "_NET_WM_STATE_"),
            "owner": _id(owner) if owner else None,
            "frame": dict(zip(NO_FRAME, extents)) if extents and len(extents) == 4 else dict(NO_FRAME),
        }

    def _words(self, window, name, prefix):
        """A property that lists atoms, as words: lower case, without their common prefix."""
        names = [self._display.atom_name(atom) for atom in self._display.property(window, name) or []]

        return [name.removeprefix(prefix).lower() for name in names if name]

    def _managed(self):
        return self._display.property(self._display.root, "_NET_CLIENT_LIST_STACKING") or []

    def _frames(self):
        """Each managed window by the window that holds it on the display.

        A window manager puts a window inside a frame of its own, so what lies on the
        display, among the root window's children, is the frame.
        """
        display = self._display
        frames = {}

        for window in self._managed():
            holder = window

            while True:
                parent, _ = display.tree(holder) or (0, [])

                if parent in (0, display.root):
                    break

                holder = parent

            frames[holder] = window

        return frames

    def _active(self):
        return (self._display.property(self._display.root, "_NET_ACTIVE_WINDOW") or [0])[0]


def frame_of(place, size, display_width, display_height):
    """Where a window's frame goes for a place named by a word, on a display of a size: its
    x, y, width and height.

    The halves share the display with no gap and no overlap: on a display of an odd width the
    right half is the wider by a pixel. A centered frame that does not fit on the display is
    an error, as a rectangle outside the display is.
    """
    if place == "maximized":
        return 0, 0, display_width, display_height

    if place == "left_half":
        return 0, 0, display_width // 2, display_height

    if place == "right_half":
        return display_width // 2, 0, display_width - display_width // 2, display_height

    if place == "centered":
        width, height = size or CENTERED

        if not (1 <= width <= display_width and 1 <= height <= display_height):
            raise WindowError(
                f"a frame of {width}x{height} does not fit on the display, which is {display_width}x{display_height}"
            )

        return (display_width - width) // 2, (display_height - height) // 2, width, height

    raise WindowError(f"there is no place named {place}")


def _why_not(window, place, wanted):
    """Why a window is not in a place named by a word, in words; or nothing when it is."""
    outline = _outline(window)

    if place == "maximized" and not _is_maximized(window):
        return "the window manager did not maximise it"

    if outline != wanted:
        return f"its frame is {_rectangle(outline)}, where the place is {_rectangle(wanted)}"

    return ""


def _outline(window):
    """A window's frame on the display, title bar and borders included: x, y, width, height."""
    frame = window["frame"]

    return (
        window["x"] - frame["left"],
        window["y"] - frame["top"],
        window["width"] + frame["left"] + frame["right"],
        window["height"] + frame["top"] + frame["bottom"],
    )


def _rectangle(rectangle):
    x, y, width, height = rectangle

    return f"{width}x{height} at {x},{y}"


def _is_maximized(window):
    return MAXIMIZED <= set(window["state"])


def _id(window):
    return f"0x{window:08x}"


def _inside(x, y, left, top, width, height):
    return left <= x < left + width and top <= y < top + height


def _shared(one, other):
    """The rectangle two rectangles share, as the contract writes one, or None."""
    left, top = max(one[0], other[0]), max(one[1], other[1])
    right = min(one[0] + one[2], other[0] + other[2])
    bottom = min(one[1] + one[3], other[1] + other[3])

    if right <= left or bottom <= top:
        return None

    return {"x": left, "y": top, "width": right - left, "height": bottom - top}
