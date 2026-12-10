#!/data/data/com.termux/files/usr/bin/bash
# Runs Ubuntu Files Bridge directly in Termux Python pointing at the Ubuntu
# proot-distro rootfs (lower overhead than running inside proot).
# Note: PRoot-emulated permissions/ownership and virtual mounts (/proc, /sys)
# are only visible when running inside proot-distro; use start-bridge-proot.sh
# if you need the exact proot view.
set -euo pipefail

BRIDGE_DIR="${UBUNTU_FILES_BRIDGE_DIR:-$HOME/ubuntu-files-bridge}"
UBUNTU_ROOTFS="${UBUNTU_ROOTFS:-$PREFIX/var/lib/proot-distro/containers/ubuntu/rootfs}"
PORT="${UBUNTU_FILES_PORT:-8765}"
STATE_DIR="${XDG_STATE_HOME:-$HOME/.local/state}/ubuntu-files-bridge"
PID_FILE="${STATE_DIR}/bridge.pid"
OUT_LOG="${STATE_DIR}/supervisor.log"

mkdir -p "${STATE_DIR}"

if [ ! -d "${UBUNTU_ROOTFS}" ]; then
  echo "Ubuntu rootfs not found at: ${UBUNTU_ROOTFS}" >&2
  exit 1
fi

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

while true; do
  python3 -m ubuntu_files_bridge serve --host 127.0.0.1 --port "${PORT}" --root "${UBUNTU_ROOTFS}" "$@" >> "${OUT_LOG}" 2>&1 || true
  sleep 3
done
