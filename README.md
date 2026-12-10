# Ubuntu Files (`ubu-strg`)

[![Build APK & Tests](https://github.com/kayo-isle69/ubu-strg/actions/workflows/build-apk.yml/badge.svg)](https://github.com/kayo-isle69/ubu-strg/actions/workflows/build-apk.yml)

A native **Android Dual-Storage File Manager & Code Editor** (Kotlin + Jetpack Compose + Material 3) paired with a lightweight, zero-dependency **localhost Python bridge** for seamlessly browsing and transferring files between **Android Phone Storage** and your **entire Ubuntu `proot-distro` filesystem inside Termux** — without needing to manually open Termux or run shell commands.

---

## Features

### Dual-Storage & Dual-Pane Workspace
- **Two dedicated storage sections**:
  - **Phone Storage**: Browse Android shared storage (Internal Storage, Download, Documents, Pictures, Movies, DCIM, Music, and any user-granted folders) using **Android Storage Access Framework (SAF)** and scoped-storage-compliant permissions. Never claims access to Android private app directories (`Android/data`, `Android/obb`) or protected system paths.
  - **Ubuntu Storage**: Browse the complete Ubuntu filesystem (`/`, `/root`, `/home`, `/etc`, `/var`, `/usr`, `/opt`, `/tmp`, etc.) over the authenticated `127.0.0.1` localhost bridge.
- **Dual-Pane Interface (`[Phone | Ubuntu | Dual]`)**: Browse Phone Storage and Ubuntu Storage side-by-side on tablets/landscape or stacked on portrait phones, with a dedicated cross-storage transfer strip between panes, plus responsive Material 3 navigation drawer.
- Interactive breadcrumb navigation, file sizes, permissions, modification dates, hidden file toggle, natural sorting, and search on both storages.

### Seamless Two-Way File Transfers & Transfer Manager
- **Bidirectional transfers**: Select one or multiple files/folders on either side and **Copy, Cut, Paste, Upload, or Download** directly between **Phone Storage ↔ Ubuntu Storage** (as well as within each storage).
- **Large files & nested folders**: 64 KB chunked streaming (no loading whole files into memory) and recursive folder traversal (`/api/v1/walk` + `mkdir exist_ok`) preserving filenames and directory structures including empty folders.
- **Overwrite confirmation**: Interactive conflict dialog (**Overwrite**, **Keep both / Rename**, **Skip**, **Cancel**, with *Apply to all conflicts in this transfer*).
- **Dedicated Transfer Manager**: View **Active**, **Completed**, and **Failed/Cancelled** transfers with live progress bars, transfer speed (`MB/s`), source & destination paths, cancellation, per-item error reporting, and one-tap **Retry**.
- **Automatic background bridge**: Auto-starts the Ubuntu bridge silently via Termux `RUN_COMMAND` when granted, and supports `Termux:Boot` for boot-time startup.

### Built-in Code Editor & Large/Binary File Viewer
- Syntax highlighting (Kotlin, Python, Java, JS/TS, JSON, YAML, Shell/Bash, XML/HTML, C/C++/Rust/Go, SQL, Markdown, INI/Conf)
- Line numbers, undo/redo, word-wrap toggle, adjustable font size, and unsaved-changes protection
- Optimistic concurrency (`expected_mtime_ns`) prevents silently overwriting files modified externally
- **Memory-safe large file support**: files > 1 MB open in chunked read-only windows with server-side `/grep` search; binary files open in a chunked **Hex Viewer**

---

## Architecture

```
┌──────────────────────────────────────────┐       HTTP (localhost only)        ┌─────────────────────────────────────┐
│   Ubuntu Files (Android App)             │  ───────────────────────────────▶  │   ubuntu-files-bridge (Python 3)    │
│   Kotlin • Jetpack Compose • M3          │  Authorization: Bearer <token>     │   127.0.0.1:8765 (loopback only)    │
│   • Dual-Pane: Phone ↔ Ubuntu browser    │  ◀───────────────────────────────  │   • PathResolver (chrooted, no ..)  │
│   • Phone Storage (SAF + Scoped Storage) │       JSON / Streaming bytes       │   • Paginated dir listing + /walk   │
│   • Cross-storage Transfer Engine & UI   │                                    │   • Windowed reads + hex + grep     │
│   • Code editor + syntax highlight       │                                    │   • Atomic saves (mtime_ns check)   │
│   • Chunked large-file & hex viewer      │                                    │   • Async copy/move/delete jobs     │
└──────────────────────────────────────────┘                                    └─────────────────────────────────────┘
```

### Repository Structure

```text
ubu-strg/
├── android/                        # Native Android app (Kotlin, Compose, Material 3)
│   ├── app/src/main/
│   │   ├── java/com/ubuntufiles/app/
│   │   │   ├── data/               # BridgeApiClient, BridgeModels, SettingsStore, TermuxBridgeLauncher
│   │   │   ├── data/phone/         # PhoneStorageRepository (SAF + Scoped Storage), PhonePathUtils
│   │   │   ├── data/transfer/      # TransferManager, TransferModels (Phone ↔ Ubuntu streaming)
│   │   │   └── ui/                 # DualStorageScreen, PhonePane, UbuntuPane, TransferManagerScreen, Editor, Settings
│   │   └── res/xml/network_security_config.xml
│   └── app/src/test/               # JUnit unit tests (PhonePathUtils, TransferModels, BridgeModels, Formatters, etc.)
├── bridge/                         # Zero-dependency Python 3 localhost HTTP bridge
│   ├── ubuntu_files_bridge/        # server, paths, fsops, jobs, config, errors
│   ├── scripts/                    # Supervised runners & Termux:Boot template
│   ├── tests/test_bridge.py        # 40 unit & security tests
│   └── config.example.json
├── docs/
│   ├── API.md                      # Complete HTTP API v1 specification
│   └── INSTALL.md                  # Termux:Boot, Scoped Storage & troubleshooting
└── .github/workflows/build-apk.yml # CI: bridge tests + Android unit tests + Debug APK build
```

---

## Security Model

- **Loopback only**: The bridge refuses any non-loopback bind address (`127.0.0.1` / `::1`); Android's `network_security_config.xml` permits cleartext HTTP **only** for `127.0.0.1` and `localhost`.
- **Authenticated every request**: 256-bit random Bearer token stored with `0600` permissions, constant-time comparison, and rate-throttled auth failures.
- **DNS rebinding & traversal defense**: Non-loopback `Host` headers are rejected (`403`); all virtual paths are canonicalized and chrooted inside the configured root.
- **Safe writes & zero shell execution**: No shell commands are ever executed; uploads never silently overwrite; deletes require explicit `"confirm": true`.

---

## Quick Start

### 1. Start the Bridge in Ubuntu (`proot-distro`)

```bash
git clone https://github.com/kayo-isle69/ubu-strg.git
cd ubu-strg/bridge

# Generate and print your Bearer access token:
python3 -m ubuntu_files_bridge show-token

# Start the localhost bridge (default 127.0.0.1:8765):
python3 -m ubuntu_files_bridge serve
```

For automatic background startup without opening Termux, see **[docs/INSTALL.md](docs/INSTALL.md)** (Termux:Boot setup).

### 2. Get the Android APK

#### Option A — Download from GitHub Actions (No PC required)
1. Open the **[Actions](https://github.com/kayo-isle69/ubu-strg/actions)** tab in this repository.
2. Click the latest successful **Build Ubuntu Files APK & Run Tests** run.
3. Download the **`ubuntu-files-debug-apk`** artifact, unzip it, and install `app-debug.apk`.

#### Option B — Build Locally (Android Studio or Gradle)
```bash
cd android
gradle assembleDebug
# Output: android/app/build/outputs/apk/debug/app-debug.apk
```

### 3. Connect
1. Open **Ubuntu Files** on Android → **Open Settings**.
2. Keep host `127.0.0.1` and port `8765`.
3. Paste the token printed by `python3 -m ubuntu_files_bridge show-token`.
4. Tap **Save & Test**.

---

## Documentation & Tests

- **HTTP API Reference**: [docs/API.md](docs/API.md)
- **Installation & Termux:Boot**: [docs/INSTALL.md](docs/INSTALL.md)
- **Bridge Unit Tests (40 tests)**:
  ```bash
  python3 -m unittest discover -s bridge/tests -v
  ```
- **Android Unit Tests**:
  ```bash
  cd android && gradle testDebugUnitTest
  ```
