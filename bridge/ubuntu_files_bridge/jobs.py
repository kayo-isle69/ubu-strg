"""Background jobs for long-running operations (copy, move, delete).

Jobs run in worker threads, report progress, collect per-file errors and can
be cancelled.  Finished jobs are kept for a while so clients can read the
final state.
"""

from __future__ import annotations

import errno
import logging
import os
import secrets
import shutil
import stat
import threading
import time
from typing import Any, Callable

from . import fsops
from .errors import BridgeError, bad_request, conflict, from_os_error, not_found
from .paths import PathResolver, Resolved, validate_name

log = logging.getLogger("ubuntu_files_bridge.jobs")

KEEP_FINISHED_S = 15 * 60
MAX_ERRORS = 200
CONFLICT_POLICIES = ("fail", "skip", "rename", "overwrite")


class JobCancelled(Exception):
    pass


class Job:
    def __init__(self, kind: str, description: str) -> None:
        self.id = secrets.token_hex(8)
        self.kind = kind
        self.description = description
        self.status = "queued"  # queued|running|completed|completed_with_errors|failed|cancelled
        self.phase = "queued"
        self.bytes_done = 0
        self.bytes_total = 0
        self.items_done = 0
        self.items_total = 0
        self.current: str | None = None
        self.errors: list[dict[str, Any]] = []
        self.result: dict[str, Any] = {}
        self.error: dict[str, Any] | None = None
        self.created = time.time()
        self.finished: float | None = None
        self._cancel = threading.Event()
        self._done = threading.Event()
        self._lock = threading.Lock()

    # progress helpers ----------------------------------------------------
    def check(self) -> None:
        if self._cancel.is_set():
            raise JobCancelled()

    def cancelled(self) -> bool:
        return self._cancel.is_set()

    def add_error(self, path: str, exc: Exception) -> None:
        with self._lock:
            if len(self.errors) >= MAX_ERRORS:
                return
            if isinstance(exc, BridgeError):
                err = exc
            elif isinstance(exc, OSError):
                err = from_os_error(exc, path)
            else:
                err = BridgeError(500, "INTERNAL", str(exc), path)
            self.errors.append({"path": path, "code": err.code, "message": err.message})

    def to_json(self) -> dict[str, Any]:
        with self._lock:
            return {
                "id": self.id,
                "kind": self.kind,
                "description": self.description,
                "status": self.status,
                "phase": self.phase,
                "progress": {
                    "bytes_done": self.bytes_done,
                    "bytes_total": self.bytes_total,
                    "items_done": self.items_done,
                    "items_total": self.items_total,
                    "current": self.current,
                },
                "errors": list(self.errors),
                "error": self.error,
                "result": dict(self.result),
                "created": self.created,
                "finished": self.finished,
            }


