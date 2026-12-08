#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TMP_DIR="$(mktemp -d /tmp/lunixis-prebuilts.XXXXXX)"
cleanup() {
    rm -rf "$TMP_DIR"
}
trap cleanup EXIT

PROOT_DEB_URL="https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.104_aarch64.deb"
TALLOC_DEB_URL="https://packages.termux.dev/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb"
SHMEM_DEB_URL="https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb"
TERMUX_X11_COMMIT="d55f1b7e575de0a7d2b03c5882d5e3d375d01a4f"
TERMUX_X11_APK_URL="https://github.com/termux/termux-x11/releases/download/nightly/termux-x11-universal-release.apk"
TERMUX_X11_SRC_URL="https://github.com/termux/termux-x11/archive/${TERMUX_X11_COMMIT}.tar.gz"
TERMUX_APP_TAG="v0.118.3"
TERMUX_APP_SRC_URL="https://github.com/termux/termux-app/archive/refs/tags/${TERMUX_APP_TAG}.tar.gz"

echo "[1/4] Downloading pinned upstream packages..."
curl -fsSL "$PROOT_DEB_URL" -o "$TMP_DIR/proot.deb"
curl -fsSL "$TALLOC_DEB_URL" -o "$TMP_DIR/libtalloc.deb"
curl -fsSL "$SHMEM_DEB_URL" -o "$TMP_DIR/libandroid-shmem.deb"
curl -fsSL "$TERMUX_X11_APK_URL" -o "$TMP_DIR/termux-x11.apk"
curl -fsSL "$TERMUX_X11_SRC_URL" -o "$TMP_DIR/termux-x11-src.tar.gz"
curl -fsSL "$TERMUX_APP_SRC_URL" -o "$TMP_DIR/termux-app-src.tar.gz"

PROOT_DEB_SHA="$(shasum -a 256 "$TMP_DIR/proot.deb" | awk '{print $1}')"
TALLOC_DEB_SHA="$(shasum -a 256 "$TMP_DIR/libtalloc.deb" | awk '{print $1}')"
SHMEM_DEB_SHA="$(shasum -a 256 "$TMP_DIR/libandroid-shmem.deb" | awk '{print $1}')"
X11_APK_SHA="$(shasum -a 256 "$TMP_DIR/termux-x11.apk" | awk '{print $1}')"
X11_SRC_SHA="$(shasum -a 256 "$TMP_DIR/termux-x11-src.tar.gz" | awk '{print $1}')"
APP_SRC_SHA="$(shasum -a 256 "$TMP_DIR/termux-app-src.tar.gz" | awk '{print $1}')"

echo "[2/4] Extracting proot and libtalloc for arm64-v8a..."
extract_deb() {
    local deb_file="$1"
    local out_dir="$2"
    mkdir -p "$out_dir"
    python3 - "$deb_file" "$out_dir" <<'PY'
import sys, os
deb_path, out_dir = sys.argv[1], sys.argv[2]
with open(deb_path, "rb") as f:
    assert f.read(8) == b"!<arch>\n"
    while True:
        hdr = f.read(60)
        if not hdr or len(hdr) < 60:
            break
        name = hdr[:16].decode("ascii").strip().rstrip("/")
        size = int(hdr[48:58].decode("ascii").strip())
        data = f.read(size)
        if size % 2 == 1:
            f.read(1)
        if name.startswith("data.tar"):
            with open(os.path.join(out_dir, name), "wb") as out:
                out.write(data)
PY
    (cd "$out_dir" && tar -xf data.tar.*)
}
extract_deb "$TMP_DIR/proot.deb" "$TMP_DIR/proot_extract"
extract_deb "$TMP_DIR/libtalloc.deb" "$TMP_DIR/talloc_extract"
extract_deb "$TMP_DIR/libandroid-shmem.deb" "$TMP_DIR/shmem_extract"

LUNIXIS_JNILIBS="$ROOT_DIR/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$LUNIXIS_JNILIBS"

cp "$TMP_DIR/proot_extract/data/data/com.termux/files/usr/bin/proot" "$LUNIXIS_JNILIBS/libproot.so"
if [ -f "$TMP_DIR/proot_extract/data/data/com.termux/files/usr/libexec/proot/loader" ]; then
    cp "$TMP_DIR/proot_extract/data/data/com.termux/files/usr/libexec/proot/loader" "$LUNIXIS_JNILIBS/libproot-loader.so"
fi
if [ -f "$TMP_DIR/proot_extract/data/data/com.termux/files/usr/libexec/proot/loader32" ]; then
    cp "$TMP_DIR/proot_extract/data/data/com.termux/files/usr/libexec/proot/loader32" "$LUNIXIS_JNILIBS/libproot-loader32.so"
