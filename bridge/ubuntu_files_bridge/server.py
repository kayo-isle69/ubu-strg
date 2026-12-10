"""HTTP server and request routing."""

from __future__ import annotations

import hmac
import json
import logging
import mimetypes
import os
import platform
import re
import socket
import threading
import time
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Callable, Iterator
from urllib.parse import parse_qs, quote, urlsplit

from . import API_VERSION, NAME, __version__, fsops
from .config import Config
from .errors import BridgeError, bad_request, from_os_error
from .jobs import JobManager
from .paths import PathResolver

log = logging.getLogger("ubuntu_files_bridge.http")
access_log = logging.getLogger("ubuntu_files_bridge.access")

MAX_JSON_BODY = 1024 * 1024
DOWNLOAD_CHUNK = 256 * 1024
UPLOAD_CHUNK = 1024 * 1024
API_PREFIX = "/api/v1"
LOCAL_HOSTS = {"127.0.0.1", "localhost", "::1", "[::1]"}


def _os_release() -> str | None:
    try:
        with open("/etc/os-release", encoding="utf-8") as fh:
            for line in fh:
                if line.startswith("PRETTY_NAME="):
                    return line.split("=", 1)[1].strip().strip('"')
    except OSError:
        pass
    return None


class BridgeHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 64

    def __init__(self, config: Config, token: str) -> None:
        self.config = config
        self.token = token
        self.resolver = PathResolver(config.root)
        self.list_cache = fsops.ListingCache(ttl=config.list_cache_ttl_s)
        self.jobs = JobManager(self.resolver, on_change=self.list_cache.clear)
        self.started = time.time()
        self.allowed_hosts = LOCAL_HOSTS | {h.lower() for h in config.allowed_hosts}
        self.address_family = socket.AF_INET6 if ":" in config.host else socket.AF_INET
        self.mode = "proot" if os.environ.get("container") == "proot-distro" or \
            self.resolver.host_root else "rootfs"
        super().__init__((config.host, config.port), BridgeRequestHandler)


Handler = Callable[["BridgeRequestHandler"], None]


