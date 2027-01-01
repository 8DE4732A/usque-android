#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
USQUE_DIR="$SCRIPT_DIR/../third_party/usque"
OUTPUT="$SCRIPT_DIR/../app/libs/usque.aar"

# Use the Go toolchain declared by the pinned submodule (Go's toolchain
# selection may automatically upgrade an older supported Go installation).
# gomobile/gobind must be installed at the version in the submodule go.mod.
export PATH="${PATH}:$(go env GOPATH)/bin"

# Prefer an explicit NDK; otherwise resolve the supported NDK from the SDK.
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [ -z "$SDK_DIR" ]; then
    if [[ "$(uname -s)" == Darwin ]]; then
      SDK_DIR="$HOME/Library/Android/sdk"
    else
      SDK_DIR="$HOME/Android/Sdk"
    fi
  fi
  if [ -d "$SDK_DIR/ndk/27.2.12479018" ]; then
    export ANDROID_NDK_HOME="$SDK_DIR/ndk/27.2.12479018"
  fi
fi

cd "$USQUE_DIR"
if ! command -v gomobile >/dev/null || ! command -v gobind >/dev/null; then
  echo "Install gomobile and gobind at the version listed in third_party/usque/go.mod." >&2
  exit 1
fi
echo "Using Go:    $(go version)"
echo "Using NDK:   ${ANDROID_NDK_HOME:-NOT SET}"
echo "Building usque.aar from $USQUE_DIR"

gomobile bind \
  -target=android/arm64,android/arm,android/amd64 \
  -androidapi 24 \
  -trimpath \
  -ldflags="-s -w" \
  -o "$OUTPUT" \
  ./mobile

echo "Built: $OUTPUT"
