"""The connection to the display that the window helper and the control server share.

It talks to the display itself, through libX11 and Python's own ctypes. So it starts no
process, needs no package the image does not already have, and a question takes
milliseconds where a chain of xprop and xwininfo takes a third of a second.
"""

import contextlib
import ctypes
from ctypes import POINTER, byref, c_char_p, c_int, c_long, c_uint, c_ulong, c_ushort, c_void_p


class DisplayError(Exception):
    """Something a caller can act on: no display, no such window, a picture that can't be read."""


class WindowAttributes(ctypes.Structure):
    _fields_ = [
        ("x", c_int), ("y", c_int), ("width", c_int), ("height", c_int),
        ("border_width", c_int), ("depth", c_int), ("visual", c_void_p), ("root", c_ulong),
        ("class_", c_int), ("bit_gravity", c_int), ("win_gravity", c_int),
        ("backing_store", c_int), ("backing_planes", c_ulong), ("backing_pixel", c_ulong),
        ("save_under", c_int), ("colormap", c_ulong), ("map_installed", c_int),
        ("map_state", c_int), ("all_event_masks", c_long), ("your_event_mask", c_long),
        ("do_not_propagate_mask", c_long), ("override_redirect", c_int), ("screen", c_void_p),
    ]


class ClientMessage(ctypes.Structure):
    # An XEvent is a union of 24 longs. The padding makes this at least as large, because
    # the library copies a whole event whatever its kind.
    _fields_ = [
        ("type", c_int), ("serial", c_ulong), ("send_event", c_int), ("display", c_void_p),
        ("window", c_ulong), ("message_type", c_ulong), ("format", c_int), ("data", c_long * 5),
        ("padding", c_long * 16),
    ]


class ConfigureNotify(ctypes.Structure):
    # As Xlib.h lays out an XConfigureEvent, padded to an XEvent like ClientMessage above.
    _fields_ = [
        ("type", c_int), ("serial", c_ulong), ("send_event", c_int), ("display", c_void_p),
        ("event", c_ulong), ("window", c_ulong), ("x", c_int), ("y", c_int),
        ("width", c_int), ("height", c_int), ("border_width", c_int), ("above", c_ulong),
        ("override_redirect", c_int), ("padding", c_long * 16),
    ]


class Image(ctypes.Structure):
    # The start of an XImage. What follows it here is the library's own.
    _fields_ = [
        ("width", c_int), ("height", c_int), ("xoffset", c_int), ("format", c_int),
        ("data", c_void_p), ("byte_order", c_int), ("bitmap_unit", c_int),
        ("bitmap_bit_order", c_int), ("bitmap_pad", c_int), ("depth", c_int),
        ("bytes_per_line", c_int), ("bits_per_pixel", c_int),
        ("red_mask", c_ulong), ("green_mask", c_ulong), ("blue_mask", c_ulong),
    ]


class Color(ctypes.Structure):
    _fields_ = [
        ("pixel", c_ulong), ("red", c_ushort), ("green", c_ushort), ("blue", c_ushort),
        ("flags", ctypes.c_char), ("pad", ctypes.c_char),
    ]


class Connection(ctypes.Structure):
    # The start of the library's own record of a connection, as Xlib.h lays it out for its
    # macros. The last two are what the display told this program when it connected: the
    # bits every id this program makes begins with, and the bits it may choose itself.
    _fields_ = [
        ("ext_data", c_void_p), ("private1", c_void_p), ("fd", c_int), ("private2", c_int),
        ("proto_major_version", c_int), ("proto_minor_version", c_int), ("vendor", c_char_p),
        ("resource_base", c_ulong), ("resource_mask", c_ulong),
    ]