class BridgeRequestHandler(BaseHTTPRequestHandler):
    server: BridgeHTTPServer
    protocol_version = "HTTP/1.1"
    server_version = f"{NAME}/{__version__}"
    sys_version = ""
    timeout = 120

    # ----------------------------------------------------------- plumbing
    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
        log.debug("%s - %s", self.address_string(), format % args)

    def log_request(self, code: int | str = "-", size: int | str = "-") -> None:
        pass  # replaced by our own access log in _dispatch

    def do_GET(self) -> None:
        self._dispatch("GET")

    def do_POST(self) -> None:
        self._dispatch("POST")

    def do_PUT(self) -> None:
        self._dispatch("PUT")

    def do_DELETE(self) -> None:
        self._dispatch("DELETE")

    def do_HEAD(self) -> None:
        self._dispatch("HEAD")

    def do_OPTIONS(self) -> None:
        self._dispatch("OPTIONS")

    def _dispatch(self, method: str) -> None:
        start = time.monotonic()
        self._status = 0
        te = self.headers.get("Transfer-Encoding", "").lower()
        has_body = "chunked" in te or self.headers.get("Content-Length", "0").strip() not in ("", "0")
        self._body_consumed = not has_body
        url = urlsplit(self.path)
        self.query = parse_qs(url.query, keep_blank_values=True, errors="surrogateescape")
        route = url.path.rstrip("/") or "/"
        try:
            self._check_host()
            self._check_auth()
            handler = self._route(method, route)
            handler(self)
        except BridgeError as exc:
            self._send_error(exc)
        except OSError as exc:
            if isinstance(exc, (BrokenPipeError, ConnectionResetError)):
                self.close_connection = True
            else:
                self._send_error(from_os_error(exc))
        except Exception:  # pragma: no cover - defensive
            log.exception("Unhandled error for %s %s", method, route)
            self._send_error(BridgeError(500, "INTERNAL", "Internal bridge error (see bridge log)"))
        finally:
            if not self._body_consumed:
                self.close_connection = True
            elapsed = (time.monotonic() - start) * 1000
            access_log.info("%s %s -> %s (%.0f ms)", method, route, self._status, elapsed)

    def _route(self, method: str, route: str) -> Handler:
        if not route.startswith(API_PREFIX):
            raise BridgeError(404, "NO_SUCH_ENDPOINT", "Unknown endpoint")
        sub = route[len(API_PREFIX):] or "/"
        m = re.fullmatch(r"/jobs/([0-9a-f]{16})", sub)
        if m:
            self.job_id = m.group(1)
            sub = "/jobs/{id}"
        table = ROUTES.get(sub)
        if not table:
            raise BridgeError(404, "NO_SUCH_ENDPOINT", "Unknown endpoint")
        handler = table.get(method)
        if not handler:
            raise BridgeError(405, "METHOD_NOT_ALLOWED", f"{method} is not allowed here",
                              details={"allowed": sorted(table)})
        return handler

    # ----------------------------------------------------------- security
    def _check_host(self) -> None:
        host = self.headers.get("Host")
        if host is None:
            return
        host = host.strip().lower()
        if host.startswith("["):
            name = host.split("]", 1)[0] + "]"
        else:
            name = host.rsplit(":", 1)[0] if host.count(":") == 1 else host
        if name not in self.server.allowed_hosts:
            raise BridgeError(403, "HOST_NOT_ALLOWED",
                              "Requests must be addressed to localhost/127.0.0.1")

    def _check_auth(self) -> None:
        header = self.headers.get("Authorization", "")
        scheme, _, given = header.partition(" ")
        ok = scheme.lower() == "bearer" and hmac.compare_digest(
            given.strip().encode("utf-8", "surrogateescape"), self.server.token.encode()
        )
        if not ok:
            time.sleep(0.25)  # slow down guessing
            raise BridgeError(401, "UNAUTHORIZED",
                              "Missing or invalid token. Check the token in the app settings.")

    # ----------------------------------------------------------- params
    def q_str(self, name: str, default: str | None = None, required: bool = False) -> str:
        values = self.query.get(name)
        if not values:
            if required:
                raise bad_request(f"Missing required parameter '{name}'")
            return default if default is not None else ""
        return values[0]

    def q_int(self, name: str, default: int, lo: int = 0, hi: int = 2**62) -> int:
        raw = self.q_str(name)
        if raw == "":
            return default
        try:
            value = int(raw)
        except ValueError as exc:
            raise bad_request(f"Parameter '{name}' must be an integer") from exc
        if not lo <= value <= hi:
            raise bad_request(f"Parameter '{name}' must be between {lo} and {hi}")
        return value

    def q_bool(self, name: str, default: bool) -> bool:
        raw = self.q_str(name).lower()
        if raw == "":
            return default
        if raw in ("1", "true", "yes", "on"):
            return True
        if raw in ("0", "false", "no", "off"):
            return False
        raise bad_request(f"Parameter '{name}' must be a boolean")

    def read_json(self) -> dict[str, Any]:
        length_raw = self.headers.get("Content-Length")
        if not length_raw:
            raise BridgeError(411, "LENGTH_REQUIRED", "Content-Length header is required")
        try:
            length = int(length_raw)
        except ValueError as exc:
            raise bad_request("Invalid Content-Length") from exc
        if length > MAX_JSON_BODY:
            raise BridgeError(413, "TOO_LARGE", "Request body is too large")
        raw = self.rfile.read(length)
        self._body_consumed = True
        try:
            data = json.loads(raw.decode("utf-8", "surrogateescape") or "{}")
        except (json.JSONDecodeError, UnicodeDecodeError) as exc:
            raise bad_request("Request body must be valid JSON") from exc
        if not isinstance(data, dict):
            raise bad_request("Request body must be a JSON object")
        return data

    def body_chunks(self) -> tuple[Iterator[bytes], int | None]:
        """Stream the request body (Content-Length or chunked encoding)."""
        te = self.headers.get("Transfer-Encoding", "").lower()
        limit = self.server.config.max_upload_bytes
        if "chunked" in te:
            return self._chunked_reader(limit), None
        length_raw = self.headers.get("Content-Length")
        if length_raw is None:
            raise BridgeError(411, "LENGTH_REQUIRED", "Content-Length header is required")
        try:
            length = int(length_raw)
        except ValueError as exc:
            raise bad_request("Invalid Content-Length") from exc
        if length < 0:
            raise bad_request("Invalid Content-Length")
        if limit and length > limit:
            raise BridgeError(413, "TOO_LARGE", f"Upload exceeds the limit of {limit} bytes")

        def reader() -> Iterator[bytes]:
            remaining = length
            while remaining > 0:
                chunk = self.rfile.read(min(UPLOAD_CHUNK, remaining))
                if not chunk:
                    raise BridgeError(400, "INCOMPLETE_UPLOAD", "Upload was interrupted")
                remaining -= len(chunk)
                yield chunk
            self._body_consumed = True

        if length == 0:
            self._body_consumed = True
        return reader(), length

    def _chunked_reader(self, limit: int) -> Iterator[bytes]:
        total = 0
        while True:
            line = self.rfile.readline(1024)
            if not line:
                raise BridgeError(400, "INCOMPLETE_UPLOAD", "Upload was interrupted")
            try:
                size = int(line.split(b";", 1)[0].strip(), 16)
            except ValueError as exc:
                raise bad_request("Malformed chunked encoding") from exc
            if size == 0:
                while self.rfile.readline(1024) not in (b"\r\n", b"\n", b""):
                    pass
                self._body_consumed = True
                return
            total += size
            if limit and total > limit:
                raise BridgeError(413, "TOO_LARGE", f"Upload exceeds the limit of {limit} bytes")
            remaining = size
            while remaining > 0:
                chunk = self.rfile.read(min(UPLOAD_CHUNK, remaining))
                if not chunk:
                    raise BridgeError(400, "INCOMPLETE_UPLOAD", "Upload was interrupted")
                remaining -= len(chunk)
                yield chunk
            self.rfile.readline(16)

    # ----------------------------------------------------------- responses
    def send_json(self, data: Any, status: int = 200) -> None:
        body = json.dumps(data, ensure_ascii=True, separators=(",", ":")).encode("ascii")
        self._status = status
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _send_error(self, exc: BridgeError) -> None:
        if exc.status >= 500:
            log.error("%s %s failed: %s (%s)", self.command, self.path.split("?")[0], exc.message,
                      exc.code)
        else:
            log.info("%s %s rejected: %s (%s)", self.command, self.path.split("?")[0], exc.code,
                     exc.path or "")
        try:
            self._status = exc.status
            body = json.dumps(exc.to_json(), ensure_ascii=True).encode("ascii")
            self.send_response(exc.status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            if exc.status == 401:
                self.send_header("WWW-Authenticate", 'Bearer realm="ubuntu-files"')
            if not self._body_consumed:
                self.send_header("Connection", "close")
                self.close_connection = True
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)
        except OSError:
            self.close_connection = True


