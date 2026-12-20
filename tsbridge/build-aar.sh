#!/usr/bin/env bash
# Builds app/libs/tsbridge.aar: Tailscale (tsnet) for Android through gomobile.
# Usage: bash tsbridge/build-aar.sh [arm64|x86_64]
# Needs Go (version in go.mod), the Android SDK and an NDK. CI runs it before Gradle.
set -euo pipefail
cd "$(dirname "$0")"

TAILSCALE_VERSION=v1.104.0
ABI="${1:-arm64}"
ANDROID_API="${ANDROID_API:-24}"

case "$ABI" in
  arm64|arm64-v8a) TARGET="android/arm64" ;;
  x86_64|amd64)    TARGET="android/amd64" ;;
  *) echo "Unsupported ABI: $ABI (use arm64 or x86_64)" >&2; exit 1 ;;
esac

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  NDK="$(ls -d "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[ -n "$NDK" ] || { echo "No Android NDK found" >&2; exit 1; }
export ANDROID_NDK_HOME="$NDK"
echo "Using NDK $NDK (target=$TARGET, androidapi=$ANDROID_API)"

go install golang.org/x/mobile/cmd/gomobile@latest golang.org/x/mobile/cmd/gobind@latest
export PATH="$(go env GOPATH)/bin:$PATH"
gomobile init
go get "tailscale.com@$TAILSCALE_VERSION" golang.org/x/mobile@latest
go mod tidy

mkdir -p ../app/libs
gomobile bind -target="$TARGET" -androidapi "$ANDROID_API" -trimpath "-ldflags=-s -w" \
  -o ../app/libs/tsbridge.aar .
unzip -l ../app/libs/tsbridge.aar | awk '/libgojni.so/{printf "%s: %.1f MB\n", $4, $1 / 1048576}'
