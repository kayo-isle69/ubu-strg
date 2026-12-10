#!/usr/bin/env bash
# Supervised launcher for Ubuntu Files Bridge inside Ubuntu (proot-distro).
# Usage:
#   ./start-bridge-proot.sh [--port 8765] [--root /] [--config /path/to/config.json]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BRIDGE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
STATE_DIR="${XDG_STATE_HOME:-$HOME/.local/state}/ubuntu-files-bridge"
PID_FILE="${STATE_DIR}/bridge.pid"
OUT_LOG="${STATE_DIR}/supervisor.log"

mkdir -p "${STATE_DIR}"

if [ -f "${PID_FILE}" ]; then
  OLD_PID="$(cat "${PID_FILE}" 2>/dev/null || true)"
  if [ -n "${OLD_PID}" ] && kill -0 "${OLD_PID}" 2>/dev/null; then
    echo "ubuntu-files-bridge is already running (PID ${OLD_PID})."
    exit 0
  fi
fi

echo "$$" > "${PID_FILE}"
trap 'rm -f "${PID_FILE}"' EXIT INT TERM

export PYTHONPATH="${BRIDGE_DIR}${PYTHONPATH:+:$PYTHONPATH}"

echo "[$(date -Is)] Starting Ubuntu Files Bridge supervisor (PID $$)" >> "${OUT_LOG}"

while true; do
  python3 -m ubuntu_files_bridge serve "$@" >> "${OUT_LOG}" 2>&1 || true
  EXIT_CODE=$?
  echo "[$(date -Is)] Bridge exited (code ${EXIT_CODE}); restarting in 3s..." >> "${OUT_LOG}"
  sleep 3
done