fi
TALLOC_SO="$(find "$TMP_DIR/talloc_extract" -name 'libtalloc.so.*' -type f | head -n 1)"
cp "$TALLOC_SO" "$LUNIXIS_JNILIBS/libtalloc.so"
SHMEM_SO="$(find "$TMP_DIR/shmem_extract" -name 'libandroid-shmem.so' -type f | head -n 1)"
cp "$SHMEM_SO" "$LUNIXIS_JNILIBS/libandroid-shmem.so"
chmod 755 "$LUNIXIS_JNILIBS"/*.so

echo "[3/4] Extracting termux-x11 native libs and lorie bridge sources..."
mkdir -p "$TMP_DIR/x11_apk" "$TMP_DIR/x11_src"
unzip -q -o "$TMP_DIR/termux-x11.apk" -d "$TMP_DIR/x11_apk"
tar -xzf "$TMP_DIR/termux-x11-src.tar.gz" -C "$TMP_DIR/x11_src"

DISPLAY_JNILIBS="$ROOT_DIR/core/display/src/main/jniLibs/arm64-v8a"
mkdir -p "$DISPLAY_JNILIBS"
cp "$TMP_DIR/x11_apk/lib/arm64-v8a/"*.so "$DISPLAY_JNILIBS/"
chmod 755 "$DISPLAY_JNILIBS/"*.so

rm -rf "$ROOT_DIR/core/display/src/main/assets"

X11_SRC_ROOT="$(find "$TMP_DIR/x11_src" -maxdepth 1 -mindepth 1 -type d | head -n 1)"
X11_JAVA_SRC="$X11_SRC_ROOT/lorie/src/main/java/com/termux/x11"
DISPLAY_X11_JAVA="$ROOT_DIR/core/display/src/main/java/com/termux/x11"
DISPLAY_X11_AIDL="$ROOT_DIR/core/display/src/main/aidl/com/termux/x11"
mkdir -p "$DISPLAY_X11_JAVA" "$DISPLAY_X11_AIDL"

for f in LorieView.java CmdEntryPoint.java; do
    cp "$X11_JAVA_SRC/$f" "$DISPLAY_X11_JAVA/$f"
done
cp -R "$X11_JAVA_SRC/input" "$DISPLAY_X11_JAVA/"
cp -R "$X11_SRC_ROOT/lorie/src/main/aidl/com/termux/x11/." "$DISPLAY_X11_AIDL/"
rm -f "$DISPLAY_X11_AIDL/IRemoteCmdImterface.aidl"

echo "[4/4] Extracting termux-app terminal-emulator and terminal-view..."
mkdir -p "$TMP_DIR/app_src"
tar -xzf "$TMP_DIR/termux-app-src.tar.gz" -C "$TMP_DIR/app_src"
APP_SRC_ROOT="$(find "$TMP_DIR/app_src" -maxdepth 1 -mindepth 1 -type d | head -n 1)"

TERM_DIR="$ROOT_DIR/core/terminal/src/main"
mkdir -p "$TERM_DIR/java" "$TERM_DIR/cpp"
cp -R "$APP_SRC_ROOT/terminal-emulator/src/main/java/." "$TERM_DIR/java/"
cp -R "$APP_SRC_ROOT/terminal-view/src/main/java/." "$TERM_DIR/java/"
cp -R "$APP_SRC_ROOT/terminal-emulator/src/main/jni/." "$TERM_DIR/cpp/"
rm -f "$TERM_DIR/cpp/Android.mk"
if [ -f "$APP_SRC_ROOT/terminal-view/src/main/res/drawable/text_select_handle_left_material.png" ] || [ -d "$APP_SRC_ROOT/terminal-view/src/main/res" ]; then
    mkdir -p "$TERM_DIR/res"
    cp -R "$APP_SRC_ROOT/terminal-view/src/main/res/." "$TERM_DIR/res/"
fi

cat > "$ROOT_DIR/scripts/PREBUILTS_MANIFEST.txt" <<EOF
# Lunixis Prebuilt & Vendored Source Provenance
# Generated by scripts/fetch-prebuilts.sh

proot_deb_url=$PROOT_DEB_URL
proot_deb_sha256=$PROOT_DEB_SHA
libproot_so_sha256=$(shasum -a 256 "$LUNIXIS_JNILIBS/libproot.so" | awk '{print $1}')

libtalloc_deb_url=$TALLOC_DEB_URL
libtalloc_deb_sha256=$TALLOC_DEB_SHA
libtalloc_so_sha256=$(shasum -a 256 "$LUNIXIS_JNILIBS/libtalloc.so" | awk '{print $1}')

libandroid_shmem_deb_url=$SHMEM_DEB_URL
libandroid_shmem_deb_sha256=$SHMEM_DEB_SHA
libandroid_shmem_so_sha256=$(shasum -a 256 "$LUNIXIS_JNILIBS/libandroid-shmem.so" | awk '{print $1}')

termux_x11_commit=$TERMUX_X11_COMMIT
termux_x11_apk_url=$TERMUX_X11_APK_URL
termux_x11_apk_sha256=$X11_APK_SHA
termux_x11_src_sha256=$X11_SRC_SHA
libXlorie_so_sha256=$(shasum -a 256 "$DISPLAY_JNILIBS/libXlorie.so" | awk '{print $1}')

termux_app_tag=$TERMUX_APP_TAG
termux_app_src_url=$TERMUX_APP_SRC_URL
termux_app_src_sha256=$APP_SRC_SHA

ubuntu_base_url=https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz
ubuntu_base_sha256=a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2
EOF

echo "Done! Manifest written to scripts/PREBUILTS_MANIFEST.txt"
