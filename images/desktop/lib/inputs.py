"""The pointer and the keyboard for the control server.

Input goes to the display through its own test extension, in this process. Nothing is
started, so what is typed is never in a process's arguments, and the display has taken an
event by the time the call that sent it returns: no call waits to see the pointer move.
"""

import ctypes
import math
import time
import unicodedata
from collections import OrderedDict
from ctypes import POINTER, byref, c_int, c_uint, c_ulong, c_void_p

from display import DisplayError

BUTTONS = {"left": 1, "middle": 2, "right": 3}

# The wheel is four buttons: a notch is one press of one of them.
WHEEL_UP, WHEEL_DOWN, WHEEL_LEFT, WHEEL_RIGHT = 4, 5, 6, 7

# How long a button or a key is held, and the gap before the next. Long enough for a slow
# toolkit to take them as separate events, short enough that 4,000 characters fit well
# inside the two minutes `type` has.
HOLD_SECONDS = 0.004
GAP_SECONDS = 0.004

# Between the clicks of a double click: well inside the time any desktop allows.
BETWEEN_CLICKS_SECONDS = 0.05

# A drag moves in steps, because an application takes a press followed by one jump for a
# click, not a drag. The whole drag is held to a time that fits the bound on a call.
#
# An application may start a drag from the first move it takes, and not from the press, and
# take no move at all within a few pixels of the press. So the first move is a short one,
# past those few pixels along the drag's longer axis, which passes them by any measure, along
# either axis or straight, and rests until the application has taken it by itself. Then one
# step a frame, and a rest before the release, so that the last step is taken before it.
# Measured on a canvas that a page in an embedded browser draws, and that takes no move
# within 5 px of the press: with steps of 16 px 8 ms apart and nothing rested, the dragged
# component fell 15 to 160 px short of a drag of 200 or 240; as here, 6 px short in each of
# 5 drags of 200 px, under a load of 33 to 65.
DRAG_FIRST_STEP_PIXELS = 6
DRAG_FIRST_STEP_REST_SECONDS = 0.1
DRAG_STEP_PIXELS = 8
DRAG_STEP_SECONDS = 0.016
DRAG_END_REST_SECONDS = 0.05
DRAG_SECONDS = 3.0

# How long the keyboard rests before its layout is changed: since the last key was pressed,
# and since the layout last changed. A program reads the whole keyboard at its first key,
# and again when it hears of a change. A change that arrives while it is reading is lost to
# it: measured, a key lent 10 ms after a window's first key press never typed into that
# window. A program also reads a key press by what the key means when it gets to it, so a
# key lent to one character is not lent to another while a press of it may still be waiting.
REST_SECONDS = 0.15

SHIFT = 0xFFE1

# Characters that have a key of their own by another name.
NAMED_CHARACTERS = {"\n": 0xFF0D, "\t": 0xFF09}

# Names a caller may use besides the display's own, matched without regard to case.
ALIASES = {
    "ctrl": "Control_L", "control": "Control_L", "alt": "Alt_L", "shift": "Shift_L",
    "super": "Super_L", "meta": "Super_L", "win": "Super_L", "cmd": "Super_L",
    "enter": "Return", "esc": "Escape", "del": "Delete", "ins": "Insert",
    "backspace": "BackSpace", "pageup": "Prior", "pgup": "Prior", "pagedown": "Next", "pgdn": "Next",
}


class UnknownKey(DisplayError):
    """An element of `keys` that names no key."""

    def __init__(self, element):
        super().__init__(f"{element} is not a key")

        self.element = element


class Untypable(DisplayError):
    """A character no key can type. It says where in the text the character is, counted in
    code points from 0, and never what it is."""

    def __init__(self, position):
        super().__init__(f"the character at position {position} of the text is one no key types")

        self.position = position