def _library():
    """libX11, with the types of every function that is called through it.

    Without them ctypes passes a pointer as a 32-bit int and the call crashes.
    """
    x11 = ctypes.CDLL("libX11.so.6")

    signatures = {
        "XOpenDisplay": (c_void_p, [c_char_p]),
        "XCloseDisplay": (c_int, [c_void_p]),
        "XDefaultRootWindow": (c_ulong, [c_void_p]),
        "XDefaultScreen": (c_int, [c_void_p]),
        "XDefaultColormap": (c_ulong, [c_void_p, c_int]),
        "XInternAtom": (c_ulong, [c_void_p, c_char_p, c_int]),
        "XGetAtomName": (c_void_p, [c_void_p, c_ulong]),
        "XGetWindowProperty": (c_int, [
            c_void_p, c_ulong, c_ulong, c_long, c_long, c_int, c_ulong,
            POINTER(c_ulong), POINTER(c_int), POINTER(c_ulong), POINTER(c_ulong), POINTER(c_void_p),
        ]),
        "XFree": (c_int, [c_void_p]),
        "XGetWindowAttributes": (c_int, [c_void_p, c_ulong, POINTER(WindowAttributes)]),
        "XTranslateCoordinates": (c_int, [
            c_void_p, c_ulong, c_ulong, c_int, c_int, POINTER(c_int), POINTER(c_int), POINTER(c_ulong),
        ]),
        "XQueryTree": (c_int, [
            c_void_p, c_ulong, POINTER(c_ulong), POINTER(c_ulong), POINTER(c_void_p), POINTER(c_uint),
        ]),
        "XQueryPointer": (c_int, [
            c_void_p, c_ulong, POINTER(c_ulong), POINTER(c_ulong),
            POINTER(c_int), POINTER(c_int), POINTER(c_int), POINTER(c_int), POINTER(c_uint),
        ]),
        "XSendEvent": (c_int, [c_void_p, c_ulong, c_int, c_long, c_void_p]),
        "XSync": (c_int, [c_void_p, c_int]),
        "XSetErrorHandler": (c_void_p, [c_void_p]),
        "XGrabServer": (c_int, [c_void_p]),
        "XUngrabServer": (c_int, [c_void_p]),
        "XGetImage": (POINTER(Image), [c_void_p, c_ulong, c_int, c_int, c_uint, c_uint, c_ulong, c_int]),
        "XDestroyImage": (c_int, [POINTER(Image)]),
        "XQueryColors": (c_int, [c_void_p, c_ulong, POINTER(Color), c_int]),
        "XDisplayKeycodes": (c_int, [c_void_p, POINTER(c_int), POINTER(c_int)]),
        "XGetKeyboardMapping": (POINTER(c_ulong), [c_void_p, ctypes.c_ubyte, c_int, POINTER(c_int)]),
        "XChangeKeyboardMapping": (c_int, [c_void_p, c_int, c_int, POINTER(c_ulong), c_int]),
        "XStringToKeysym": (c_ulong, [c_char_p]),
    }

    for name, (result, arguments) in signatures.items():
        function = getattr(x11, name)
        function.restype = result
        function.argtypes = arguments

    return x11


# A window can go away between being listed and being asked about. Xlib's own answer to that
# is to end the process. This one lets the call fail, and the caller leaves the window out.
_IGNORE_ERRORS = ctypes.CFUNCTYPE(c_int, c_void_p, c_void_p)(lambda display, event: 0)


