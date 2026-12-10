#!/data/data/com.termux/files/usr/bin/sh
# Termux:Boot script template for Ubuntu Files Bridge.
#
# Copy this file to ~/.termux/boot/start-ubuntu-files-bridge.sh and chmod +x it.
# Adjust BRIDGE_DIR_IN_UBUNTU to match where you placed the `bridge/` folder
# inside your Ubuntu proot-distro installation.

# Keep CPU awake so Android does not suspend the localhost bridge immediately.
if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock
fi

BRIDGE_DIR_IN_UBUNTU="/root/ubu-strg/bridge"
DISTRO="ubuntu"

nohup proot-distro login "${DISTRO}" -- bash -lc \
  "exec '${BRIDGE_DIR_IN_UBUNTU}/scripts/start-bridge-proot.sh'" \
  >/dev/null 2>&1 &
