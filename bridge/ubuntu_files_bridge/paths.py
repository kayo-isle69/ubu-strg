"""Virtual path handling.

Every path exchanged with the client is a *virtual* absolute POSIX path such as
``/etc/hosts``.  Virtual paths are interpreted relative to the configured root
directory (``/`` when the bridge runs inside proot-distro, or the rootfs
directory when it runs from native Termux).

Symlinks are resolved *chroot-style*: an absolute link target is interpreted
relative to the configured root, never relative to the host filesystem, and the
final real path is always verified to lie inside the root.  This prevents path
traversal (``..``) and symlink escapes.
"""

from __future__ import annotations

import errno
import os
import posixpath
import stat
from dataclasses import dataclass

from .errors import BridgeError, bad_request

MAX_SYMLINKS = 40
MAX_NAME_BYTES = 255


@dataclass(frozen=True)
class Resolved:
    """A resolved path: canonical virtual path plus the real host path."""

    virtual: str
    real: str


def validate_name(name: object, field: str = "name") -> str:
    """Validate a single file name (no directory separators)."""
    if not isinstance(name, str) or name == "":
        raise bad_request(f"'{field}' must be a non-empty file name", code="INVALID_NAME")
    if "\x00" in name:
        raise bad_request("File names cannot contain NUL bytes", code="INVALID_NAME")
    if "/" in name:
        raise bad_request("File names cannot contain '/'", code="INVALID_NAME")
    if name in (".", ".."):
        raise bad_request("'.' and '..' are not valid file names", code="INVALID_NAME")
    if len(os.fsencode(name)) > MAX_NAME_BYTES:
        raise bad_request("File name is too long (max 255 bytes)", code="NAME_TOO_LONG")
    return name


class PathResolver:
    """Maps virtual paths to real paths under a fixed root, safely."""

    def __init__(self, root: str) -> None:
        real_root = os.path.realpath(root)
        if not os.path.isdir(real_root):
            raise ValueError(f"Root directory does not exist or is not a directory: {root}")
        self.root = real_root
        self.host_root = real_root == "/"

    # ------------------------------------------------------------------ basics
    @staticmethod
    def normalize(vpath: object) -> str:
        """Lexically normalise a virtual path; '..' can never climb above '/'."""
        if not isinstance(vpath, str) or vpath == "":
            raise bad_request("A path is required", code="INVALID_PATH")
        if "\x00" in vpath:
            raise bad_request("Paths cannot contain NUL bytes", code="INVALID_PATH")
        if not vpath.startswith("/"):
            raise bad_request("Paths must be absolute (start with '/')", path=vpath,
                              code="INVALID_PATH")
        norm = posixpath.normpath(vpath)
        if norm.startswith("//"):
            norm = "/" + norm.lstrip("/")
        return norm

    def real_of(self, vcanon: str) -> str:
        """Real path for an already-canonical virtual path (no resolution)."""
        if self.host_root:
            return vcanon
        if vcanon == "/":
            return self.root
        return self.root + vcanon

    def virtual_of(self, real: str) -> str:
        """Inverse of real_of for paths inside the root."""
        if self.host_root:
            return real
        if real == self.root:
            return "/"
        if real.startswith(self.root + "/"):
            return real[len(self.root):]
        raise BridgeError(403, "OUTSIDE_ROOT", "Path is outside the configured root")

    def _check_inside(self, real: str, vpath: str) -> None:
        if self.host_root:
            return
        try:
            common = os.path.commonpath([self.root, real])
        except ValueError:
            common = ""
        if common != self.root:
            raise BridgeError(403, "OUTSIDE_ROOT", "Path is outside the configured root",
                              path=vpath)

    def _link_target_parts(self, target: str) -> tuple[bool, list[str]]:
        """Return (is_absolute, components) for a symlink target, chroot-style."""
        if target.startswith("/"):
            # Links created by proot's link2symlink (and some tools run from the
            # host) contain absolute *host* paths that point inside the rootfs.
            if not self.host_root and (target == self.root or target.startswith(self.root + "/")):
                target = target[len(self.root):] or "/"
            return True, [c for c in target.split("/") if c]
        return False, [c for c in target.split("/") if c]

    # -------------------------------------------------------------- resolution
    def resolve(self, vpath: object, follow_final: bool = True) -> Resolved:
        """Resolve a virtual path.

        Intermediate symlinks are always followed (chroot-style).  The final
        component is followed only when ``follow_final`` is True.  Missing
        components are kept lexically so the result can be used for creation.
        """
        norm = self.normalize(vpath)

        if self.host_root:
            # Inside proot the host root *is* the Ubuntu root; the kernel (and
            # PRoot) semantics are exactly what we want.
            if follow_final:
                real = os.path.realpath(norm)
            else:
                parent, name = posixpath.split(norm)
                real = posixpath.join(os.path.realpath(parent), name) if name else "/"
            return Resolved(self.normalize(real), real)

        pending = [c for c in norm.split("/") if c]
        resolved: list[str] = []
        links = 0
        while pending:
            comp = pending.pop(0)
            if comp == ".":
                continue
            if comp == "..":
                if resolved:
                    resolved.pop()
                continue
            candidate = resolved + [comp]
            is_last = not pending
            if is_last and not follow_final:
                resolved = candidate
                break
            real = self.real_of("/" + "/".join(candidate))
            try:
                st = os.lstat(real)
            except OSError:
                # Does not exist (or cannot be inspected): keep the rest lexically.
                resolved = candidate
                for rest in pending:
                    if rest == "..":
                        if resolved:
                            resolved.pop()
                    elif rest != ".":
                        resolved.append(rest)
                pending = []
                break
            if stat.S_ISLNK(st.st_mode):
                links += 1
                if links > MAX_SYMLINKS:
                    raise BridgeError(400, "SYMLINK_LOOP", "Too many levels of symbolic links",
                                      path=norm, details={"errno": errno.ELOOP})
                try:
                    target = os.readlink(real)
                except OSError:
                    resolved = candidate
                    continue
                absolute, parts = self._link_target_parts(target)
                if absolute:
                    resolved = []
                pending = parts + pending
                continue
            resolved = candidate

        vcanon = "/" + "/".join(resolved)
        real = self.real_of(vcanon)
        self._check_inside(real, norm)
        return Resolved(vcanon, real)

    def lresolve(self, vpath: object) -> Resolved:
        """Resolve without following the final component (acts on links themselves)."""
        return self.resolve(vpath, follow_final=False)

    def child(self, parent: Resolved, name: str) -> Resolved:
        """Child entry of an already-resolved directory (final component not followed)."""
        vchild = parent.virtual.rstrip("/") + "/" + name
        real = parent.real.rstrip("/") + "/" + name if parent.real != "/" else "/" + name
        return Resolved(vchild, real)
