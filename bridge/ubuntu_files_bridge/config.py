"""Configuration loading, validation and token management."""

from __future__ import annotations

import ipaddress
import json
import logging
import os
import secrets
import stat
from dataclasses import asdict, dataclass, field
from typing import Any

log = logging.getLogger("ubuntu_files_bridge.config")

DEFAULT_PORT = 8765
TOKEN_MIN_LENGTH = 32


def default_config_dir() -> str:
    env = os.environ.get("UBUNTU_FILES_BRIDGE_HOME")
    if env:
        return env
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.join(os.path.expanduser("~"), ".config")
    return os.path.join(base, "ubuntu-files-bridge")


def default_log_file() -> str:
    base = os.environ.get("XDG_STATE_HOME") or os.path.join(os.path.expanduser("~"), ".local", "state")
    return os.path.join(base, "ubuntu-files-bridge", "bridge.log")


@dataclass
class Config:
    host: str = "127.0.0.1"
    port: int = DEFAULT_PORT
    root: str = "/"
    token_file: str = ""
    log_file: str = ""
    log_level: str = "INFO"
    allowed_hosts: list[str] = field(default_factory=list)
    max_upload_bytes: int = 0  # 0 = unlimited
    max_read_bytes: int = 4 * 1024 * 1024
    search_max_results: int = 1000
    search_timeout_s: float = 20.0
    list_cache_ttl_s: float = 30.0

    def to_json(self) -> dict[str, Any]:
        return asdict(self)


class ConfigError(Exception):
    pass


def load_config(path: str | None, overrides: dict[str, Any]) -> Config:
    """Load JSON config (optional) and apply non-None CLI overrides."""
    cfg = Config()
    cfg_dir = default_config_dir()
    if path is None:
        candidate = os.path.join(cfg_dir, "config.json")
        path = candidate if os.path.exists(candidate) else None
    if path:
        try:
            with open(path, "r", encoding="utf-8") as fh:
                data = json.load(fh)
        except (OSError, json.JSONDecodeError) as exc:
            raise ConfigError(f"Cannot read config file {path}: {exc}") from exc
        if not isinstance(data, dict):
            raise ConfigError(f"Config file {path} must contain a JSON object")
        known = set(Config.__dataclass_fields__)
        for key, value in data.items():
            if key not in known:
                raise ConfigError(f"Unknown config key '{key}' in {path}")
            setattr(cfg, key, value)
    for key, value in overrides.items():
        if value is not None:
            setattr(cfg, key, value)
    if not cfg.token_file:
        cfg.token_file = os.path.join(cfg_dir, "token")
    if not cfg.log_file:
        cfg.log_file = default_log_file()
    validate(cfg)
    return cfg


def validate(cfg: Config) -> None:
    if cfg.host == "localhost":
        cfg.host = "127.0.0.1"
    try:
        addr = ipaddress.ip_address(cfg.host)
    except ValueError as exc:
        raise ConfigError(f"host must be a loopback IP address, got '{cfg.host}'") from exc
    if not addr.is_loopback:
        raise ConfigError(
            f"Refusing to bind to non-loopback address {cfg.host}. "
            "The bridge must only listen on 127.0.0.1 or ::1."
        )
    if not isinstance(cfg.port, int) or not (1024 <= cfg.port <= 65535):
        raise ConfigError("port must be an integer between 1024 and 65535")
    if not isinstance(cfg.root, str) or not cfg.root.startswith("/"):
        raise ConfigError("root must be an absolute path")
    if not os.path.isdir(cfg.root):
        raise ConfigError(f"root directory does not exist: {cfg.root}")
    if cfg.log_level.upper() not in ("DEBUG", "INFO", "WARNING", "ERROR"):
        raise ConfigError("log_level must be DEBUG, INFO, WARNING or ERROR")
    if not isinstance(cfg.allowed_hosts, list):
        raise ConfigError("allowed_hosts must be a list of host names")
    for name in ("max_upload_bytes", "max_read_bytes", "search_max_results"):
        if not isinstance(getattr(cfg, name), int) or getattr(cfg, name) < 0:
            raise ConfigError(f"{name} must be a non-negative integer")


# ------------------------------------------------------------------- tokens
def _write_token(path: str, token: str, replace: bool) -> None:
    os.makedirs(os.path.dirname(path) or ".", mode=0o700, exist_ok=True)
    tmp = path + ".tmp"
    if os.path.exists(tmp):
        os.unlink(tmp)
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as fh:
        fh.write(token + "\n")
    if replace:
        os.replace(tmp, path)
    else:
        try:
            os.link(tmp, path)
        except FileExistsError:
            os.unlink(tmp)
            raise
        except OSError:
            # Some environments (PRoot) emulate hard links poorly.
            if os.path.exists(path):
                os.unlink(tmp)
                raise FileExistsError(path)
            os.rename(tmp, path)
            return
        os.unlink(tmp)


def generate_token() -> str:
    return secrets.token_urlsafe(32)


def load_or_create_token(path: str) -> tuple[str, bool]:
    """Return (token, created)."""
    if os.path.exists(path):
        try:
            st = os.stat(path)
            if st.st_mode & (stat.S_IRWXG | stat.S_IRWXO):
                log.warning("Token file %s is readable by other users; fixing permissions", path)
                os.chmod(path, 0o600)
        except OSError:
            pass
        with open(path, "r", encoding="utf-8") as fh:
            token = fh.read().strip()
        if len(token) < TOKEN_MIN_LENGTH:
            raise ConfigError(
                f"Token in {path} is too short (min {TOKEN_MIN_LENGTH} characters). "
                "Run 'rotate-token' to generate a new one."
            )
        return token, False
    token = generate_token()
    try:
        _write_token(path, token, replace=False)
    except FileExistsError:
        return load_or_create_token(path)
    return token, True


def rotate_token(path: str) -> str:
    token = generate_token()
    _write_token(path, token, replace=True)
    return token
