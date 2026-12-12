# Lunixis

[![Android 10+ ARM64](https://img.shields.io/badge/Android-10%2B%20ARM64-E95420?style=flat-square&logo=android&logoColor=white)](#cài-đặt)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Lunixis?style=flat-square)](https://github.com/Kryvanta/Lunixis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Chạy Linux trên Android trong một APK duy nhất.** Tích hợp PRoot / Root Chroot, X11 server, GPU acceleration Turnip + Zink và PTY terminal.

[English](README.md) - [Kryvanta](https://github.com/Kryvanta)

## Tổng quan

- Hỗ trợ Ubuntu, Alpine hoặc custom rootfs qua PRoot / Root Chroot kèm X11 server và desktop environments.
- GPU acceleration cho Adreno bằng Mesa Turnip + Zink (`llvmpipe` fallback) và PulseAudio.
- PTY terminal đa tab, SSH và Laptop Mode trên browser.

## Yêu cầu

- Thiết bị ARM 64-bit (`arm64-v8a`) chạy **Android 10+** và trống **4+ GB** (khuyến nghị GPU Adreno).
- PRoot chạy trong userspace dưới app UID, không phải security sandbox.

## Cài đặt

Tải `Lunixis-<version>.apk` tại [Releases](https://github.com/Kryvanta/Lunixis/releases).

Build từ source (JDK 17, Android SDK 35, NDK `27.0.12077973`, CMake `3.22.1`):

```bash
git clone --recurse-submodules https://github.com/Kryvanta/Lunixis.git && cd Lunixis
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