# =============================================================== handlers
def h_health(h: BridgeRequestHandler) -> None:
    h.send_json({"ok": True, "name": NAME, "version": __version__, "api_version": API_VERSION})


def h_info(h: BridgeRequestHandler) -> None:
    srv = h.server
    try:
        storage = fsops.storage_info(srv.resolver, "/")
    except BridgeError:
        storage = None
    h.send_json({
        "name": NAME,
        "version": __version__,
        "api_version": API_VERSION,
        "mode": srv.mode,
        "root": srv.config.root,
        "os": _os_release(),
        "hostname": platform.node(),
        "user": fsops._user_name(os.getuid()),
        "uid": os.getuid(),
        "home": os.path.expanduser("~"),
        "python": platform.python_version(),
        "started": srv.started,
        "time": time.time(),
        "storage": storage,
        "limits": {
            "max_read_bytes": srv.config.max_read_bytes,
            "max_upload_bytes": srv.config.max_upload_bytes,
            "search_max_results": srv.config.search_max_results,
        },
    })


def h_list(h: BridgeRequestHandler) -> None:
    data = fsops.list_dir(
        h.server.resolver, h.server.list_cache, h.q_str("path", "/"),
        sort=h.q_str("sort", "name"), order=h.q_str("order", "asc"),
        hidden=h.q_bool("hidden", True), dirs_first=h.q_bool("dirs_first", True),
        offset=h.q_int("offset", 0), limit=h.q_int("limit", 500, 1, 5000),
        filter_text=h.q_str("filter", ""),
    )
    h.send_json(data)


def h_stat(h: BridgeRequestHandler) -> None:
    h.send_json(fsops.stat_path(h.server.resolver, h.q_str("path", required=True)))


def h_read(h: BridgeRequestHandler) -> None:
    cfg = h.server.config
    h.send_json(fsops.read_range(
        h.server.resolver, h.q_str("path", required=True),
        offset=h.q_int("offset", 0), length=h.q_int("length", 64 * 1024, 0, cfg.max_read_bytes),
        max_bytes=cfg.max_read_bytes, align_lines=h.q_bool("align_lines", False),
        fmt=h.q_str("format", "text"),
    ))


