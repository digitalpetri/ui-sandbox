#!/usr/bin/env python3
"""NUL-safe Docker build context enumeration, hashing, and tar archiving.

Used by bin/ui (invoked via `python3 -I`) for:
  - Service build contexts: one NUL-delimited manifest used for both hashing and archiving.
  - Project image contexts (and extra BuildKit contexts): exact Docker/BuildKit ignore rules
    (<dockerfile>.dockerignore precedence over .dockerignore, negation rules, build/ included
    unless ignored, symlinks hashed by link target).

Requires Python 3.9 or later and its standard library alone.
"""

import hashlib
import os
import posixpath
import re
import stat
import sys
import tarfile


def _compile_pattern(pattern):
    """Compiles one cleaned .dockerignore glob pattern into a regex matching the path or
    anything beneath it, following Docker/BuildKit patternmatcher semantics."""
    i = 0
    length = len(pattern)
    out = ["^"]
    while i < length:
        ch = pattern[i]
        if ch == "*":
            if pattern[i : i + 3] == "**/":
                out.append("(?:.*/)?")
                i += 3
                continue
            if pattern[i : i + 2] == "**":
                out.append(".*")
                i += 2
                continue
            out.append("[^/]*")
        elif ch == "?":
            out.append("[^/]")
        elif ch == "[":
            end = i + 1
            if end < length and pattern[end] in ("!", "^"):
                end += 1
            if end < length and pattern[end] == "]":
                end += 1
            while end < length and pattern[end] != "]":
                end += 1
            if end >= length:
                out.append(r"\[")
            else:
                body = pattern[i + 1 : end]
                if body.startswith("!"):
                    body = "^" + body[1:]
                out.append("[" + body + "]")
                i = end
        elif ch == "\\" and i + 1 < length:
            i += 1
            out.append(re.escape(pattern[i]))
        else:
            out.append(re.escape(ch))
        i += 1
    out.append("(?:/.*)?$")
    return re.compile("".join(out), re.DOTALL)


def _clean_pattern(raw):
    cleaned = raw.strip()
    if not cleaned:
        return None
    while cleaned.startswith("/"):
        cleaned = cleaned[1:]
    cleaned = posixpath.normpath(cleaned)
    if cleaned in ("", ".", "..") or cleaned.startswith("../"):
        return None
    return cleaned


def load_ignore_rules(context_dir, dockerfile_abs=None):
    """Loads active ignore rules using Docker/BuildKit precedence:
    <dockerfile>.dockerignore if it exists, otherwise <context>/.dockerignore.

    Returns a list of (negated: bool, pattern: str, regex: Pattern).
    """
    candidates = []
    if dockerfile_abs:
        candidates.append(dockerfile_abs + ".dockerignore")
    candidates.append(os.path.join(context_dir, ".dockerignore"))

    ignore_file = None
    for candidate in candidates:
        if os.path.isfile(candidate):
            ignore_file = candidate
            break

    if ignore_file is None:
        return []

    rules = []
    with open(ignore_file, encoding="utf-8", errors="surrogateescape") as handle:
        for idx, raw_line in enumerate(handle):
            line = raw_line.rstrip("\r\n")
            if idx == 0 and line.startswith("\ufeff"):
                line = line[1:]
            stripped = line.strip()
            if not stripped or stripped.startswith("#"):
                continue
            neg = False
            if stripped.startswith("!"):
                neg = True
                stripped = stripped[1:]
            cleaned = _clean_pattern(stripped)
            if cleaned is None:
                continue
            rules.append((neg, cleaned, _compile_pattern(cleaned)))
    return rules


def _is_ignored(rel, rules):
    ignored = False
    for neg, _pat, regex in rules:
        if regex.match(rel):
            ignored = not neg
    return ignored


def _negation_could_match_under(rel_dir, neg_rules):
    prefix = rel_dir + "/"
    for _neg, pat, regex in neg_rules:
        if pat.startswith(("*", "?", "[")) or pat == rel_dir or pat.startswith(prefix) or rel_dir.startswith(pat + "/"):
            return True
        if regex.match(rel_dir):
            return True
    return False


