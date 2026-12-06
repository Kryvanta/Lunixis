# Lunixis

[![Android 10+ ARM64](https://img.shields.io/badge/Android-10%2B%20ARM64-E95420?style=flat-square&logo=android&logoColor=white)](#install)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Lunixis?style=flat-square)](https://github.com/Kryvanta/Lunixis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Run Linux distributions on an Android phone.** Lunixis runs Ubuntu (24.04 / 22.04), Alpine, or custom ARM64 rootfs archives with an XFCE4 desktop, embedded `Xlorie` X11 server, Turnip + Zink GPU acceleration, and a multi-tab PTY terminal inside one APK.

[Tiếng Việt](README.vi.md) - Developed by [Kryvanta](https://github.com/Kryvanta) - See also: [iDesk](https://github.com/Kryvanta/iDesk), [Olyvexis](https://github.com/Kryvanta/Olyvexis), [Mirrovex](https://github.com/Kryvanta/Mirrovex), [Trilith](https://github.com/Kryvanta/Trilith), [Virexon](https://github.com/Kryvanta/Virexon)

## Features

- **Single APK runtime**: combines PRoot (`5.1.107.104`), `Xlorie` (`termux-x11`), XFCE4 desktop setup, and a multi-tab PTY terminal (`termux-app`) with no external companion apps.
- **GPU acceleration**: bundles Mesa Turnip (`KGSL`) + Zink drivers under `<rootfs>/opt/lunixis-mesa` for Qualcomm Adreno GPUs, with software llvmpipe fallback.
- **Multi-distro & storage management**: install Ubuntu 24.04.5, Ubuntu 22.04.5, Alpine 3.21, or import custom `.tar.gz`/`.tar.xz` rootfs archives with SHA-256 verification and backup/restore.
- **3-tier privilege layer (Root / Shizuku / Non-Root)**: prioritizes Root (`uid 0`), then Shizuku (`uid 2000`), then Non-Root for 1-tap Phantom Process Killer protection and optional Root Chroot execution.
- **Desktop integration**: touchpad and direct-touch modes, on-screen modifier bar, PulseAudio TCP sound (`4713`/`4714`), bidirectional X11 clipboard sync, optional external display `Presentation`, and headless SSH mode (`127.0.0.1:2222`).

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
./gradlew :core:runtime:testDebugUnitTest :core:gpu:testDebugUnitTest :core:input:testDebugUnitTest :core:session:testDebugUnitTest :core:display:testDebugUnitTest :app:testDebugUnitTest lintDebug :app:assembleDebug --no-daemon
```

- Push a `v*` tag (for example `v0.1.0`) to build and publish a signed release APK via GitHub Actions.

[AGPL-3.0](LICENSE) - Kryvanta
