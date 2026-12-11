#!/usr/bin/env python3
"""Small HTTP echo server for the ui-sandbox sample project.

Writes a UUID to /data/id once on first start (or regenerates it if missing, empty, or
invalid) and serves:
  GET /id                  plain-text UUID
  GET /... [?delay_ms=N]   JSON {"id": ..., "method": "GET", "path": ...}
  POST /...                JSON {"id": ..., "method": "POST", "path": ..., "body": ...}
"""

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import re
import signal
import tempfile
import threading
import time
from urllib.parse import parse_qs, urlsplit
import uuid

UUID_PATTERN = re.compile(
    r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
)
ID_PATTERN = UUID_PATTERN
MAX_ID_FILE_BYTES = 128
MAX_BODY_BYTES = 64 * 1024
MAX_DELAY_MS = 10_000


def parse_uuid(raw_bytes):
    """Returns a canonical lowercase UUID if raw_bytes is bounded ASCII holding one, else None."""
    if len(raw_bytes) > MAX_ID_FILE_BYTES:
        return None
    try:
        text = raw_bytes.decode("ascii").strip()
    except UnicodeDecodeError:
        return None
    if not UUID_PATTERN.fullmatch(text):
        return None
    return text


def load_or_create_id(path):
    """Reads an existing valid UUID from path, or creates and atomically persists a new UUID."""
    try:
        with open(path, "rb") as handle:
            raw = handle.read(MAX_ID_FILE_BYTES + 1)
        existing = parse_uuid(raw)
        if existing is not None:
            return existing
    except OSError:
        pass

    new_id = str(uuid.uuid4())
    parent = os.path.dirname(os.path.abspath(path))
    os.makedirs(parent, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(dir=parent, prefix=".id-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(new_id + "\n")
        os.chmod(tmp_path, 0o644)
        os.replace(tmp_path, path)
    except BaseException:
        try:
            os.remove(tmp_path)
        except OSError:
            pass
        raise
    return new_id


def parse_delay_ms(query):
    """Parses optional delay_ms query parameter in [0, MAX_DELAY_MS], or raises ValueError."""
    params = parse_qs(query, keep_blank_values=True)
    if "delay_ms" not in params:
        return 0
    values = params["delay_ms"]
    if len(values) != 1:
        raise ValueError("delay_ms must appear once")
    delay_ms = int(values[0])
    if delay_ms < 0 or delay_ms > MAX_DELAY_MS:
        raise ValueError(f"delay_ms must be between 0 and {MAX_DELAY_MS}")
    return delay_ms


def make_handler(server_id):
    class EchoHandler(BaseHTTPRequestHandler):
        def _send(self, status, content_type, body_bytes):
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body_bytes)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body_bytes)

        def do_GET(self):
            parts = urlsplit(self.path)
            try:
                delay_ms = parse_delay_ms(parts.query)
            except ValueError:
                self._send(400, "text/plain; charset=utf-8", b"invalid delay_ms\n")
                return
            if delay_ms > 0:
                time.sleep(delay_ms / 1000.0)
            if parts.path == "/id":
                self._send(200, "text/plain; charset=utf-8", (server_id + "\n").encode("utf-8"))
                return
            payload = {
                "id": server_id,
                "method": "GET",
                "path": self.path,
            }
            body = (json.dumps(payload, separators=(",", ":")) + "\n").encode("utf-8")
            self._send(200, "application/json; charset=utf-8", body)

        def do_POST(self):
            raw_len = self.headers.get("Content-Length", "0")
            try:
                length = int(raw_len)
            except ValueError:
                self._send(400, "text/plain; charset=utf-8", b"invalid Content-Length\n")
                return
            if length < 0 or length > MAX_BODY_BYTES:
                self._send(413, "text/plain; charset=utf-8", b"body too large\n")
                return
            data = self.rfile.read(length) if length > 0 else b""
            payload = {
                "id": server_id,
                "method": "POST",
                "path": self.path,
                "body": data.decode("utf-8", "replace"),
            }
            body = (json.dumps(payload, separators=(",", ":")) + "\n").encode("utf-8")
            self._send(200, "application/json; charset=utf-8", body)

        def log_message(self, format, *args):
            # Keep service logs concise.
            pass

    return EchoHandler


def main():
    id_path = os.environ.get("ECHO_ID_FILE", "/data/id")
    host = os.environ.get("ECHO_HOST", "0.0.0.0")
    port = int(os.environ.get("ECHO_PORT", "8080"))

    server_id = load_or_create_id(id_path)
    httpd = ThreadingHTTPServer((host, port), make_handler(server_id))

    def handle_stop(_signum, _frame):
        threading.Thread(target=httpd.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, handle_stop)
    signal.signal(signal.SIGINT, handle_stop)

    print(f"echo listening on {host}:{port} (id={server_id})", flush=True)
    try:
        httpd.serve_forever()
    finally:
        httpd.server_close()


if __name__ == "__main__":
    main()
