"""Filesystem operations used by the HTTP layer.

All functions take virtual paths, resolve them through a PathResolver and raise
BridgeError on failure.  No shell commands are ever executed.
"""

from __future__ import annotations

import fnmatch
import grp
import os
import pwd
import re
import secrets
import shutil
import stat
import threading
import time
from collections import OrderedDict
from functools import lru_cache
from typing import Any, Callable, Iterable, Iterator

from .errors import BridgeError, bad_request, conflict, from_os_error, not_found
from .paths import PathResolver, Resolved, validate_name

CHUNK = 1024 * 1024
BINARY_SAMPLE = 8192
SYSTEM_PSEUDO_DIRS = ("/proc", "/sys", "/dev")


# --------------------------------------------------------------------- helpers
@lru_cache(maxsize=512)
def _user_name(uid: int) -> str | None:
    try:
        return pwd.getpwuid(uid).pw_name
    except (KeyError, OverflowError):
        return None


@lru_cache(maxsize=512)
def _group_name(gid: int) -> str | None:
    try:
        return grp.getgrgid(gid).gr_name
    except (KeyError, OverflowError):
        return None


def _extension(name: str) -> str:
    base = name[1:] if name.startswith(".") else name
    if "." not in base:
        return ""
    return base.rsplit(".", 1)[1].lower()


def _natural_key(name: str) -> list[Any]:
    return [int(t) if t.isdigit() else t.casefold() for t in re.split(r"(\d+)", name)]


def _file_type(mode: int) -> str:
    if stat.S_ISDIR(mode):
        return "dir"
    if stat.S_ISREG(mode):
        return "file"
    if stat.S_ISLNK(mode):
        return "symlink"
    return "other"


def _special_kind(mode: int) -> str | None:
    if stat.S_ISFIFO(mode):
        return "fifo"
    if stat.S_ISSOCK(mode):
        return "socket"
    if stat.S_ISCHR(mode):
        return "char_device"
    if stat.S_ISBLK(mode):
        return "block_device"
    return None


def entry_info(resolver: PathResolver, res: Resolved, st: os.stat_result | None = None) -> dict[str, Any]:
    """Describe a filesystem entry (the entry itself; symlinks are not followed)."""
    if st is None:
        st = os.lstat(res.real)
    name = res.virtual.rsplit("/", 1)[-1] or "/"
    ftype = _file_type(st.st_mode)
    info: dict[str, Any] = {
        "name": name,
        "path": res.virtual,
        "type": ftype,
        "size": st.st_size,
        "mtime": st.st_mtime,
        "mtime_ns": str(st.st_mtime_ns),
        "mode": format(stat.S_IMODE(st.st_mode), "04o"),
        "permissions": stat.filemode(st.st_mode),
        "uid": st.st_uid,
        "gid": st.st_gid,
        "owner": _user_name(st.st_uid),
        "group": _group_name(st.st_gid),
        "hidden": name.startswith("."),
        "extension": _extension(name) if ftype != "dir" else "",
    }
    special = _special_kind(st.st_mode)
    if special:
        info["special"] = special
    if ftype == "symlink":
        try:
            info["link_target"] = os.readlink(res.real)
        except OSError:
            info["link_target"] = None
        try:
            target = resolver.resolve(res.virtual)
            tst = os.stat(target.real)
            info["target_type"] = _file_type(tst.st_mode)
            info["target_path"] = target.virtual
            if stat.S_ISREG(tst.st_mode):
                info["size"] = tst.st_size
        except (OSError, BridgeError):
            info["target_type"] = "broken"
    return info


def stat_path(resolver: PathResolver, vpath: str) -> dict[str, Any]:
    res = resolver.lresolve(vpath)
    try:
        return entry_info(resolver, res)
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc


def _require_dir(resolver: PathResolver, vpath: str) -> Resolved:
    res = resolver.resolve(vpath)
    try:
        st = os.stat(res.real)
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    if not stat.S_ISDIR(st.st_mode):
        raise BridgeError(400, "NOT_A_DIRECTORY", "Not a directory", path=res.virtual)
    return res