class Display:
    """One connection to the display.

    Not safe to share between threads without a lock: Xlib takes one caller at a time.
    """

    def __init__(self, name=None):
        self.x11 = _library()
        self.x11.XSetErrorHandler(_IGNORE_ERRORS)

        self.handle = self.x11.XOpenDisplay(name.encode() if name else None)

        if not self.handle:
            raise DisplayError("the display does not answer")

        self.root = self.x11.XDefaultRootWindow(self.handle)

        # The same for every program on one display: which bits of an id a program chooses.
        self._own_bits = Connection.from_address(self.handle).resource_mask

        self._atoms = {}
        self._names = {}
        self._holds = 0

    def close(self):
        self.x11.XCloseDisplay(self.handle)

    def sync(self):
        """Returns once the display has carried out everything it was sent."""
        self.x11.XSync(self.handle, 0)

    def client(self, window):
        """Which program's connection made a window, as a number that two windows of one
        connection share and no window of another has.

        The display hands every program that connects a range of ids, and every window the
        program makes has an id of that range. So it needs nothing from the program, and
        holds for a window that says nothing of itself.
        """
        return window & ~self._own_bits

    def geometry(self):
        """The display's width, height and depth, as it is now."""
        attributes = self.attributes(self.root)

        if attributes is None:
            raise DisplayError("the display does not say what size it is")

        return attributes.width, attributes.height, attributes.depth

    @contextlib.contextmanager
    def held_still(self):
        """Keeps every other program from drawing on the display, or asking it anything.

        What is looked at inside is still what is there when the input sent inside arrives.
        Nothing inside may wait for another program: it could not answer. One hold may be
        taken inside another; the display is let go when the outermost ends.
        """
        if not self._holds:
            self.x11.XGrabServer(self.handle)

        self._holds += 1

        try:
            yield
        finally:
            self._holds -= 1

            if not self._holds:
                self.x11.XUngrabServer(self.handle)
                self.sync()

    def attributes(self, window):
        """A window's place, size and state. None if there is no such window."""
        attributes = WindowAttributes()

        if not self.x11.XGetWindowAttributes(self.handle, window, byref(attributes)):
            return None

        return attributes

    def position(self, window):
        """Where a window's top left corner is on the display."""
        x, y, child = c_int(), c_int(), c_ulong()

        self.x11.XTranslateCoordinates(self.handle, window, self.root, 0, 0, byref(x), byref(y), byref(child))

        return x.value, y.value

    def tree(self, window):
        """A window's parent and its children, bottom of the stack first. None if it is gone."""
        root, parent, children, count = c_ulong(), c_ulong(), c_void_p(), c_uint()

        if not self.x11.XQueryTree(self.handle, window, byref(root), byref(parent), byref(children), byref(count)):
            return None

        try:
            listed = list(ctypes.cast(children, POINTER(c_ulong))[: count.value]) if children.value else []
        finally:
            if children.value:
                self.x11.XFree(children)

        return parent.value, listed

    def pointer(self):
        """Where the pointer is."""
        root, child, x, y = c_ulong(), c_ulong(), c_int(), c_int()
        window_x, window_y, mask = c_int(), c_int(), c_uint()

        self.x11.XQueryPointer(
            self.handle, self.root, byref(root), byref(child),
            byref(x), byref(y), byref(window_x), byref(window_y), byref(mask),
        )

        return x.value, y.value

    def send_to_window_manager(self, window, message, *data):
        """Asks the window manager for something, the way a taskbar or a pager asks."""
        request = ClientMessage()
        request.type = 33  # ClientMessage
        request.window = window
        request.message_type = self.atom(message)
        request.format = 32

        for index, value in enumerate(data):
            request.data[index] = value

        # SubstructureNotify and SubstructureRedirect: what a window manager listens on.
        self.x11.XSendEvent(self.handle, self.root, 0, (1 << 19) | (1 << 20), ctypes.addressof(request))
        self.sync()

    def tell_where(self, window, x, y, width, height):
        """Tells the program that made a window where the window's own area is on the display,
        the way ICCCM has a window manager tell it after a move: a ConfigureNotify of its own,
        in the display's coordinates.

        It moves nothing. A program that keeps its window's place in mind takes it from such
        a message, and from a real ConfigureNotify only a size.
        """
        told = ConfigureNotify()
        told.type = 22  # ConfigureNotify
        told.send_event = 1
        told.event = window
        told.window = window
        told.x, told.y, told.width, told.height = x, y, width, height

        # StructureNotify: what the program listens on for its own window.
        self.x11.XSendEvent(self.handle, window, 0, 1 << 17, ctypes.addressof(told))
        self.sync()

    def atom(self, name):
        if name not in self._atoms:
            self._atoms[name] = self.x11.XInternAtom(self.handle, name.encode(), 0)

        return self._atoms[name]

    def atom_name(self, atom):
        if atom not in self._names:
            name = self.x11.XGetAtomName(self.handle, atom)

            if not name:
                return ""

            self._names[atom] = ctypes.string_at(name).decode("ascii", "replace")
            self.x11.XFree(name)

        return self._names[atom]

    def property(self, window, name):
        """One property of a window: a list of numbers, or text. None if it has none."""
        kind, size = c_ulong(), c_int()
        count, remaining, data = c_ulong(), c_ulong(), c_void_p()

        status = self.x11.XGetWindowProperty(
            self.handle, window, self.atom(name), 0, 4096, 0, 0,
            byref(kind), byref(size), byref(count), byref(remaining), byref(data),
        )

        if status != 0 or not data.value:
            return None

        try:
            # A property of 32-bit items comes back as C longs, whatever a long is here.
            if size.value == 32:
                return list(ctypes.cast(data, POINTER(c_ulong))[: count.value])

            return ctypes.string_at(data, count.value).decode("utf-8", "replace").rstrip("\0")
        finally:
            self.x11.XFree(data)