def enumerate_context(context_dir, dockerfile_abs=None, ensure_paths=()):
    """Enumerates all non-ignored entries (regular files, symlinks, directories) in context_dir
    without following symlinks. Returns sorted POSIX relative paths."""
    real_root = os.path.realpath(context_dir)
    if not os.path.isdir(real_root):
        raise ValueError(f"context directory does not exist: {context_dir}")

    rules = load_ignore_rules(real_root, dockerfile_abs=dockerfile_abs)
    neg_rules = [rule for rule in rules if rule[0]]

    entries = []
    seen = set()

    for dirpath, dirnames, filenames in os.walk(real_root, topdown=True, followlinks=False):
        rel_parent = os.path.relpath(dirpath, real_root)
        if rel_parent == ".":
            rel_prefix = ""
        else:
            rel_prefix = rel_parent.replace(os.sep, "/") + "/"

        kept_dirnames = []
        for name in sorted(dirnames):
            rel = rel_prefix + name
            full = os.path.join(dirpath, name)
            st = os.lstat(full)
            if stat.S_ISLNK(st.st_mode):
                # Directory symlinks are archived/hashed as symlinks, never descended into.
                if not _is_ignored(rel, rules):
                    entries.append(rel)
                    seen.add(rel)
                continue

            if _is_ignored(rel, rules):
                if neg_rules and _negation_could_match_under(rel, neg_rules):
                    kept_dirnames.append(name)
                continue

            entries.append(rel)
            seen.add(rel)
            kept_dirnames.append(name)

        dirnames[:] = kept_dirnames

        for name in sorted(filenames):
            rel = rel_prefix + name
            if _is_ignored(rel, rules):
                continue
            full = os.path.join(dirpath, name)
            st = os.lstat(full)
            if not (stat.S_ISREG(st.st_mode) or stat.S_ISLNK(st.st_mode)):
                raise ValueError(f"unsupported special file in build context: {rel}")
            entries.append(rel)
            seen.add(rel)

    for extra in ensure_paths:
        norm = _clean_pattern(extra)
        if norm and norm not in seen:
            full = os.path.join(real_root, *norm.split("/"))
            if os.path.lexists(full):
                entries.append(norm)
                seen.add(norm)

    entries.sort(key=lambda item: item.encode("utf-8", "surrogateescape"))
    return entries


def _safe_member_path(real_root, rel):
    """Verifies rel is a safe context-relative path whose ancestor directories under real_root
    are real directories (never symlinks) and returns its full path."""
    if not rel or "\x00" in rel or rel.startswith("/"):
        raise ValueError(f"invalid context member path: {rel!r}")
    parts = rel.split("/")
    for part in parts:
        if part in ("", ".", ".."):
            raise ValueError(f"invalid context member path: {rel!r}")

    cur = real_root
    for part in parts[:-1]:
        cur = os.path.join(cur, part)
        st = os.lstat(cur)
        if stat.S_ISLNK(st.st_mode) or not stat.S_ISDIR(st.st_mode):
            raise ValueError(f"context member parent is not a real directory: {rel!r}")

    full = os.path.join(cur, parts[-1])
    if not os.path.lexists(full):
        raise ValueError(f"context member disappeared: {rel!r}")
    return full


def write_manifest(entries, out_path):
    with open(out_path, "wb") as handle:
        for rel in entries:
            handle.write(rel.encode("utf-8", "surrogateescape"))
            handle.write(b"\x00")


def read_manifest(manifest_path):
    with open(manifest_path, "rb") as handle:
        data = handle.read()
    if not data:
        return []
    parts = data.split(b"\x00")
    if parts and parts[-1] == b"":
        parts = parts[:-1]
    return [part.decode("utf-8", "surrogateescape") for part in parts]


def _sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        while True:
            chunk = handle.read(65536)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


def _hash_entry_list(digest, real_root, entries):
    for rel in entries:
        full = _safe_member_path(real_root, rel)
        st = os.lstat(full)
        rel_bytes = rel.encode("utf-8", "surrogateescape")
        if stat.S_ISLNK(st.st_mode):
            target = os.readlink(full).encode("utf-8", "surrogateescape")
            digest.update(b"l\x00" + rel_bytes + b"\x00" + target + b"\x00")
        elif stat.S_ISDIR(st.st_mode):
            digest.update(b"d\x00" + rel_bytes + b"\x00")
        elif stat.S_ISREG(st.st_mode):
            mode = b"755" if (st.st_mode & 0o111) else b"644"
            file_sha = _sha256_file(full).encode("ascii")
            digest.update(b"f\x00" + rel_bytes + b"\x00" + mode + b"\x00" + file_sha + b"\x00")
        else:
            raise ValueError(f"unsupported special file in build context: {rel}")


def compute_tag(context_dir, dockerfile_abs, dockerfile_rel, platform, build_args, entries, extra_contexts=()):
    real_root = os.path.realpath(context_dir)
    digest = hashlib.sha256()
    digest.update(b"dockerfile\x00" + dockerfile_rel.encode("utf-8", "surrogateescape") + b"\x00")
    digest.update(b"dockerfile-sha\x00" + _sha256_file(dockerfile_abs).encode("ascii") + b"\x00")
    if platform:
        digest.update(b"platform\x00" + platform.encode("utf-8") + b"\x00")
    for arg in build_args:
        digest.update(b"build-arg\x00" + arg.encode("utf-8", "surrogateescape") + b"\x00")

    _hash_entry_list(digest, real_root, entries)

    for ctx_name, ctx_path in extra_contexts:
        real_ctx = os.path.realpath(ctx_path)
        digest.update(b"extra-context\x00" + ctx_name.encode("utf-8") + b"\x00")
        ctx_entries = enumerate_context(real_ctx)
        _hash_entry_list(digest, real_ctx, ctx_entries)

    return digest.hexdigest()[:16]


