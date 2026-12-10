# Installation & Background Operation Guide

This guide explains how to configure the **Ubuntu Files Bridge** and optionally auto-start it on boot with **Termux:Boot**. (Nothing is installed automatically outside this project directory.)

---

## 1. Bridge Configuration (Optional)

By default, the bridge needs no config file:
- Host: `127.0.0.1`
- Port: `8765`
- Root: `/`
- Token file: `~/.config/ubuntu-files-bridge/token` (auto-created with `0600` permissions)
- Log file: `~/.local/state/ubuntu-files-bridge/bridge.log`

To customize, copy `bridge/config.example.json` to `~/.config/ubuntu-files-bridge/config.json` and edit:

```bash
mkdir -p ~/.config/ubuntu-files-bridge
cp /root/ubu-strg/bridge/config.example.json ~/.config/ubuntu-files-bridge/config.json
```

Useful CLI commands:
```bash
cd /root/ubu-strg/bridge
python3 -m ubuntu_files_bridge show-token     # Display (or generate) the Bearer token
python3 -m ubuntu_files_bridge rotate-token   # Generate a new token (invalidates old one)
python3 -m ubuntu_files_bridge print-config   # Inspect effective configuration
```

---

## 2. Automatic Background Startup with Termux:Boot

To use **Ubuntu Files** without manually opening Termux:

1. Install **Termux:Boot** from F-Droid (same signing source as Termux).
2. Open the **Termux:Boot** app once so Android registers its boot receiver, and disable battery optimization for both **Termux** and **Termux:Boot**.
3. In **Termux** (outside proot), copy the provided template script into `~/.termux/boot/`:

```bash
mkdir -p ~/.termux/boot
cp "$PREFIX/var/lib/proot-distro/containers/ubuntu/rootfs/root/ubu-strg/bridge/scripts/termux-boot-ubuntu-files.sh" \
   ~/.termux/boot/start-ubuntu-files-bridge.sh
chmod +x ~/.termux/boot/start-ubuntu-files-bridge.sh
```

4. Reboot your device (or run `~/.termux/boot/start-ubuntu-files-bridge.sh` once to start it immediately).

### Alternative: Direct Termux Rootfs Mode (Lower Overhead)
If you prefer running Python directly in Termux without keeping a proot session alive, use `bridge/scripts/start-bridge-termux-rootfs.sh` instead, which points `--root` at `$PREFIX/var/lib/proot-distro/containers/ubuntu/rootfs`. Note that PRoot-emulated ownership/virtual mounts (`/proc`, `/sys`) are only visible in PRoot mode.

---

## 3. Troubleshooting

- **Connection refused**: Check `~/.local/state/ubuntu-files-bridge/bridge.log` and `supervisor.log`. Confirm the bridge is listening with `curl -s http://127.0.0.1:8765/api/v1/health -H "Authorization: Bearer $(python3 -m ubuntu_files_bridge show-token)"`.
- **401 Unauthorized**: Re-copy the token from `python3 -m ubuntu_files_bridge show-token` into the Android app's Settings.
- **Android kills Termux in the background**: Ensure `termux-wake-lock` is enabled and Termux is set to *Unrestricted* battery usage in Android Settings.
