# Lunixis

[![Android 10+ ARM64](https://img.shields.io/badge/Android-10%2B%20ARM64-E95420?style=flat-square&logo=android&logoColor=white)](#install)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Lunixis?style=flat-square)](https://github.com/Kryvanta/Lunixis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Run Linux distributions on Android in a single APK.** Combines PRoot / Root Chroot, an embedded X11 server, Turnip + Zink GPU acceleration, and a PTY terminal.

[Tiếng Việt](README.vi.md) - [Kryvanta](https://github.com/Kryvanta)

## Highlights

- Ubuntu, Alpine, or custom rootfs over PRoot / Root Chroot with an embedded X11 server and desktop environments.
- Adreno GPU acceleration via Mesa Turnip + Zink (`llvmpipe` fallback) and PulseAudio sound.
- Multi-tab PTY terminal, SSH access, and browser-based Laptop Mode.

## Requirements

- 64-bit ARM (`arm64-v8a`) device with **Android 10+** and **4+ GB** free storage (Adreno GPU recommended).
- PRoot runs in userspace under the app UID and is not a security sandbox.

## Install

Download `Lunixis-<version>.apk` from [Releases](https://github.com/Kryvanta/Lunixis/releases).

Build from source (JDK 17, Android SDK 35, NDK `27.0.12077973`, CMake `3.22.1`):

```bash
git clone --recurse-submodules https://github.com/Kryvanta/Lunixis.git && cd Lunixis
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