# ------------------------------------------------------------------- listing
class ListingCache:
    """Small LRU cache of sorted directory listings for fast pagination."""

    def __init__(self, ttl: float = 30.0, max_items: int = 8) -> None:
        self.ttl = ttl
        self.max_items = max_items
        self._data: OrderedDict[tuple, tuple[int, float, list]] = OrderedDict()
        self._lock = threading.Lock()

    def get(self, key: tuple, dir_mtime_ns: int) -> list | None:
        with self._lock:
            item = self._data.get(key)
            if not item:
                return None
            mtime_ns, created, entries = item
            if mtime_ns != dir_mtime_ns or time.monotonic() - created > self.ttl:
                self._data.pop(key, None)
                return None
            self._data.move_to_end(key)
            return entries

    def put(self, key: tuple, dir_mtime_ns: int, entries: list) -> None:
        with self._lock:
            self._data[key] = (dir_mtime_ns, time.monotonic(), entries)
            self._data.move_to_end(key)
            while len(self._data) > self.max_items:
                self._data.popitem(last=False)

    def clear(self) -> None:
        with self._lock:
            self._data.clear()


SORT_FIELDS = ("name", "size", "mtime", "type")


def list_dir(
    resolver: PathResolver,
    cache: ListingCache,
    vpath: str,
    *,
    sort: str = "name",
    order: str = "asc",
    hidden: bool = True,
    dirs_first: bool = True,
    offset: int = 0,
    limit: int = 500,
    filter_text: str = "",
) -> dict[str, Any]:
    if sort not in SORT_FIELDS:
        raise bad_request(f"Invalid sort field; use one of {', '.join(SORT_FIELDS)}")
    if order not in ("asc", "desc"):
        raise bad_request("Invalid order; use 'asc' or 'desc'")
    res = _require_dir(resolver, vpath)
    try:
        dir_mtime_ns = os.stat(res.real).st_mtime_ns
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc

    key = (res.real, sort, order, hidden, dirs_first, filter_text.casefold())
    rows = cache.get(key, dir_mtime_ns)
    if rows is None:
        rows = _scan_sorted(resolver, res, sort, order, hidden, dirs_first, filter_text)
        cache.put(key, dir_mtime_ns, rows)

    page = rows[offset: offset + limit]
    entries = []
    for row in page:
        child = resolver.child(res, row[0])
        try:
            entries.append(entry_info(resolver, child, row[2]))
        except OSError:
            # Entry vanished or is unreadable; report minimal info.
            entries.append({"name": row[0], "path": child.virtual, "type": "other",
                            "size": 0, "mtime": 0, "mtime_ns": "0", "hidden": row[0].startswith("."),
                            "extension": _extension(row[0]), "error": "unreadable"})
    parent = None if res.virtual == "/" else (res.virtual.rsplit("/", 1)[0] or "/")
    return {
        "path": res.virtual,
        "parent": parent,
        "total": len(rows),
        "offset": offset,
        "limit": limit,
        "entries": entries,
        "writable": os.access(res.real, os.W_OK),
    }


