# Lunixis

[![Android 10+ ARM64](https://img.shields.io/badge/Android-10%2B%20ARM64-E95420?style=flat-square&logo=android&logoColor=white)](#cài-đặt)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Lunixis?style=flat-square)](https://github.com/Kryvanta/Lunixis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Chạy hệ điều hành Linux ngay trên điện thoại Android.** Lunixis chạy Ubuntu (24.04 / 22.04), Alpine hoặc bản rootfs ARM64 tùy chỉnh với desktop XFCE4, X11 server `Xlorie` tích hợp, tăng tốc GPU Turnip + Zink và terminal PTY đa tab trong một APK duy nhất.

[English](README.md) - Phát triển bởi [Kryvanta](https://github.com/Kryvanta) - Xem thêm: [iDesk](https://github.com/Kryvanta/iDesk), [Olyvexis](https://github.com/Kryvanta/Olyvexis), [Mirrovex](https://github.com/Kryvanta/Mirrovex), [Trilith](https://github.com/Kryvanta/Trilith), [Virexon](https://github.com/Kryvanta/Virexon)

## Tính năng

- **Một APK duy nhất**: tích hợp sẵn PRoot (`5.1.107.104`), `Xlorie` (`termux-x11`), môi trường desktop XFCE4 và terminal PTY đa tab (`termux-app`), không cần cài thêm app phụ.
- **Tăng tốc đồ họa**: đóng gói sẵn driver Mesa Turnip (`KGSL`) + Zink tại `<rootfs>/opt/lunixis-mesa` cho GPU Qualcomm Adreno, tự lùi về llvmpipe khi cần.
- **Đa distro và sao lưu**: cài đặt Ubuntu 24.04.5, Ubuntu 22.04.5, Alpine 3.21 hoặc nhập rootfs `.tar.gz`/`.tar.xz` tùy chỉnh có kiểm tra SHA-256, kèm sao lưu/khôi phục.
- **Đặc quyền 3 tầng (Root / Shizuku / Non-Root)**: tự động ưu tiên Root (`uid 0`), Shizuku (`uid 2000`), rồi Non-Root để tắt Phantom Process Killer 1 chạm và tùy chọn chạy Chroot khi có Root.
- **Tích hợp desktop đầy đủ**: chế độ Touchpad và chạm trực tiếp, thanh phím điều khiển nhanh, âm thanh PulseAudio TCP (`4713`/`4714`), đồng bộ clipboard X11 hai chiều, xuất màn hình ngoài và chế độ headless SSH (`127.0.0.1:2222`).

## Yêu cầu trước khi cài đặt

- **Phần cứng**: điện thoại ARM 64-bit (`arm64-v8a`) chạy Android 10 trở lên. Khuyến nghị GPU Adreno để dùng Turnip + Zink.
- **Dung lượng**: trống từ 4 GB trở lên cho rootfs, gói XFCE4 và bản sao lưu.
- **Lưu ý bảo mật**: PRoot chạy userspace dưới UID của app, không phải môi trường cách ly bảo mật.

## Cài đặt

Tải `Lunixis-<phiên bản>.apk` tại [Releases](https://github.com/Kryvanta/Lunixis/releases) và cài trên thiết bị ARM 64-bit chạy Android 10+.

Build từ mã nguồn (JDK 17, Android SDK 35, NDK `27.0.12077973`, CMake `3.22.1`):

```bash
git clone https://github.com/Kryvanta/Lunixis.git && cd Lunixis
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Phát triển

| Thư mục | Vai trò |
| --- | --- |
| `app/` | Giao diện Compose (UEFI setup, Boot Manager, Desktop), `PRootEnvironment` và cấu hình |
| `core/display/` | X11 server nhúng `Xlorie`, `LorieView` và `Presentation` màn hình ngoài |
| `core/gpu/` | Nhận diện phần cứng GPU (`KGSL`) và `MesaDriverInstaller` |
| `core/input/` | Cử chỉ Touchpad, chạm trực tiếp và thanh phím điều khiển |
| `core/runtime/` | Tải về có resume, xác minh SHA-256 và giải nén/nén `.tar.gz`/`.tar.xz` an toàn |
| `core/session/` | Foreground Service, `ProcessSupervisor`, `AudioStreamClient` và tầng Root/Shizuku |
| `core/terminal/` | Terminal emulator, thư viện JNI PTY và thanh phím mở rộng |
| `scripts/` | Script lấy prebuilt chính thức (`fetch-prebuilts.sh`) và manifest provenance |

```bash
./gradlew :core:runtime:testDebugUnitTest :core:gpu:testDebugUnitTest :core:input:testDebugUnitTest :core:session:testDebugUnitTest :core:display:testDebugUnitTest :app:testDebugUnitTest lintDebug :app:assembleDebug --no-daemon
```

- Đẩy tag `v*` (ví dụ `v0.1.0`) để GitHub Actions tự build và phát hành APK đã ký.

[AGPL-3.0](LICENSE) - Kryvanta
