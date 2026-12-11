# Display HTTP API

The control server drives the display over HTTP on port 7900 inside the container, never
published. Every request carries `Authorization: Bearer <DESKTOP_CONTROL_TOKEN>`.
`desktop-control` and the `tools/ui` display commands are its clients.

| Request | Answer |
| --- | --- |
| `GET /health` | Server name and version, display size and depth, window manager, image, keyboard layout. |
| `GET /screenshot` | A PNG of the display. Optional query: `x`, `y`, `width`, `height` together for a region; `to_width`, `to_height` together to scale; `pointer=1` to draw the pointer. |
| `POST /call` | Body `{"tool": <name>, "arguments": {...}}`. Answers `{"result": ...}`. |

The tools of `/call`:

| Tool | Arguments | Does |
| --- | --- | --- |
| `windows` | none | Lists managed windows, bottom of the stack first. |
| `pointer` | none | Reports pointer coordinates. |
| `window_at` | `x`, `y` | Reports what is at a point: a window, a popup, or the bare desktop. |
| `windows_in` | `x`, `y`, `width`, `height` | Lists windows and popups intersecting a rectangle. |
| `move` | `x`, `y` | Moves the pointer. |
| `click` | `x`, `y`, `button` (`left`, `middle`, `right`), `count` (1 to 3) | Clicks at a point. |
| `drag` | `path` (2 to 64 `[x, y]` points), `button` | Presses at the first point, moves through the rest, releases at the last. |
| `scroll` | `x`, `y`, `dy`, `dx` (-100 to 100 notches) | Turns the scroll wheel at a point. Positive `dy` is down. |
| `type` | `text` (1 to 4,000 characters), `window` | Types text into the focused window. |
| `key` | `keys` (1 to 32 names, e.g. `Return`, `ctrl+s`), `window` | Presses keys sequentially. |
| `raise` | `id` | Shows a window, raises it, and focuses it. |
| `place` | `id`, and `place` (`maximized`, `centered`, `left_half`, `right_half`) or `x`, `y`, with optional `width`, `height` | Moves and resizes a window. |

- `move`, `click`, `drag`, and `scroll` accept an optional `if` guard: `{"rectangle": {x, y, width,
  height}, "sha256": <hash>}`. Input is sent only if that region still matches; otherwise the
  server returns `{"done": false}` with the current picture. Compute the digest over the
  ASCII prefix `<width>x<height>:` followed by unscaled RGB bytes in row order. Exclude
  the pointer and PNG encoding.
- `type` and `key` accept an optional `window` id that must be the active window.
- Refused requests return a status and `{"error": {"code", "message"}}`: 400 `invalid_request`,
  `unknown_key`, or `untypable`; 401 `unauthorized`; 404 `unknown_tool`, `no_such_window`, or
  `not_found`; 409 `not_placed`; 500 `failed`; 504 `timeout`. If a call times out, work may still be in
  progress. A failed placement can also have moved the window. Check the current display
  before retrying an action.
- One call at a time reaches the display. Calls time out at 5 s (`type` at 120 s).