def _scan_sorted(resolver: PathResolver, res: Resolved, sort: str, order: str,
                 hidden: bool, dirs_first: bool, filter_text: str) -> list:
    """Return rows (name, is_dir, stat_or_None) sorted as requested.

    For name/type sorting only the directory entry type is needed, so per-entry
    ``stat`` calls are deferred to the requested page.  This keeps very large
    directories fast (PRoot makes every syscall expensive).
    """
    need_stat = sort in ("size", "mtime")
    needle = filter_text.casefold()
    rows: list[tuple[str, bool, os.stat_result | None]] = []
    try:
        with os.scandir(res.real) as it:
            for entry in it:
                name = entry.name
                if not hidden and name.startswith("."):
                    continue
                if needle and needle not in name.casefold():
                    continue
                try:
                    is_dir = entry.is_dir(follow_symlinks=False)
                    if entry.is_symlink() and resolver.host_root:
                        is_dir = entry.is_dir(follow_symlinks=True)
                    elif entry.is_symlink():
                        try:
                            target = resolver.resolve(res.virtual.rstrip("/") + "/" + name)
                            is_dir = os.path.isdir(target.real)
                        except BridgeError:
                            is_dir = False
                    st = entry.stat(follow_symlinks=False) if need_stat else None
                except OSError:
                    is_dir, st = False, None
                rows.append((name, is_dir, st))
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc

    reverse = order == "desc"
    if sort == "name":
        rows.sort(key=lambda r: _natural_key(r[0]), reverse=reverse)
    elif sort == "type":
        rows.sort(key=lambda r: (_extension(r[0]), _natural_key(r[0])), reverse=reverse)
    elif sort == "size":
        rows.sort(key=lambda r: (-1 if r[1] or not r[2] else r[2].st_size, _natural_key(r[0])), reverse=reverse)
    elif sort == "mtime":
        rows.sort(key=lambda r: (r[2].st_mtime_ns if r[2] else -1, _natural_key(r[0])), reverse=reverse)
    if dirs_first:
        rows.sort(key=lambda r: not r[1])  # stable: keeps the order inside groups
    return rows


# ---------------------------------------------------------------- reading
def _looks_binary(sample: bytes) -> bool:
    if b"\x00" in sample:
        return True
    try:
        sample.decode("utf-8")
        return False
    except UnicodeDecodeError as exc:
        # A multi-byte character cut at the end of the sample is fine.
        return not (exc.reason == "unexpected end of data" and exc.start >= len(sample) - 3)


def _trim_partial_utf8(data: bytes) -> bytes:
    """Drop an incomplete UTF-8 sequence at the end of a chunk."""
    for back in range(1, min(4, len(data)) + 1):
        b = data[-back]
        if b & 0b1100_0000 == 0b1000_0000:  # continuation byte
            continue
        if b & 0b1000_0000 == 0:  # ascii
            return data
        need = 2 if b & 0b1110_0000 == 0b1100_0000 else 3 if b & 0b1111_0000 == 0b1110_0000 else 4
        return data if back >= need else data[:-back]
    return data


def _hexdump(data: bytes, base: int) -> str:
    lines = []
    for i in range(0, len(data), 16):
        chunk = data[i:i + 16]
        hexpart = " ".join(f"{b:02x}" for b in chunk)
        asc = "".join(chr(b) if 32 <= b < 127 else "." for b in chunk)
        lines.append(f"{base + i:08x}  {hexpart:<47}  |{asc}|")
    return "\n".join(lines)


def read_range(resolver: PathResolver, vpath: str, offset: int, length: int,
               max_bytes: int, align_lines: bool = False, fmt: str = "text") -> dict[str, Any]:
    if fmt not in ("text", "hex"):
        raise bad_request("format must be 'text' or 'hex'")
    res = resolver.resolve(vpath)
    try:
        st = os.stat(res.real)
        if stat.S_ISDIR(st.st_mode):
            raise BridgeError(400, "IS_A_DIRECTORY", "Is a directory", path=res.virtual)
        if not stat.S_ISREG(st.st_mode):
            raise BridgeError(400, "NOT_A_REGULAR_FILE", "Only regular files can be read",
                              path=res.virtual)
        length = max(0, min(length, max_bytes if fmt == "text" else min(max_bytes, 256 * 1024)))
        if fmt == "hex":
            offset -= offset % 16
        with open(res.real, "rb") as fh:
            sample = fh.read(BINARY_SAMPLE)
            binary = _looks_binary(sample)
            fh.seek(offset)
            data = fh.read(length)
            eof = fh.tell() >= st.st_size or len(data) < length
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc

    if fmt == "hex":
        text, used = _hexdump(data, offset), len(data)
        encoding = "hex"
    else:
        if align_lines and not eof:
            cut = data.rfind(b"\n")
            if cut != -1:
                data = data[:cut + 1]
        if not eof:
            data = _trim_partial_utf8(data)
        used = len(data)
        try:
            text, encoding = data.decode("utf-8"), "utf-8"
        except UnicodeDecodeError:
            text, encoding = data.decode("utf-8", errors="replace"), "utf-8-lossy"
    next_offset = offset + used
    return {
        "path": res.virtual,
        "offset": offset,
        "length": used,
        "next_offset": next_offset,
        "size": st.st_size,
        "eof": next_offset >= st.st_size,
        "binary": binary,
        "encoding": encoding,
        "mtime_ns": str(st.st_mtime_ns),
        "text": text,
    }


