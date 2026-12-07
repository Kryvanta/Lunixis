# Lunixis

[![Android 10+ ARM64](https://img.shields.io/badge/Android-10%2B%20ARM64-E95420?style=flat-square&logo=android&logoColor=white)](#install)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Lunixis?style=flat-square)](https://github.com/Kryvanta/Lunixis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Run Linux distributions on an Android phone.** Lunixis runs Ubuntu (26.04 / 24.04 / 22.04), Alpine (3.22 / 3.21), or custom ARM64 rootfs archives with an XFCE4 desktop, embedded `Xlorie` X11 server, Turnip + Zink GPU acceleration, and a multi-tab PTY terminal inside one APK.

[Tiếng Việt](README.vi.md) - Developed by [Kryvanta](https://github.com/Kryvanta) - See also: [iDesk](https://github.com/Kryvanta/iDesk), [Olyvexis](https://github.com/Kryvanta/Olyvexis), [Mirrovex](https://github.com/Kryvanta/Mirrovex), [Trilith](https://github.com/Kryvanta/Trilith), [Virexon](https://github.com/Kryvanta/Virexon)

## Features

- **Single APK runtime**: combines PRoot (`5.1.107.104`), `Xlorie` (`termux-x11`), XFCE4 desktop setup, and a multi-tab PTY terminal (`termux-app`) with no external companion apps.
- **GPU acceleration**: bundles Mesa Turnip (`KGSL`) + Zink drivers under `<rootfs>/opt/lunixis-mesa` for Qualcomm Adreno GPUs, with software llvmpipe fallback.
- **Multi-distro, Quick Switcher & Multi-Backups**: switch distros (Ubuntu 26.04.1, 24.04.5, 22.04.5, Alpine 3.22.8, 3.21.10) and desktop environments in 1 tap right on Boot Manager, import custom `.tar.gz`/`.tar.xz` rootfs archives with SHA-256 verification, verify rootfs integrity, manage multiple timestamped backups (restore/delete), and browse `/root` subdirectories.
- **Developer workstation & Apps Hub**: dedicated `Apps & Hub` tab featuring 1-tap Quick Software Center with installed badges (`Dev Toolchain`, `Web Browser`, `LibreOffice`, `GIMP`, `Rust/Go`, `OpenJDK`, `System Monitors`, `FFmpeg`, `Ollama`), `code-server` launcher (`http://127.0.0.1:8080`), active listening port scanner, and PIN-authenticated Laptop Mode Web Hub (`http://<ip>:8765/`) with subdirectory file manager, live system info bar (`/api/system`), and Quick Terminal with persistent `cwd` and command history.
- **Multi-DE, Terminal tools & privilege layer**: choose between `XFCE4`, `LXQt`, `Openbox`, or `i3wm` desktops (reflected dynamically in Boot Manager and Setup), Terminal top bar with 1-tap Paste and command Snippets, automatic Root / Shizuku / Non-Root privilege detection, Session Logs viewer, and safe Chroot unmount on exit.
- **Desktop integration**: touchpad, direct-touch, and physical USB/Bluetooth mouse support, on-screen modifier bar, 48 C thermal guard HUD, PulseAudio TCP sound (`4713`/`4714`), bidirectional X11 clipboard sync, optional external display `Presentation`, and headless SSH mode (`127.0.0.1:2222`).

## Before you install

- **Hardware**: 64-bit ARM (`arm64-v8a`) device running Android 10+. Adreno GPU recommended for Turnip + Zink acceleration.
- **Storage**: 4+ GB free space recommended for rootfs, XFCE4 packages, and backups.
- **Security notice**: PRoot runs in userspace under the app UID and is not a security isolation sandbox.

## Install

Download `Lunixis-<version>.apk` from [Releases](https://github.com/Kryvanta/Lunixis/releases) and install it on a 64-bit ARM phone running Android 10+.

To build from source (JDK 17, Android SDK 35, NDK `27.0.12077973`, CMake `3.22.1`):

```bash
git clone https://github.com/Kryvanta/Lunixis.git && cd Lunixis
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Development

| Path | Role |
| --- | --- |
| `app/` | Main Compose UI (UEFI setup, boot manager, desktop screen), `PRootEnvironment`, and settings |
| `core/display/` | Embedded `Xlorie` X11 server, `LorieView`, and external display `Presentation` |
| `core/gpu/` | GPU hardware probing (`KGSL`) and `MesaDriverInstaller` |
| `core/input/` | Touchpad gestures, direct-touch mapping, and desktop control bar |
| `core/runtime/` | Resumable downloader, SHA-256 verification, and safe `.tar.gz`/`.tar.xz` extraction/archiving |
| `core/session/` | Foreground service, `ProcessSupervisor`, `AudioStreamClient`, and Root/Shizuku helpers |
| `core/terminal/` | Embedded terminal emulator, PTY JNI library, and extra-keys bar |
| `scripts/` | Official prebuilt fetcher (`fetch-prebuilts.sh`) and provenance manifest |

```bash
./gradlew lintDebug :app:assembleDebug --no-daemon
```

- Push a `v*` tag (for example `v0.1.0`) to build and publish a signed release APK via GitHub Actions.

[AGPL-3.0](LICENSE) - Kryvanta