class JobManager:
    def __init__(self, resolver: PathResolver, on_change: Callable[[], None] | None = None) -> None:
        self.resolver = resolver
        self.on_change = on_change or (lambda: None)
        self._jobs: dict[str, Job] = {}
        self._lock = threading.Lock()

    # registry --------------------------------------------------------------
    def get(self, job_id: str) -> Job:
        self._gc()
        with self._lock:
            job = self._jobs.get(job_id)
        if not job:
            raise BridgeError(404, "JOB_NOT_FOUND", "No such job (it may have expired)")
        return job

    def list(self) -> list[dict[str, Any]]:
        self._gc()
        with self._lock:
            jobs = list(self._jobs.values())
        return [j.to_json() for j in sorted(jobs, key=lambda j: j.created, reverse=True)]

    def cancel(self, job_id: str) -> Job:
        job = self.get(job_id)
        job._cancel.set()
        return job

    def wait(self, job: Job, timeout_s: float) -> None:
        if timeout_s > 0:
            job._done.wait(timeout_s)

    def _gc(self) -> None:
        now = time.time()
        with self._lock:
            for jid in [j.id for j in self._jobs.values()
                        if j.finished and now - j.finished > KEEP_FINISHED_S]:
                self._jobs.pop(jid, None)

    def _start(self, job: Job, fn: Callable[[Job], None]) -> Job:
        with self._lock:
            self._jobs[job.id] = job

        def runner() -> None:
            job.status = job.phase = "running"
            log.info("job %s started: %s", job.id, job.description)
            try:
                fn(job)
                job.status = "completed_with_errors" if job.errors else "completed"
            except JobCancelled:
                job.status = "cancelled"
            except BridgeError as exc:
                job.status = "failed"
                job.error = exc.to_json()["error"]
            except OSError as exc:
                job.status = "failed"
                job.error = from_os_error(exc).to_json()["error"]
            except Exception as exc:  # pragma: no cover - defensive
                log.exception("job %s crashed", job.id)
                job.status = "failed"
                job.error = {"code": "INTERNAL", "message": str(exc)}
            finally:
                job.phase = "done"
                job.current = None
                job.finished = time.time()
                job._done.set()
                self.on_change()
                log.info("job %s finished: %s (%d errors)", job.id, job.status, len(job.errors))

        threading.Thread(target=runner, name=f"job-{job.id}", daemon=True).start()
        return job

    # planning --------------------------------------------------------------
    def _plan_transfer(self, sources: list[str], destination: str, on_conflict: str,
                       move: bool) -> tuple[Resolved, list[tuple[Resolved, str]]]:
        if on_conflict not in CONFLICT_POLICIES:
            raise bad_request(f"on_conflict must be one of {', '.join(CONFLICT_POLICIES)}")
        if not isinstance(sources, list) or not sources:
            raise bad_request("'sources' must be a non-empty list of paths")
        dest_dir = fsops._require_dir(self.resolver, destination)
        plan: list[tuple[Resolved, str]] = []
        conflicts: list[str] = []
        for vsrc in sources:
            src = self.resolver.lresolve(vsrc)
            if src.virtual == "/":
                raise bad_request("The root folder cannot be copied or moved")
            if not os.path.lexists(src.real):
                raise not_found(src.virtual)
            name = validate_name(src.virtual.rsplit("/", 1)[-1])
            if os.path.isdir(src.real) and not os.path.islink(src.real):
                if dest_dir.real == src.real or dest_dir.real.startswith(src.real.rstrip("/") + "/"):
                    raise BridgeError(400, "INVALID_DESTINATION",
                                      "A folder cannot be copied or moved into itself",
                                      path=src.virtual)
            dest_real = os.path.join(dest_dir.real, name)
            if os.path.lexists(dest_real):
                if dest_real == src.real and move:
                    continue  # moving into the same folder is a no-op
                if dest_real == src.real and on_conflict == "overwrite":
                    raise BridgeError(400, "INVALID_DESTINATION",
                                      "A file cannot overwrite itself", path=src.virtual)
                conflicts.append(name)
            plan.append((src, name))
        if conflicts and on_conflict == "fail":
            raise conflict("Some items already exist in the destination", dest_dir.virtual,
                           code="CONFLICT", details={"conflicts": conflicts})
        return dest_dir, plan

    def _resolve_target(self, job: Job, dest_dir: Resolved, name: str, on_conflict: str,
                        src_real: str) -> str | None:
        """Return the destination real path, or None to skip."""
        dest_real = os.path.join(dest_dir.real, name)
        if not os.path.lexists(dest_real):
            return dest_real
        if on_conflict == "skip":
            job.result["skipped"] = job.result.get("skipped", 0) + 1
            return None
        if on_conflict == "rename" or dest_real == src_real:
            return os.path.join(dest_dir.real, fsops.unique_name(dest_dir.real, name))
        if on_conflict == "overwrite":
            try:
                fsops.remove_entry(dest_real)
            except OSError as exc:
                job.add_error(self._safe_virtual(dest_real), exc)
                return None
            return dest_real
        raise conflict("Destination already exists", self.resolver.virtual_of(dest_real))

    # copy ----------------------------------------------------------------
    def start_copy(self, sources: list[str], destination: str, on_conflict: str) -> Job:
        dest_dir, plan = self._plan_transfer(sources, destination, on_conflict, move=False)
        job = Job("copy", f"Copy {len(plan)} item(s) to {dest_dir.virtual}")

        def run(job: Job) -> None:
            job.phase = "counting"
            self._count(job, [src.real for src, _ in plan])
            job.phase = "copying"
            created = []
            for src, name in plan:
                job.check()
                target = self._resolve_target(job, dest_dir, name, on_conflict, src.real)
                if target is None:
                    continue
                self._copy_tree(job, src.real, target)
                created.append(self.resolver.virtual_of(target))
            job.result["created"] = created

        return self._start(job, run)

    def _count(self, job: Job, reals: list[str]) -> None:
        for real in reals:
            try:
                for _path, st in fsops.iter_tree(real):
                    job.check()
                    job.items_total += 1
                    if stat.S_ISREG(st.st_mode):
                        job.bytes_total += st.st_size
            except OSError:
                continue

    def _copy_tree(self, job: Job, src: str, dst: str) -> None:
        job.check()
        vsrc = self._safe_virtual(src)
        job.current = vsrc
        try:
            st = os.lstat(src)
            if stat.S_ISLNK(st.st_mode):
                os.symlink(os.readlink(src), dst)
            elif stat.S_ISDIR(st.st_mode):
                os.mkdir(dst, 0o700)
                try:
                    with os.scandir(src) as it:
                        names = [e.name for e in it]
                except OSError as exc:
                    job.add_error(vsrc, exc)
                    names = []
                for name in names:
                    self._copy_tree(job, os.path.join(src, name), os.path.join(dst, name))
                try:
                    shutil.copystat(src, dst, follow_symlinks=False)
                except OSError:
                    pass
            elif stat.S_ISREG(st.st_mode):
                self._copy_file(job, src, dst, st)
            else:
                job.add_error(vsrc, BridgeError(400, "SKIPPED_SPECIAL",
                                                "Special files (devices, sockets, FIFOs) are not copied"))
        except JobCancelled:
            raise
        except OSError as exc:
            job.add_error(vsrc, exc)
        job.items_done += 1

    def _copy_file(self, job: Job, src: str, dst: str, st: os.stat_result) -> None:
        ok = False
        try:
            with open(src, "rb") as fin:
                fd = os.open(dst, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, "wb") as fout:
                    while True:
                        job.check()
                        chunk = fin.read(fsops.CHUNK)
                        if not chunk:
                            break
                        fout.write(chunk)
                        job.bytes_done += len(chunk)
            try:
                shutil.copystat(src, dst)
            except OSError:
                os.chmod(dst, stat.S_IMODE(st.st_mode))
            ok = True
        finally:
            if not ok and os.path.lexists(dst):
                try:
                    os.unlink(dst)
                except OSError:
                    pass

    def _safe_virtual(self, real: str) -> str:
        try:
            return self.resolver.virtual_of(real)
        except BridgeError:
            return real

    # move ----------------------------------------------------------------
    def start_move(self, sources: list[str], destination: str, on_conflict: str) -> Job:
        dest_dir, plan = self._plan_transfer(sources, destination, on_conflict, move=True)
        job = Job("move", f"Move {len(plan)} item(s) to {dest_dir.virtual}")

        def run(job: Job) -> None:
            job.phase = "moving"
            job.items_total = len(plan)
            moved = []
            for src, name in plan:
                job.check()
                job.current = src.virtual
                target = self._resolve_target(job, dest_dir, name, on_conflict, src.real)
                if target is None:
                    job.items_done += 1
                    continue
                try:
                    os.rename(src.real, target)
                except OSError as exc:
                    if exc.errno != errno.EXDEV:  # different filesystem -> copy + delete
                        job.add_error(src.virtual, exc)
                        job.items_done += 1
                        continue
                    job.phase = "copying"
                    errors_before = len(job.errors)
                    self._count(job, [src.real])
                    self._copy_tree(job, src.real, target)
                    if len(job.errors) == errors_before:
                        job.phase = "removing source"
                        fsops.remove_entry(src.real, should_stop=job.cancelled,
                                           on_error=lambda p, e: job.add_error(self._safe_virtual(p), e))
                    else:
                        job.add_error(src.virtual, BridgeError(
                            500, "PARTIAL_MOVE", "Copy had errors; the source was kept"))
                    job.phase = "moving"
                moved.append(self.resolver.virtual_of(target))
                job.items_done += 1
            job.result["created"] = moved

        return self._start(job, run)

    # delete ----------------------------------------------------------------
    def start_delete(self, paths: list[str]) -> Job:
        if not isinstance(paths, list) or not paths:
            raise bad_request("'paths' must be a non-empty list of paths")
        targets: list[Resolved] = []
        for vpath in paths:
            res = self.resolver.lresolve(vpath)
            if res.virtual == "/":
                raise BridgeError(403, "FORBIDDEN", "The root folder cannot be deleted", path="/")
            if not os.path.lexists(res.real):
                raise not_found(res.virtual)
            targets.append(res)
        job = Job("delete", f"Delete {len(targets)} item(s)")

        def run(job: Job) -> None:
            job.phase = "counting"
            self._count(job, [t.real for t in targets])
            job.phase = "deleting"

            def progress(real: str, size: int) -> None:
                job.items_done += 1
                job.bytes_done += size
                job.current = self._safe_virtual(real)

            deleted = []
            for res in targets:
                job.check()
                try:
                    fsops.remove_entry(res.real, progress, job.cancelled,
                                       lambda p, e: job.add_error(self._safe_virtual(p), e))
                    if not os.path.lexists(res.real):
                        deleted.append(res.virtual)
                except OSError as exc:
                    job.add_error(res.virtual, exc)
            job.check()
            job.result["deleted"] = deleted

        return self._start(job, run)
