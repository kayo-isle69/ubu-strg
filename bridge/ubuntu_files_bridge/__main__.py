"""Command line entry point: ``python3 -m ubuntu_files_bridge [command]``."""

from __future__ import annotations

import argparse
import json
import logging
import signal
import sys
import threading

from . import NAME, __version__
from .config import ConfigError, load_config, load_or_create_token, rotate_token
from .logging_setup import setup_logging

log = logging.getLogger("ubuntu_files_bridge")


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        prog="ubuntu_files_bridge",
        description="Localhost-only, token-authenticated HTTP file API for Ubuntu Files.",
    )
    p.add_argument("command", nargs="?", default="serve",
                   choices=["serve", "show-token", "rotate-token", "print-config", "version"],
                   help="what to do (default: serve)")
    p.add_argument("--config", help="path to config.json "
                   "(default: ~/.config/ubuntu-files-bridge/config.json if present)")
    p.add_argument("--host", help="loopback address to bind (127.0.0.1 or ::1)")
    p.add_argument("--port", type=int, help="TCP port (default 8765)")
    p.add_argument("--root", help="Ubuntu root directory to expose (default /)")
    p.add_argument("--token-file", dest="token_file", help="token file path")
    p.add_argument("--log-file", dest="log_file", help="log file path")
    p.add_argument("--log-level", dest="log_level", help="DEBUG, INFO, WARNING or ERROR")
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    if args.command == "version":
        print(f"{NAME} {__version__}")
        return 0
    overrides = {k: getattr(args, k) for k in
                 ("host", "port", "root", "token_file", "log_file", "log_level")}
    try:
        cfg = load_config(args.config, overrides)
    except ConfigError as exc:
        print(f"Configuration error: {exc}", file=sys.stderr)
        return 2

    if args.command == "print-config":
        print(json.dumps(cfg.to_json(), indent=2))
        return 0
    if args.command == "show-token":
        try:
            token, created = load_or_create_token(cfg.token_file)
        except (ConfigError, OSError) as exc:
            print(f"Error: {exc}", file=sys.stderr)
            return 2
        if created:
            print(f"(generated a new token in {cfg.token_file})", file=sys.stderr)
        print(token)
        return 0
    if args.command == "rotate-token":
        token = rotate_token(cfg.token_file)
        print(f"New token written to {cfg.token_file}. Update it in the app settings:",
              file=sys.stderr)
        print(token)
        return 0

    setup_logging(cfg.log_file, cfg.log_level)
    try:
        token, created = load_or_create_token(cfg.token_file)
    except (ConfigError, OSError) as exc:
        log.error("Cannot load token: %s", exc)
        return 2
    if created:
        log.info("Generated a new access token in %s", cfg.token_file)

    from .server import BridgeHTTPServer  # imported late so CLI commands stay fast

    try:
        server = BridgeHTTPServer(cfg, token)
    except OSError as exc:
        log.error("Cannot listen on %s:%s: %s", cfg.host, cfg.port, exc)
        return 1
    except ValueError as exc:
        log.error("%s", exc)
        return 2

    def shutdown(signum: int, _frame: object) -> None:
        log.info("Received signal %s, shutting down", signum)
        threading.Thread(target=server.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, shutdown)
    signal.signal(signal.SIGINT, shutdown)
    if hasattr(signal, "SIGHUP"):
        signal.signal(signal.SIGHUP, shutdown)

    log.info("%s %s listening on http://%s:%s (root=%s, mode=%s)", NAME, __version__,
             cfg.host, cfg.port, server.resolver.root, server.mode)
    log.info("Token file: %s  (show it with: python3 -m ubuntu_files_bridge show-token)",
             cfg.token_file)
    try:
        server.serve_forever(poll_interval=0.5)
    finally:
        server.server_close()
        log.info("Bridge stopped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