class Inputs:
    """Sends pointer and keyboard events to the display on the connection it is given."""

    def __init__(self, display):
        self._display = display
        self._xtest = ctypes.CDLL("libXtst.so.6")

        for name, arguments in {
            "XTestQueryExtension": [c_void_p, POINTER(c_int), POINTER(c_int), POINTER(c_int), POINTER(c_int)],
            "XTestFakeMotionEvent": [c_void_p, c_int, c_int, c_int, c_ulong],
            "XTestFakeButtonEvent": [c_void_p, c_uint, c_int, c_ulong],
            "XTestFakeKeyEvent": [c_void_p, c_uint, c_int, c_ulong],
        }.items():
            getattr(self._xtest, name).argtypes = arguments

        unused = c_int()

        if not self._xtest.XTestQueryExtension(display.handle, byref(unused), byref(unused), byref(unused), byref(unused)):
            raise DisplayError("the display has no test extension to send input through")

        # Keys lent to characters the keyboard layout has no key for: keycode to keysym, the
        # one pressed longest ago first.
        self._lent = OrderedDict()

        # When a key was last pressed here, or the layout last changed.
        self._busy = time.monotonic()

    # --- The pointer ----------------------------------------------------------------------
    #
    # Each of these is a generator that pauses once, when its first input has reached the
    # display. A caller that acts on a condition holds the display still up to that pause,
    # and lets go for the rest: see Display.held_still.

    def move(self, x, y):
        self._move(x, y)
        yield

    def click(self, x, y, button, count):
        self._move(x, y)

        for click in range(count):
            if click:
                time.sleep(BETWEEN_CLICKS_SECONDS)

            self._press_and_release(self._xtest.XTestFakeButtonEvent, BUTTONS[button])

            if not click:
                yield

    def drag(self, path, button):
        self._move(*path[0])
        self._send(self._xtest.XTestFakeButtonEvent, BUTTONS[button], True)
        yield

        path = _with_a_first_step(path)

        legs = list(zip(path, path[1:]))
        steps = [max(1, math.ceil(math.dist(start, end) / DRAG_STEP_PIXELS)) for start, end in legs]
        pause = min(DRAG_STEP_SECONDS, DRAG_SECONDS / sum(steps))

        for leg, (((x0, y0), (x1, y1)), count) in enumerate(zip(legs, steps)):
            for step in range(1, count + 1):
                time.sleep(pause)
                self._move(x0 + (x1 - x0) * step // count, y0 + (y1 - y0) * step // count)

            if not leg:
                time.sleep(DRAG_FIRST_STEP_REST_SECONDS)

        time.sleep(DRAG_END_REST_SECONDS)
        self._send(self._xtest.XTestFakeButtonEvent, BUTTONS[button], False)

    def scroll(self, x, y, dy, dx):
        self._move(x, y)

        notches = [WHEEL_DOWN if dy > 0 else WHEEL_UP] * abs(dy) + [WHEEL_RIGHT if dx > 0 else WHEEL_LEFT] * abs(dx)

        for index, wheel in enumerate(notches):
            self._press_and_release(self._xtest.XTestFakeButtonEvent, wheel)

            if not index:
                yield

    # --- The keyboard ---------------------------------------------------------------------
    #
    # What to press is worked out first, so that nothing is pressed for a request that is
    # refused: `named` and `spelled` give combinations, each a list of keysyms held together.

    def named(self, keys):
        """The combinations that `keys` names: each element a key, or keys joined with `+`."""
        return [[self._named(name, element) for name in element.split("+")] for element in keys]

    def spelled(self, text):
        """The combinations that type a text: one key for each character."""
        keysyms = [_keysym(character) for character in text]

        if None in keysyms:
            raise Untypable(keysyms.index(None))

        return [[keysym] for keysym in keysyms]

    def strike(self, combinations):
        """Presses combinations one after another. A generator, as the pointer's are: it
        pauses once, when the first has been pressed.

        The keys the first combinations need and the layout lacks are lent before this
        returns, and so before a caller holds the display still: a program can read the
        keyboard again only while the display is free.
        """
        where, spare = self._keyboard()
        end = self._lend(combinations, 0, where, spare)

        return self._strike(combinations, where, spare, end)

    def _strike(self, combinations, where, spare, end):
        position = 0

        while position < len(combinations):
            for index in range(position, end):
                strokes = [where[keysym] for keysym in combinations[index]]
                held = any(shifted for _, shifted in strokes) and SHIFT not in combinations[index]
                keycodes = ([where[SHIFT][0]] if held else []) + [keycode for keycode, _ in strokes]

                for keycode in keycodes:
                    self._send(self._xtest.XTestFakeKeyEvent, keycode, True)

                    if keycode in self._lent:
                        self._lent.move_to_end(keycode)

                time.sleep(HOLD_SECONDS)

                for keycode in reversed(keycodes):
                    self._send(self._xtest.XTestFakeKeyEvent, keycode, False)

                self._busy = time.monotonic()
                time.sleep(GAP_SECONDS)

                if not index:
                    yield

            # As many more as the keyboard can type at once, with the keys it lacks lent
            # to it first.
            position = end

            if position < len(combinations):
                end = self._lend(combinations, position, where, spare)

    def _named(self, name, element):
        """The keysym a name in `keys` stands for."""
        keysym = _keysym(name) if len(name) == 1 and _visible(name) else None

        if keysym is None and name and "\0" not in name:
            keysym = self._display.x11.XStringToKeysym(ALIASES.get(name.lower(), name).encode("utf-8", "replace"))

        if not keysym:
            raise UnknownKey(element)

        return keysym

    def _keyboard(self):
        """The keyboard as it is now: where each keysym is, as its keycode and whether it
        needs Shift, and the keys that mean nothing. Read on every call, because a session
        may change its layout."""
        display = self._display
        first, last, width = c_int(), c_int(), c_int()

        display.x11.XDisplayKeycodes(display.handle, byref(first), byref(last))

        count = last.value - first.value + 1
        table = display.x11.XGetKeyboardMapping(display.handle, first.value, count, byref(width))

        if not table:
            raise DisplayError("the display does not say what its keyboard is")

        try:
            rows = [table[index * width.value : (index + 1) * width.value] for index in range(count)]
        finally:
            display.x11.XFree(table)

        where, spare = {}, []

        for keycode, row in enumerate(rows, first.value):
            if not any(row):
                spare.append(keycode)

            # The first two columns are the key alone and the key with Shift.
            for shifted, keysym in enumerate(row[:2]):
                if keysym:
                    where.setdefault(keysym, (keycode, bool(shifted)))

            # A key this lent, that something else has since given another meaning, is no
            # longer this one's to take back.
            if keycode in self._lent and row[0] != self._lent[keycode]:
                del self._lent[keycode]

        if SHIFT not in where:
            raise DisplayError("the keyboard has no Shift key")

        return where, spare

    def _lend(self, combinations, start, where, spare):
        """Lends keys that mean nothing to the characters the layout has no key for, for as
        many combinations from `start` on as there are keys to lend, and returns where
        those combinations end.

        A lent key keeps its meaning until every such key is taken and another character
        needs one. Then the one pressed longest ago is lent again.
        """
        needed, kept = [], set()
        end = start

        for combination in combinations[start:]:
            new = [keysym for keysym in dict.fromkeys(combination) if keysym not in where and keysym not in needed]
            used = {where[keysym][0] for keysym in combination if keysym in where} & set(self._lent)

            if len(needed) + len(new) + len(kept | used) > len(spare) + len(self._lent):
                break

            needed += new
            kept |= used
            end += 1

        if end == start:
            raise DisplayError("the keyboard has no key to spare for a character it lacks")

        if not needed:
            return end

        time.sleep(max(0, self._busy + REST_SECONDS - time.monotonic()))

        # All at once, with every other program kept from the display: each then hears of
        # the changes together and reads the keyboard once.
        display = self._display

        with display.held_still():
            for keysym in needed:
                if spare:
                    keycode = spare.pop()
                else:
                    keycode = next(lent for lent in self._lent if lent not in kept)
                    del where[self._lent.pop(keycode)]

                # Given twice, for the key alone and with Shift. Given once, the display
                # would work out a pair for a letter by itself, and a capital would come
                # out small.
                display.x11.XChangeKeyboardMapping(display.handle, keycode, 2, (c_ulong * 2)(keysym, keysym), 1)

                self._lent[keycode] = keysym
                where[keysym] = (keycode, False)

        self._busy = time.monotonic()

        return end

    def _move(self, x, y):
        # -1: the screen the pointer is on, and this display has one.
        self._xtest.XTestFakeMotionEvent(self._display.handle, -1, x, y, 0)
        self._display.sync()

    def _send(self, event, which, down):
        event(self._display.handle, which, down, 0)
        self._display.sync()

    def _press_and_release(self, event, which):
        self._send(event, which, True)
        time.sleep(HOLD_SECONDS)

        self._send(event, which, False)
        time.sleep(GAP_SECONDS)


def _with_a_first_step(path):
    """The path with its first step as a leg of its own: the point of the first leg that is
    DRAG_FIRST_STEP_PIXELS from the press along the leg's longer axis, or its end where it
    is no longer. The path goes through the same points, and only its first leg is split.

    Along the longer axis, and not straight: a diagonal's first step of 6 px straight is
    4 px along each axis, which an application that measures each axis takes for no move."""
    (x0, y0), (x1, y1) = path[0], path[1]
    longer = max(abs(x1 - x0), abs(y1 - y0))

    if longer <= DRAG_FIRST_STEP_PIXELS:
        return path

    first = (
        x0 + round((x1 - x0) * DRAG_FIRST_STEP_PIXELS / longer),
        y0 + round((y1 - y0) * DRAG_FIRST_STEP_PIXELS / longer),
    )

    return [path[0], first, *path[1:]]


def _visible(character):
    """Whether a character is one a person can see in a key's name: not a space of any
    kind, a line or paragraph separator, a control character, or a mark that only changes
    how the text around it is laid out, such as its direction."""
    return unicodedata.category(character) not in ("Zs", "Zl", "Zp", "Cc", "Cf", "Cs")


def _keysym(character):
    """The keysym that types a character. None for one that no key types."""
    code = ord(character)

    if character in NAMED_CHARACTERS:
        return NAMED_CHARACTERS[character]

    # Control characters, and the halves of a pair that JSON let through alone.
    if code < 0x20 or 0x7F <= code < 0xA0 or 0xD800 <= code <= 0xDFFF:
        return None

    # Latin-1 is its own keysym. Every other character's is its code point with a mark.
    return code if code <= 0xFF else 0x01000000 | code
