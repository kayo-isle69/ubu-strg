"""Logging configuration: rotating log file plus stderr."""

from __future__ import annotations

import logging
import logging.handlers
import os
import sys


def setup_logging(log_file: str | None, level: str = "INFO") -> None:
    root = logging.getLogger("ubuntu_files_bridge")
    root.setLevel(level.upper())
    root.handlers.clear()
    fmt = logging.Formatter("%(asctime)s %(levelname)-7s %(name)s: %(message)s")

    stream = logging.StreamHandler(sys.stderr)
    stream.setFormatter(fmt)
    root.addHandler(stream)

    if log_file:
        try:
            os.makedirs(os.path.dirname(log_file) or ".", mode=0o700, exist_ok=True)
            handler = logging.handlers.RotatingFileHandler(
                log_file, maxBytes=1024 * 1024, backupCount=3, encoding="utf-8"
            )
            handler.setFormatter(fmt)
            root.addHandler(handler)
        except OSError as exc:
            root.warning("Cannot open log file %s: %s (logging to stderr only)", log_file, exc)
    root.propagate = False