def _parse_range(header: str, size: int) -> tuple[int, int] | None:
    m = re.fullmatch(r"bytes=(\d*)-(\d*)", header.strip())
    if not m or (m.group(1) == "" and m.group(2) == ""):
        raise BridgeError(416, "RANGE_NOT_SATISFIABLE", "Invalid Range header")
    if m.group(1) == "":
        suffix = int(m.group(2))
        if suffix == 0:
            raise BridgeError(416, "RANGE_NOT_SATISFIABLE", "Invalid Range header")
        start, end = max(0, size - suffix), size - 1
    else:
        start = int(m.group(1))
        end = int(m.group(2)) if m.group(2) else size - 1
        end = min(end, size - 1)
    if start >= size or start > end:
        raise BridgeError(416, "RANGE_NOT_SATISFIABLE", "Requested range is outside the file",
                          details={"size": size})
    return start, end


def h_download(h: BridgeRequestHandler) -> None:
    res, st = fsops.open_for_download(h.server.resolver, h.q_str("path", required=True))
    size = st.st_size
    rng = h.headers.get("Range")
    start, end = (0, size - 1)
    status = 200
    if rng and size > 0:
        start, end = _parse_range(rng, size)
        status = 206
    length = max(0, end - start + 1) if size > 0 else 0
    name = res.virtual.rsplit("/", 1)[-1]
    ctype = mimetypes.guess_type(name)[0] or "application/octet-stream"
    ascii_name = name.encode("ascii", "replace").decode().replace('"', "_").replace("?", "_")
    encoded = quote(name.encode("utf-8", "surrogateescape"), safe="")
    try:
        fh = open(res.real, "rb")
    except OSError as exc:
        raise from_os_error(exc, res.virtual) from exc
    with fh:
        fh.seek(start)
        h._status = status
        h.send_response(status)
        h.send_header("Content-Type", ctype)
        h.send_header("Content-Length", str(length))
        h.send_header("Accept-Ranges", "bytes")
        h.send_header("Content-Disposition",
                      f"attachment; filename=\"{ascii_name}\"; filename*=UTF-8''{encoded}")
        h.send_header("Last-Modified", h.date_time_string(int(st.st_mtime)))
        h.send_header("X-File-Mtime-Ns", str(st.st_mtime_ns))
        h.send_header("Cache-Control", "no-store")
        if status == 206:
            h.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        h.end_headers()
        if h.command == "HEAD":
            return
        remaining = length
        while remaining > 0:
            chunk = fh.read(min(DOWNLOAD_CHUNK, remaining))
            if not chunk:
                h.close_connection = True  # file shrank while sending
                break
            h.wfile.write(chunk)
            remaining -= len(chunk)


def h_upload(h: BridgeRequestHandler) -> None:
    vpath = h.q_str("path", required=True)
    expected = h.q_str("expected_mtime_ns") or None
    if expected is not None and not expected.isdigit():
        raise bad_request("expected_mtime_ns must be an integer string")
    on_conflict = h.q_str("on_conflict", "fail")
    chunks, length = h.body_chunks()
    entry = fsops.write_stream(h.server.resolver, vpath, chunks, on_conflict=on_conflict,
                               expected_mtime_ns=expected, expected_length=length)
    h.server.list_cache.clear()
    h.send_json(entry, 200 if expected else 201)


def h_mkdir(h: BridgeRequestHandler) -> None:
    body = h.read_json()
    entry = fsops.make_dir(
        h.server.resolver,
        body.get("path"),
        bool(body.get("parents", False)),
        exist_ok=bool(body.get("exist_ok", False)),
    )
    h.server.list_cache.clear()
    h.send_json(entry, 201)


def h_touch(h: BridgeRequestHandler) -> None:
    body = h.read_json()
    entry = fsops.touch(h.server.resolver, body.get("path"))
    h.server.list_cache.clear()
    h.send_json(entry, 201)


def h_rename(h: BridgeRequestHandler) -> None:
    body = h.read_json()
    entry = fsops.rename(h.server.resolver, body.get("path"), body.get("new_name"))
    h.server.list_cache.clear()
    h.send_json(entry)


