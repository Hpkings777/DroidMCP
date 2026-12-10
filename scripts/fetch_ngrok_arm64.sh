#!/usr/bin/env bash
set -euo pipefail

# Downloads official Ngrok v3 Linux ARM64 binary and installs it as a JNI shared-library
# executable asset so Android extracts it into applicationInfo.nativeLibraryDir/libngrok.so
# (required on Android 10+ W^X SELinux policies where /data/data binaries cannot be execve'd).

TARGET_DIR="app/src/main/jniLibs/arm64-v8a"
TARGET_BIN="${TARGET_DIR}/libngrok.so"
NGROK_URL="https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-arm64.tgz"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "[DroidMCP] Downloading official ngrok-v3-stable-linux-arm64.tgz..."
curl -fL "$NGROK_URL" -o "${TMP_DIR}/ngrok.tgz"

echo "[DroidMCP] Extracting ngrok binary..."
tar -xzf "${TMP_DIR}/ngrok.tgz" -C "$TMP_DIR"

mkdir -p "$TARGET_DIR"
cp "${TMP_DIR}/ngrok" "$TARGET_BIN"
chmod 0755 "$TARGET_BIN"

echo "[DroidMCP] Installed: ${TARGET_BIN} ($(du -h "$TARGET_BIN" | cut -f1))"
echo "[DroidMCP] Rebuild and install with: ./gradlew assembleDebug"
