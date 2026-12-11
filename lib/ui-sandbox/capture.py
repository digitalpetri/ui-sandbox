"""Host-side file operations for CLI screenshots and MCP evidence.

A running desktop can change the contents of its output directory at any time.
Open each directory relative to its parent, then use that descriptor all the
way through a read, replacement or removal. Never follow guest-created links.
"""

import contextlib
import os
import secrets
import stat
import sys


@contextlib.contextmanager
def directory(path, *, create=False):
    # Walk .. in order. Lexical normalization would hide an intervening link.
    path = os.path.join(os.getcwd(), path)
    # Darwin exposes these system directories through symlinks.
    if sys.platform == "darwin" and path.split("/")[1] in ("tmp", "var"):
        path = "/private" + path

    flags = getattr(os, "O_PATH", os.O_RDONLY) | os.O_DIRECTORY | os.O_NOFOLLOW
    parent = os.open("/", flags)
    try:
        for part in path.split("/"):
            if not part:
                continue
            if create:
                with contextlib.suppress(FileExistsError):
                    os.mkdir(part, dir_fd=parent)
            child = os.open(part, flags, dir_fd=parent)
            os.close(parent)
            parent = child
        # listdir needs a readable descriptor. Only the destination needs read access.
        target = os.open(".", os.O_RDONLY | os.O_DIRECTORY, dir_fd=parent)
        os.close(parent)
        parent = target
        yield parent
    finally:
        os.close(parent)


def read_file(parent, name):
    flags = os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK
    with os.fdopen(os.open(name, flags, dir_fd=parent), "rb") as file:
        if not stat.S_ISREG(os.fstat(file.fileno()).st_mode):
            raise OSError(f"{name} is not a regular file")
        return file.read()


def write_atomically(path, data):
    with directory(os.path.dirname(path), create=True) as parent:
        # Replacing a private screenshot must never widen its permissions.
        mode = 0o644
        with contextlib.suppress(FileNotFoundError):
            mode &= os.stat(os.path.basename(path), dir_fd=parent, follow_symlinks=False).st_mode

        temporary = ".writing-" + secrets.token_hex(16)
        fd = os.open(temporary, os.O_CREAT | os.O_EXCL | os.O_WRONLY, mode, dir_fd=parent)
        try:
            with os.fdopen(fd, "wb") as file:
                file.write(data)
            os.replace(temporary, os.path.basename(path), src_dir_fd=parent, dst_dir_fd=parent)
        finally:
            with contextlib.suppress(FileNotFoundError):
                os.unlink(temporary, dir_fd=parent)


def take(path):
    """Consume one temporary capture, including on read failure."""
    with directory(os.path.dirname(path)) as parent:
        name = os.path.basename(path)
        try:
            return read_file(parent, name)
        finally:
            with contextlib.suppress(FileNotFoundError):
                os.unlink(name, dir_fd=parent)


def discard(path):
    with contextlib.suppress(FileNotFoundError), directory(os.path.dirname(path)) as parent:
        os.unlink(os.path.basename(path), dir_fd=parent)


if __name__ == "__main__":
    try:
        if len(sys.argv) == 2:
            discard(sys.argv[1])
        else:
            write_atomically(sys.argv[2], take(sys.argv[1]))
    except OSError as exc:
        sys.exit(f"ui: cannot save screenshot: {exc}")
