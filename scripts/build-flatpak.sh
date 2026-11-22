#!/usr/bin/env bash
#
# build-flatpak.sh — Build a self-contained Flatpak bundle (.flatpak) for T-Post Desktop.
# Works on x86_64 and aarch64 (including Alpine Linux & postmarketOS desktops via Flatpak).
#
# Usage:
#   ./scripts/build-flatpak.sh [x86_64|aarch64] [OUT_DIR]
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ARCH="${1:-$(uname -m)}"
OUT_DIR="${2:-$ROOT/dist/flatpak}"

case "$ARCH" in
  x86_64|amd64)
    FP_ARCH="x86_64"
    DESKTOP_ARCH="linux-x64"
    ;;
  aarch64|arm64)
    FP_ARCH="aarch64"
    DESKTOP_ARCH="linux-arm64"
    ;;
  *)
    echo "ERROR: unsupported arch '$ARCH' (expected x86_64 or aarch64)" >&2
    exit 1
    ;;
esac

VERSION="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*([^[:space:]#]+).*/\1/p' "$ROOT/version.properties" | head -n 1)"

command -v flatpak-builder >/dev/null 2>&1 || {
  echo "ERROR: flatpak-builder not found. Install flatpak + flatpak-builder first." >&2
  exit 1
}

cd "$ROOT"
./gradlew :desktopApp:stageLinuxDist "-PdesktopArch=$DESKTOP_ARCH" --stacktrace --no-configuration-cache

STAGE="$ROOT/packaging/flatpak/stage"
rm -rf "$STAGE"
mkdir -p "$STAGE/lib"
cp -a "$ROOT/desktopApp/build/linux-stage/$DESKTOP_ARCH/lib/"* "$STAGE/lib/"

mkdir -p "$OUT_DIR"
REPO_DIR="$ROOT/dist/flatpak-repo-$FP_ARCH"
BUILD_DIR="$ROOT/dist/flatpak-build-$FP_ARCH"

flatpak-builder \
  --force-clean \
  --arch="$FP_ARCH" \
  --repo="$REPO_DIR" \
  "$BUILD_DIR" \
  "$ROOT/packaging/flatpak/social.tpost.TPost.yml"

BUNDLE="$OUT_DIR/T-Post-${VERSION}-${FP_ARCH}.flatpak"
flatpak build-bundle \
  --arch="$FP_ARCH" \
  "$REPO_DIR" \
  "$BUNDLE" \
  social.tpost.TPost

rm -rf "$STAGE"
(cd "$OUT_DIR" && sha256sum "$(basename "$BUNDLE")" >> SHA256SUMS.txt)
echo "OK: Built Flatpak bundle $BUNDLE"
