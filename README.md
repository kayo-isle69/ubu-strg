# Ubuntu Files (`ubu-strg`)

[![Build APK & Tests](https://github.com/kayo-isle69/ubu-strg/actions/workflows/build-apk.yml/badge.svg)](https://github.com/kayo-isle69/ubu-strg/actions/workflows/build-apk.yml)

A native **Android File Manager & Code Editor** (Kotlin + Jetpack Compose + Material 3) paired with a lightweight, zero-dependency **localhost Python bridge** for browsing and managing your **entire Ubuntu `proot-distro` filesystem inside Termux** — without needing to keep the Termux UI open.

---

## Features

### Filesystem Browsing
- Browse the entire Ubuntu filesystem (`/`, `/root`, `/home`, `/etc`, `/var`, `/usr`, `/opt`, `/tmp`, etc.)
- Interactive breadcrumb navigation & responsive Material 3 navigation drawer (permanent sidebar on tablets, modal drawer on phones)
- File sizes, extensions, octal/symbolic permissions, owner/group, modification dates, and symlink target inspection
- Show/hide hidden files, natural sorting (`name`, `size`, `mtime`, `type`), recursive wildcard search, and paginated loading for huge directories
- Live rootfs storage usage indicator & automatic reconnect on app resume

### File Operations
- Create folders & files, rename, multi-select copy / cut / paste with conflict policies (`rename`, `skip`, `fail`, `overwrite`)
- Delete with explicit confirmation (symlinks remove only the link; deleting `/` is always refused)
- Stream uploads from Android storage (SAF) and stream downloads back to Android storage with progress bars
- Background job queue with live progress and cancellation for large copy/move/delete operations

### Built-in Code Editor & Large/Binary File Viewer
- Syntax highlighting (Kotlin, Python, Java, JS/TS, JSON, YAML, Shell/Bash, XML/HTML, C/C++/Rust/Go, SQL, Markdown, INI/Conf)
- Line numbers, undo/redo, word-wrap toggle, adjustable font size, and unsaved-changes protection
- Optimistic concurrency (`expected_mtime_ns`) prevents silently overwriting files modified externally
- **Memory-safe large file support**: files > 1 MB open in chunked read-only windows with server-side `/grep` search; binary files open in a chunked **Hex Viewer**

---

## Architecture

```
┌──────────────────────────────────────┐       HTTP (localhost only)        ┌─────────────────────────────────────┐
│   Ubuntu Files (Android App)         │  ───────────────────────────────▶  │   ubuntu-files-bridge (Python 3)    │
│   Kotlin • Jetpack Compose • M3      │  Authorization: Bearer <token>     │   127.0.0.1:8765 (loopback only)    │
│   • File browser & breadcrumbs       │  ◀───────────────────────────────  │   • PathResolver (chrooted, no ..)  │
│   • Multi-select, copy/cut/paste     │       JSON / Streaming bytes       │   • Paginated dir listing + cache   │
│   • Code editor + syntax highlight   │                                    │   • Windowed reads + hex + grep     │
│   • Chunked large-file & hex viewer  │                                    │   • Atomic saves (mtime_ns check)   │
│   • SAF upload/download streaming    │                                    │   • Async copy/move/delete jobs     │
└──────────────────────────────────────┘                                    └─────────────────────────────────────┘
```

### Repository Structure

```text
ubu-strg/
├── android/                        # Native Android app (Kotlin, Compose, Material 3)
│   ├── app/src/main/
│   │   ├── java/com/ubuntufiles/app/
│   │   │   ├── data/               # BridgeApiClient, BridgeModels, SettingsStore
│   │   │   └── ui/                 # Browser, Code Editor, SyntaxHighlighter, Settings, Theme
│   │   └── res/xml/network_security_config.xml
│   └── app/src/test/               # JUnit unit tests
├── bridge/                         # Zero-dependency Python 3 localhost HTTP bridge
│   ├── ubuntu_files_bridge/        # server, paths, fsops, jobs, config, errors
│   ├── scripts/                    # Supervised runners & Termux:Boot template
│   ├── tests/test_bridge.py        # 38 unit & security tests
│   └── config.example.json
├── docs/
│   ├── API.md                      # Complete HTTP API v1 specification
│   └── INSTALL.md                  # Termux:Boot setup & troubleshooting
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
- **Bridge Unit Tests (38 tests)**:
  ```bash
  python3 -m unittest discover -s bridge/tests -v
  ```
- **Android Unit Tests**:
  ```bash
  cd android && gradle testDebugUnitTest
  ```