def open_for_download(resolver: PathResolver, vpath: str) -> tuple[Resolved, os.stat_result]:
    res = resolver.resolve(vpath)
    try:
        st = os.stat(res.real)
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    if stat.S_ISDIR(st.st_mode):
        raise BridgeError(400, "IS_A_DIRECTORY", "Folders cannot be downloaded directly",
                          path=res.virtual)
    if not stat.S_ISREG(st.st_mode):
        raise BridgeError(400, "NOT_A_REGULAR_FILE", "Only regular files can be downloaded",
                          path=res.virtual)
    if not os.access(res.real, os.R_OK):
        raise BridgeError(403, "PERMISSION_DENIED", "Permission denied", path=res.virtual)
    return res, st


# ---------------------------------------------------------------- writing
def unique_name(dir_real: str, name: str) -> str:
    """Return 'name (1).ext', 'name (2).ext', ... that does not exist yet."""
    if name.startswith(".") and name.count(".") == 1:
        stem, ext = name, ""
    elif "." in name.lstrip("."):
        stem, ext = name.rsplit(".", 1)
        ext = "." + ext
        if stem.endswith(".tar"):
            stem, ext = stem[:-4], ".tar" + ext
    else:
        stem, ext = name, ""
    for i in range(1, 10_000):
        candidate = f"{stem} ({i}){ext}"
        if not os.path.lexists(os.path.join(dir_real, candidate)):
            return candidate
    raise conflict("Could not find a free file name", code="ALREADY_EXISTS")


def write_stream(
    resolver: PathResolver,
    vpath: str,
    chunks: Iterable[bytes],
    *,
    on_conflict: str = "fail",
    expected_mtime_ns: str | None = None,
    expected_length: int | None = None,
) -> dict[str, Any]:
    """Write a file from a stream of chunks without ever silently overwriting.

    * ``expected_mtime_ns`` given  -> "save": the file must exist and must not
      have been modified since it was read; it is then replaced atomically.
    * otherwise, if the target exists, ``on_conflict`` decides:
      ``fail`` (409), ``rename`` (pick 'name (1).ext') or ``overwrite``.
    """
    if on_conflict not in ("fail", "rename", "overwrite"):
        raise bad_request("on_conflict must be 'fail', 'rename' or 'overwrite'")
    target = resolver.resolve(vpath)
    name = target.virtual.rsplit("/", 1)[-1]
    validate_name(name)
    parent_v = target.virtual.rsplit("/", 1)[0] or "/"
    parent = _require_dir(resolver, parent_v)
    real = resolver.child(parent, name).real

    if expected_length is not None:
        try:
            free = shutil.disk_usage(parent.real).free
            if expected_length > free:
                raise BridgeError(507, "NO_SPACE", "Not enough free space for this file",
                                  path=target.virtual, details={"free": free, "needed": expected_length})
        except OSError:
            pass

    existing: os.stat_result | None
    try:
        existing = os.lstat(real)
    except FileNotFoundError:
        existing = None
    except OSError as exc:
        raise from_os_error(exc, target.virtual) from exc

    replace = False
    if expected_mtime_ns is not None:
        if existing is None:
            raise conflict("The file was deleted or moved since it was opened", target.virtual,
                           code="FILE_GONE")
        if not stat.S_ISREG(existing.st_mode):
            raise BridgeError(400, "NOT_A_REGULAR_FILE", "Target is not a regular file", target.virtual)
        if str(existing.st_mtime_ns) != str(expected_mtime_ns):
            raise conflict("The file was modified by someone else since it was opened",
                           target.virtual, code="MODIFIED",
                           details={"current_mtime_ns": str(existing.st_mtime_ns),
                                    "current_size": existing.st_size})
        replace = True
    elif existing is not None:
        if on_conflict == "fail":
            raise conflict("A file or folder with that name already exists", target.virtual)
        if on_conflict == "rename":
            name = unique_name(parent.real, name)
            real = resolver.child(parent, name).real
            existing = None
        else:  # overwrite
            if stat.S_ISDIR(existing.st_mode):
                raise BridgeError(409, "IS_A_DIRECTORY", "Cannot overwrite a folder with a file",
                                  path=target.virtual)
            replace = True

    final_v = resolver.child(parent, name).virtual
    try:
        if replace:
            _replace_atomically(real, parent.real, name, chunks, existing)
        else:
            _create_exclusive(real, chunks)
    except BridgeError:
        raise
    except FileExistsError as exc:
        raise conflict("A file or folder with that name already exists", final_v) from exc
    except OSError as exc:
        raise from_os_error(exc, final_v) from exc
    return entry_info(resolver, resolver.child(parent, name))