def _job_response(h: BridgeRequestHandler, job: Any, body: dict[str, Any]) -> None:
    wait_ms = body.get("wait_ms", 1500)
    if not isinstance(wait_ms, int) or not 0 <= wait_ms <= 10_000:
        raise bad_request("wait_ms must be an integer between 0 and 10000")
    h.server.jobs.wait(job, wait_ms / 1000)
    h.send_json({"job": job.to_json()}, 202)


def h_copy(h: BridgeRequestHandler) -> None:
    body = h.read_json()
    job = h.server.jobs.start_copy(body.get("sources"), body.get("destination"),
                                   body.get("on_conflict", "fail"))
    _job_response(h, job, body)


def h_move(h: BridgeRequestHandler) -> None:
    body = h.read_json()
    job = h.server.jobs.start_move(body.get("sources"), body.get("destination"),
                                   body.get("on_conflict", "fail"))
    _job_response(h, job, body)


def h_delete(h: BridgeRequestHandler) -> None:
    body = h.read_json()
    if body.get("confirm") is not True:
        raise BridgeError(400, "CONFIRMATION_REQUIRED",
                          "Deleting requires explicit confirmation (\"confirm\": true)")
    job = h.server.jobs.start_delete(body.get("paths"))
    _job_response(h, job, body)


def h_jobs(h: BridgeRequestHandler) -> None:
    h.send_json({"jobs": h.server.jobs.list()})


def h_job_get(h: BridgeRequestHandler) -> None:
    job = h.server.jobs.get(h.job_id)
    wait_ms = h.q_int("wait_ms", 0, 0, 10_000)
    h.server.jobs.wait(job, wait_ms / 1000)
    h.send_json({"job": job.to_json()})


def h_job_cancel(h: BridgeRequestHandler) -> None:
    job = h.server.jobs.cancel(h.job_id)
    h.send_json({"job": job.to_json()})


def h_search(h: BridgeRequestHandler) -> None:
    cfg = h.server.config
    h.send_json(fsops.search(
        h.server.resolver, h.q_str("path", "/"), h.q_str("q", required=True),
        hidden=h.q_bool("hidden", True), include_system=h.q_bool("include_system", False),
        max_results=h.q_int("max_results", 200, 1, cfg.search_max_results),
        timeout_s=min(float(h.q_int("timeout_s", int(cfg.search_timeout_s), 1, 120)),
                      120.0),
    ))


def h_grep(h: BridgeRequestHandler) -> None:
    h.send_json(fsops.grep_file(
        h.server.resolver, h.q_str("path", required=True), h.q_str("q", required=True),
        case_sensitive=h.q_bool("case", False),
        max_results=h.q_int("max_results", 500, 1, 5000),
    ))


def h_dirsize(h: BridgeRequestHandler) -> None:
    h.send_json(fsops.dir_size(h.server.resolver, h.q_str("path", required=True),
                               timeout_s=float(h.q_int("timeout_s", 10, 1, 60))))


def h_storage(h: BridgeRequestHandler) -> None:
    h.send_json(fsops.storage_info(h.server.resolver, h.q_str("path", "/")))


def h_walk(h: BridgeRequestHandler) -> None:
    h.send_json(fsops.walk_tree(
        h.server.resolver,
        h.q_str("path", required=True),
        max_entries=h.q_int("max_entries", 50_000, 1, 200_000),
        timeout_s=float(h.q_int("timeout_s", 30, 1, 120)),
    ))


ROUTES: dict[str, dict[str, Handler]] = {
    "/health": {"GET": h_health},
    "/info": {"GET": h_info},
    "/list": {"GET": h_list},
    "/stat": {"GET": h_stat},
    "/read": {"GET": h_read},
    "/download": {"GET": h_download, "HEAD": h_download},
    "/file": {"PUT": h_upload},
    "/mkdir": {"POST": h_mkdir},
    "/touch": {"POST": h_touch},
    "/rename": {"POST": h_rename},
    "/copy": {"POST": h_copy},
    "/move": {"POST": h_move},
    "/delete": {"POST": h_delete},
    "/jobs": {"GET": h_jobs},
    "/jobs/{id}": {"GET": h_job_get, "DELETE": h_job_cancel},
    "/search": {"GET": h_search},
    "/grep": {"GET": h_grep},
    "/dirsize": {"GET": h_dirsize},
    "/storage": {"GET": h_storage},
    "/walk": {"GET": h_walk},
}


def serve_in_thread(server: BridgeHTTPServer) -> threading.Thread:
    thread = threading.Thread(target=server.serve_forever, name="bridge-http", daemon=True)
    thread.start()
    return thread
