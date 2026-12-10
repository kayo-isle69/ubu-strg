"""Error types and errno -> API error mapping."""

from __future__ import annotations

import errno
from typing import Any


class BridgeError(Exception):
    """An error that is reported to the client as a JSON error object."""

    def __init__(
        self,
        status: int,
        code: str,
        message: str,
        path: str | None = None,
        details: dict[str, Any] | None = None,
    ) -> None:
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message
        self.path = path
        self.details = details or {}

    def to_json(self) -> dict[str, Any]:
        err: dict[str, Any] = {"code": self.code, "message": self.message}
        if self.path is not None:
            err["path"] = self.path
        if self.details:
            err["details"] = self.details
        return {"error": err}


# errno -> (http status, code, human readable message)
_ERRNO_MAP: dict[int, tuple[int, str, str]] = {
    errno.ENOENT: (404, "NOT_FOUND", "No such file or directory"),
    errno.EACCES: (403, "PERMISSION_DENIED", "Permission denied"),
    errno.EPERM: (403, "PERMISSION_DENIED", "Operation not permitted"),
    errno.EEXIST: (409, "ALREADY_EXISTS", "A file or folder with that name already exists"),
    errno.ENOTEMPTY: (409, "NOT_EMPTY", "Directory is not empty"),
    errno.ENOTDIR: (400, "NOT_A_DIRECTORY", "Not a directory"),
    errno.EISDIR: (400, "IS_A_DIRECTORY", "Is a directory"),
    errno.ENOSPC: (507, "NO_SPACE", "No space left on device"),
    errno.EDQUOT: (507, "NO_SPACE", "Disk quota exceeded"),
    errno.EROFS: (403, "READ_ONLY_FS", "Read-only filesystem"),
    errno.ELOOP: (400, "SYMLINK_LOOP", "Too many levels of symbolic links"),
    errno.ENAMETOOLONG: (400, "NAME_TOO_LONG", "File name too long"),
    errno.EBUSY: (409, "BUSY", "Device or resource busy"),
    errno.ETXTBSY: (409, "BUSY", "Text file busy"),
    errno.EINVAL: (400, "INVALID_ARGUMENT", "Invalid argument"),
    errno.EXDEV: (409, "CROSS_DEVICE", "Cross-device operation not supported"),
    errno.EIO: (500, "IO_ERROR", "Input/output error"),
    errno.ENOSYS: (501, "NOT_SUPPORTED", "Operation not supported by the environment (PRoot)"),
    errno.EOPNOTSUPP: (501, "NOT_SUPPORTED", "Operation not supported"),
}


def from_os_error(exc: OSError, path: str | None = None) -> BridgeError:
    """Convert an OSError into a BridgeError with a readable message."""
    status, code, message = _ERRNO_MAP.get(
        exc.errno or 0, (500, "IO_ERROR", exc.strerror or str(exc))
    )
    return BridgeError(status, code, message, path=path, details={"errno": exc.errno})


def bad_request(message: str, path: str | None = None, code: str = "BAD_REQUEST") -> BridgeError:
    return BridgeError(400, code, message, path=path)


def not_found(path: str) -> BridgeError:
    return BridgeError(404, "NOT_FOUND", "No such file or directory", path=path)


def conflict(message: str, path: str | None = None, code: str = "ALREADY_EXISTS",
             details: dict[str, Any] | None = None) -> BridgeError:
    return BridgeError(409, code, message, path=path, details=details)