def _write_all(fd: int, chunks: Iterable[bytes]) -> int:
    total = 0
    for chunk in chunks:
        view = memoryview(chunk)
        while view:
            n = os.write(fd, view)
            view = view[n:]
            total += n
    return total


def _create_exclusive(real: str, chunks: Iterable[bytes]) -> None:
    fd = os.open(real, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o644)
    ok = False
    try:
        _write_all(fd, chunks)
        os.fsync(fd)
        ok = True
    finally:
        os.close(fd)
        if not ok:
            try:
                os.unlink(real)
            except OSError:
                pass


def _replace_atomically(real: str, parent_real: str, name: str, chunks: Iterable[bytes],
                        existing: os.stat_result | None) -> None:
    tmp = os.path.join(parent_real, f".{name}.ubf-{secrets.token_hex(4)}.tmp")
    mode = stat.S_IMODE(existing.st_mode) if existing else 0o644
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    ok = False
    try:
        _write_all(fd, chunks)
        os.fsync(fd)
        ok = True
    finally:
        os.close(fd)
        if not ok:
            try:
                os.unlink(tmp)
            except OSError:
                pass
    try:
        os.chmod(tmp, mode)
        if existing is not None:
            try:
                os.chown(tmp, existing.st_uid, existing.st_gid)
            except OSError:
                pass
        os.replace(tmp, real)
    except OSError:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise


def make_dir(resolver: PathResolver, vpath: str, parents: bool = False,
             exist_ok: bool = False) -> dict[str, Any]:
    res = resolver.lresolve(vpath)
    validate_name(res.virtual.rsplit("/", 1)[-1] or "")
    try:
        if parents:
            os.makedirs(res.real, exist_ok=exist_ok)
        elif exist_ok and os.path.isdir(res.real):
            return entry_info(resolver, res)
        else:
            os.mkdir(res.real)
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    return entry_info(resolver, res)


def touch(resolver: PathResolver, vpath: str) -> dict[str, Any]:
    res = resolver.lresolve(vpath)
    validate_name(res.virtual.rsplit("/", 1)[-1] or "")
    parent_v = res.virtual.rsplit("/", 1)[0] or "/"
    _require_dir(resolver, parent_v)
    try:
        fd = os.open(res.real, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o644)
        os.close(fd)
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    return entry_info(resolver, res)


def rename(resolver: PathResolver, vpath: str, new_name: str) -> dict[str, Any]:
    validate_name(new_name, "new_name")
    src = resolver.lresolve(vpath)
    if src.virtual == "/":
        raise bad_request("The root folder cannot be renamed")
    parent_v = src.virtual.rsplit("/", 1)[0] or "/"
    parent = Resolved(parent_v, resolver.real_of(parent_v))
    dest = resolver.child(parent, new_name)
    if not os.path.lexists(src.real):
        raise not_found(src.virtual)
    if dest.real == src.real:
        return entry_info(resolver, src)
    if os.path.lexists(dest.real):
        raise conflict("A file or folder with that name already exists", dest.virtual)
    try:
        os.rename(src.real, dest.real)
    except OSError as exc:
        raise from_os_error(exc, src.virtual) from exc
    return entry_info(resolver, dest)