def write_archive(context_dir, entries, stream):
    """Streams a PAX tar archive containing exactly the verified entries in context_dir."""
    real_root = os.path.realpath(context_dir)
    with tarfile.open(fileobj=stream, mode="w|", format=tarfile.PAX_FORMAT) as archive:
        for rel in entries:
            full = _safe_member_path(real_root, rel)
            st = os.lstat(full)
            info = tarfile.TarInfo(name=rel)
            info.mtime = int(st.st_mtime)
            info.uid = 0
            info.gid = 0
            info.uname = ""
            info.gname = ""
            if stat.S_ISLNK(st.st_mode):
                info.type = tarfile.SYMTYPE
                info.mode = 0o777
                info.linkname = os.readlink(full)
                archive.addfile(info)
            elif stat.S_ISDIR(st.st_mode):
                info.type = tarfile.DIRTYPE
                info.mode = stat.S_IMODE(st.st_mode)
                archive.addfile(info)
            elif stat.S_ISREG(st.st_mode):
                info.type = tarfile.REGTYPE
                info.mode = stat.S_IMODE(st.st_mode)
                info.size = st.st_size
                with open(full, "rb") as handle:
                    archive.addfile(info, fileobj=handle)
            else:
                raise ValueError(f"unsupported special file in build context: {rel}")


def _parse_flags(args):
    context_dir = None
    dockerfile = None
    dockerfile_rel = None
    platform = ""
    manifest_path = None
    out_path = None
    build_args = []
    extra_contexts = []
    ensure_dockerfile = False

    idx = 0
    while idx < len(args):
        flag = args[idx]
        if flag == "--ensure-dockerfile":
            ensure_dockerfile = True
            idx += 1
            continue
        if idx + 1 >= len(args):
            raise ValueError(f"missing value for {flag}")
        val = args[idx + 1]
        idx += 2
        if flag == "--context":
            context_dir = val
        elif flag == "--dockerfile":
            dockerfile = val
        elif flag == "--dockerfile-rel":
            dockerfile_rel = val
        elif flag == "--platform":
            platform = val
        elif flag == "--manifest":
            manifest_path = val
        elif flag == "--out":
            out_path = val
        elif flag == "--build-arg":
            build_args.append(val)
        elif flag == "--extra-context":
            name, sep, path = val.partition("=")
            if not sep or not name or not path:
                raise ValueError(f"invalid --extra-context: {val}")
            extra_contexts.append((name, path))
        else:
            raise ValueError(f"unknown flag: {flag}")

    return {
        "context": context_dir,
        "dockerfile": dockerfile,
        "dockerfile_rel": dockerfile_rel,
        "platform": platform,
        "manifest": manifest_path,
        "out": out_path,
        "build_args": build_args,
        "extra_contexts": extra_contexts,
        "ensure_dockerfile": ensure_dockerfile,
    }


def _dockerfile_ensure(context_dir, dockerfile_abs, enabled):
    if not enabled or not dockerfile_abs:
        return ()
    real_ctx = os.path.realpath(context_dir)
    real_df = os.path.realpath(dockerfile_abs)
    if real_df.startswith(real_ctx.rstrip("/") + "/"):
        return (os.path.relpath(real_df, real_ctx).replace(os.sep, "/"),)
    return ()


def main(argv=None):
    args = sys.argv[1:] if argv is None else list(argv)
    if not args:
        print("usage: context.py <manifest|hash|archive> ...", file=sys.stderr)
        return 2

    action = args[0]
    try:
        opts = _parse_flags(args[1:])
        context_dir = opts["context"]
        if not context_dir:
            raise ValueError("--context is required")

        if action == "manifest":
            if not opts["out"]:
                raise ValueError("--out is required")
            df_abs = opts["dockerfile"]
            ensure = _dockerfile_ensure(context_dir, df_abs, opts["ensure_dockerfile"])
            entries = enumerate_context(context_dir, dockerfile_abs=df_abs, ensure_paths=ensure)
            write_manifest(entries, opts["out"])
            return 0

        if action == "hash":
            df_abs = opts["dockerfile"]
            if not df_abs:
                raise ValueError("--dockerfile is required")
            df_rel = opts["dockerfile_rel"] or os.path.basename(df_abs)
            if opts["manifest"]:
                entries = read_manifest(opts["manifest"])
            else:
                ensure = _dockerfile_ensure(context_dir, df_abs, opts["ensure_dockerfile"])
                entries = enumerate_context(context_dir, dockerfile_abs=df_abs, ensure_paths=ensure)
            tag = compute_tag(
                context_dir,
                df_abs,
                df_rel,
                opts["platform"],
                opts["build_args"],
                entries,
                extra_contexts=opts["extra_contexts"],
            )
            print(tag)
            return 0

        if action == "archive":
            if not opts["manifest"]:
                raise ValueError("--manifest is required")
            entries = read_manifest(opts["manifest"])
            write_archive(context_dir, entries, sys.stdout.buffer)
            return 0

        print(f"context.py: unknown action '{action}'", file=sys.stderr)
        return 2
    except (OSError, ValueError) as exc:
        print(f"ui: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
