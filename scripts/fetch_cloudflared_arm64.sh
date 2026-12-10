#!/usr/bin/env bash
set -euo pipefail

# Downloads official Cloudflare `cloudflared` Linux ARM64 binary and installs it as a JNI
# shared-library executable asset so Android extracts it into
# applicationInfo.nativeLibraryDir/libcloudflared.so (required on Android 10+ API 29+ W^X
# SELinux policies where writable /data/data binaries cannot be execve'd).

TARGET_DIR="app/src/main/jniLibs/arm64-v8a"
TARGET_BIN="${TARGET_DIR}/libcloudflared.so"
CLOUDFLARED_URL="https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "[DroidMCP] Downloading official cloudflared-linux-arm64..."
curl -fL "$CLOUDFLARED_URL" -o "${TMP_DIR}/cloudflared"

mkdir -p "$TARGET_DIR"
cp "${TMP_DIR}/cloudflared" "$TARGET_BIN"
chmod 0755 "$TARGET_BIN"

echo "[DroidMCP] Installed: ${TARGET_BIN} ($(du -h "$TARGET_BIN" | cut -f1))"
echo "[DroidMCP] Rebuild and install with: ./gradlew assembleDebug"