# ------------------------------------------------------------------ search
def search(resolver: PathResolver, vpath: str, query: str, *, hidden: bool = True,
           include_system: bool = False, max_results: int = 500,
           timeout_s: float = 20.0) -> dict[str, Any]:
    if not query:
        raise bad_request("A search query is required")
    root = _require_dir(resolver, vpath)
    wildcard = any(ch in query for ch in "*?[")
    pattern = query.casefold()

    def matches(name: str) -> bool:
        folded = name.casefold()
        return fnmatch.fnmatchcase(folded, pattern) if wildcard else pattern in folded

    deadline = time.monotonic() + timeout_s
    results: list[dict[str, Any]] = []
    scanned = 0
    truncated = timed_out = False
    stack = [root]
    while stack:
        current = stack.pop()
        try:
            with os.scandir(current.real) as it:
                entries = list(it)
        except OSError:
            continue
        for entry in entries:
            scanned += 1
            name = entry.name
            if not hidden and name.startswith("."):
                continue
            child = resolver.child(current, name)
            try:
                is_dir = entry.is_dir(follow_symlinks=False)
            except OSError:
                is_dir = False
            if matches(name):
                try:
                    results.append(entry_info(resolver, child))
                except OSError:
                    pass
                if len(results) >= max_results:
                    truncated = True
                    break
            if is_dir:
                if not include_system and child.virtual in SYSTEM_PSEUDO_DIRS:
                    continue
                stack.append(child)
        if truncated:
            break
        if time.monotonic() > deadline:
            timed_out = True
            break
    return {"path": root.virtual, "query": query, "results": results, "scanned": scanned,
            "truncated": truncated, "timed_out": timed_out}


def grep_file(resolver: PathResolver, vpath: str, query: str, *, case_sensitive: bool = False,
              max_results: int = 1000, timeout_s: float = 20.0) -> dict[str, Any]:
    if not query:
        raise bad_request("A search query is required")
    res = resolver.resolve(vpath)
    needle = query if case_sensitive else query.casefold()
    deadline = time.monotonic() + timeout_s
    matches: list[dict[str, Any]] = []
    truncated = timed_out = False
    line_no = 0
    offset = 0
    try:
        if not os.path.isfile(res.real):
            raise BridgeError(400, "NOT_A_REGULAR_FILE", "Only regular files can be searched",
                              path=res.virtual)
        with open(res.real, "rb") as fh:
            while True:
                raw = fh.readline(CHUNK)
                if not raw:
                    break
                line_no += 1
                text = raw.decode("utf-8", errors="replace").rstrip("\r\n")
                hay = text if case_sensitive else text.casefold()
                col = hay.find(needle)
                if col != -1:
                    start = max(0, col - 80)
                    matches.append({"line": line_no, "offset": offset, "column": col,
                                    "preview": text[start:start + 300],
                                    "preview_start": start})
                    if len(matches) >= max_results:
                        truncated = True
                        break
                offset += len(raw)
                if line_no % 2000 == 0 and time.monotonic() > deadline:
                    timed_out = True
                    break
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    return {"path": res.virtual, "query": query, "matches": matches, "truncated": truncated,
            "timed_out": timed_out}


def dir_size(resolver: PathResolver, vpath: str, timeout_s: float = 10.0) -> dict[str, Any]:
    root = resolver.resolve(vpath)
    deadline = time.monotonic() + timeout_s
    total = files = dirs = 0
    complete = True
    stack = [root.real]
    while stack:
        if time.monotonic() > deadline:
            complete = False
            break
        current = stack.pop()
        try:
            with os.scandir(current) as it:
                for entry in it:
                    try:
                        if entry.is_dir(follow_symlinks=False):
                            dirs += 1
                            stack.append(entry.path)
                        else:
                            files += 1
                            total += entry.stat(follow_symlinks=False).st_size
                    except OSError:
                        pass
        except OSError:
            continue
    return {"path": root.virtual, "size": total, "files": files, "dirs": dirs, "complete": complete}


