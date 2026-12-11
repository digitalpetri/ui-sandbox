"""Pictures of the display for the control server: its pixels, their hash, and a PNG.

A picture is read from the display's root window, which never holds the pointer: the
display draws the pointer over it on the way to a screen. So a hash is of what the
applications drew and nothing else.
"""

import ctypes
import hashlib
import io

import numpy
from PIL import Image, ImageDraw

from display import Color, DisplayError

# From X.h.
ALL_PLANES = ~0 & 0xFFFFFFFFFFFFFFFF
Z_PIXMAP = 2
LEAST_SIGNIFICANT_FIRST = 0

# zlib's fastest level. A picture is made to be looked at once, and the time to pack it is
# part of every look. The level is fixed, so the same pixels always pack to the same bytes.
PNG_LEVEL = 1

# The arrow drawn at the pointer when a picture is asked for with it: its outline, from the
# tip at 0, 0.
ARROW = [(0, 0), (0, 16), (4, 12), (7, 19), (10, 18), (7, 11), (12, 11)]


class Pictures:
    """Reads pixels from the display on the connection it is given."""

    def __init__(self, display):
        self._display = display

    def pixels(self, x, y, width, height):
        """A rectangle of the display as rows of red, green and blue bytes."""
        display = self._display
        image = display.x11.XGetImage(display.handle, display.root, x, y, width, height, ALL_PLANES, Z_PIXMAP)

        if not image:
            raise DisplayError(f"the display gave no picture of {width}x{height} at {x}, {y}")

        try:
            header = image.contents
            raw = ctypes.string_at(header.data, header.bytes_per_line * header.height)
            layout = (header.bits_per_pixel, header.bytes_per_line, header.byte_order)
            masks = (header.red_mask, header.green_mask, header.blue_mask)
        finally:
            display.x11.XDestroyImage(image)

        return self._colours(raw, width, height, layout, masks)

    def _colours(self, raw, width, height, layout, masks):
        bits, bytes_per_line, byte_order = layout
        rows = numpy.frombuffer(raw, numpy.uint8).reshape(height, bytes_per_line)

        # What a display of depth 24 gives: four bytes a pixel, blue first. Nothing to work
        # out, only to put in order.
        if bits == 32 and byte_order == LEAST_SIGNIFICANT_FIRST and masks == (0xFF0000, 0xFF00, 0xFF):
            return numpy.ascontiguousarray(rows.reshape(height, bytes_per_line // 4, 4)[:, :width, 2::-1])

        if bits not in (8, 16, 32):
            raise DisplayError(f"a display with {bits} bits to a pixel can't be read")

        order = "<" if byte_order == LEAST_SIGNIFICANT_FIRST else ">"
        values = numpy.ascontiguousarray(rows[:, : width * bits // 8]).view(f"{order}u{bits // 8}")

        # A display without colours of its own: each pixel is a place in a table.
        if not all(masks):
            return self._palette(1 << bits)[values]

        return numpy.stack([_channel(values, mask) for mask in masks], axis=-1).astype(numpy.uint8)

    def _palette(self, size):
        display = self._display
        colours = (Color * size)(*[Color(pixel=pixel) for pixel in range(size)])

        colormap = display.x11.XDefaultColormap(display.handle, display.x11.XDefaultScreen(display.handle))
        display.x11.XQueryColors(display.handle, colormap, colours, size)

        return numpy.array([(c.red >> 8, c.green >> 8, c.blue >> 8) for c in colours], numpy.uint8)


def digest(pixels):
    """The contract's hash of a picture: its size, then its pixels row by row."""
    height, width, _ = pixels.shape

    return hashlib.sha256(f"{width}x{height}:".encode("ascii") + pixels.tobytes()).hexdigest()


def png(pixels, pointer=None, size=None):
    """A picture as a PNG, with an arrow at `pointer` and scaled to `size` if asked.

    The same pixels and the same arguments give the same bytes.
    """
    height, width, _ = pixels.shape
    image = Image.frombuffer("RGB", (width, height), pixels.tobytes(), "raw", "RGB", 0, 1)

    if pointer is not None:
        outline = [(pointer[0] + x, pointer[1] + y) for x, y in ARROW]
        ImageDraw.Draw(image).polygon(outline, fill=(255, 255, 255), outline=(0, 0, 0))

    if size is not None and size != (width, height):
        image = image.resize(size, Image.Resampling.LANCZOS)

    packed = io.BytesIO()
    image.save(packed, "PNG", compress_level=PNG_LEVEL)

    return packed.getvalue()


def _channel(values, mask):
    """One colour of every pixel, as a byte, from the bits the display keeps it in."""
    shift = (mask & -mask).bit_length() - 1
    most = mask >> shift

    return ((values.astype(numpy.uint32) & mask) >> shift) * 255 // most