def storage_info(resolver: PathResolver, vpath: str = "/") -> dict[str, Any]:
    res = resolver.resolve(vpath)
    try:
        usage = shutil.disk_usage(res.real)
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    return {"path": res.virtual, "total": usage.total, "used": usage.used, "free": usage.free}


def walk_tree(
    resolver: PathResolver,
    vpath: str,
    *,
    max_entries: int = 50_000,
    timeout_s: float = 30.0,
) -> dict[str, Any]:
    """Return a pre-order manifest of subdirectories and regular files under *vpath*.

    Used by cross-storage folder transfers (Ubuntu -> Android) to compute accurate
    totals upfront and preserve empty directories without following symlinks.
    """
    root = _require_dir(resolver, vpath)
    deadline = time.monotonic() + timeout_s
    entries: list[dict[str, Any]] = []
    total_bytes = 0
    total_files = 0
    total_dirs = 0
    truncated = False
    timed_out = False

    # Stack items: (Resolved_dir, rel_prefix)
    stack: list[tuple[Resolved, str]] = [(root, "")]
    while stack:
        if time.monotonic() > deadline:
            timed_out = True
            break
        current, rel_prefix = stack.pop()
        try:
            with os.scandir(current.real) as it:
                children = sorted(it, key=lambda e: e.name.casefold())
        except OSError:
            continue

        subdirs: list[tuple[Resolved, str]] = []
        for child in children:
            if len(entries) >= max_entries:
                truncated = True
                break
            rel = f"{rel_prefix}/{child.name}" if rel_prefix else child.name
            child_res = resolver.child(current, child.name)
            try:
                st = child.stat(follow_symlinks=False)
            except OSError:
                continue
            if stat.S_ISDIR(st.st_mode):
                total_dirs += 1
                entries.append({
                    "rel_path": rel,
                    "path": child_res.virtual,
                    "type": "dir",
                    "size": 0,
                })
                subdirs.append((child_res, rel))
            elif stat.S_ISREG(st.st_mode):
                total_files += 1
                total_bytes += st.st_size
                entries.append({
                    "rel_path": rel,
                    "path": child_res.virtual,
                    "type": "file",
                    "size": st.st_size,
                })
        if truncated:
            break
        for sub in reversed(subdirs):
            stack.append(sub)

    return {
        "path": root.virtual,
        "entries": entries,
        "total_bytes": total_bytes,
        "total_files": total_files,
        "total_dirs": total_dirs,
        "truncated": truncated,
        "timed_out": timed_out,
    }


# --------------------------------------------------- tree walking for jobs
def iter_tree(real: str) -> Iterator[tuple[str, os.stat_result]]:
    """Yield (real_path, lstat) for a path and everything below it (pre-order)."""
    st = os.lstat(real)
    yield real, st
    if stat.S_ISDIR(st.st_mode):
        try:
            with os.scandir(real) as it:
                children = [e.path for e in it]
        except OSError:
            children = []
        for child in children:
            try:
                yield from iter_tree(child)
            except OSError:
                continue


def remove_entry(real: str, on_progress: Callable[[str, int], None] | None = None,
                 should_stop: Callable[[], bool] | None = None,
                 on_error: Callable[[str, OSError], None] | None = None) -> None:
    """Remove a file, symlink or whole directory tree (links are never followed)."""
    st = os.lstat(real)
    if not stat.S_ISDIR(st.st_mode):
        os.unlink(real)
        if on_progress:
            on_progress(real, st.st_size)
        return
    try:
        with os.scandir(real) as it:
            children = [e.path for e in it]
    except OSError as exc:
        if on_error:
            on_error(real, exc)
            return
        raise
    for child in children:
        if should_stop and should_stop():
            return
        try:
            remove_entry(child, on_progress, should_stop, on_error)
        except OSError as exc:
            if on_error:
                on_error(child, exc)
            else:
                raise
    os.rmdir(real)
    if on_progress:
        on_progress(real, 0)
