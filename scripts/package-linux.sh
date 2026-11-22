#!/usr/bin/env bash
#
# package-linux.sh — Build the complete native Linux package matrix using nFPM:
#   - Debian / Ubuntu .deb: amd64 (x86_64) & arm64 (aarch64)
#   - Fedora / RHEL / openSUSE .rpm: x86_64 & aarch64
#   - Alpine Linux .apk (pure-musl JVM): x86_64 & aarch64
#
# Usage:
#   ./scripts/package-linux.sh [OUT_DIR]
#
# Environment variables:
#   NFPM_BIN           - path to nfpm binary (default: `nfpm` on PATH)
#   GRADLE_EXTRA_ARGS  - optional extra flags (e.g. "--no-daemon --max-workers=1")
#   ARCHES             - space-separated list from "amd64 arm64" (default: "amd64 arm64")
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${1:-$ROOT/dist/linux}"
NFPM="${NFPM_BIN:-nfpm}"
ARCHES="${ARCHES:-amd64 arm64}"

command -v "$NFPM" >/dev/null 2>&1 || {
  echo "ERROR: nfpm not found (install from https://nfpm.goreleaser.com or set NFPM_BIN)." >&2
  exit 1
}

VERSION="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*([^[:space:]#]+).*/\1/p' "$ROOT/version.properties" | head -n 1)"
mkdir -p "$OUT_DIR"

GRADLE_FLAGS=(--stacktrace --no-configuration-cache)
if [ -n "${GRADLE_EXTRA_ARGS:-}" ]; then
  # shellcheck disable=SC2206
  GRADLE_FLAGS+=(${GRADLE_EXTRA_ARGS})
fi

cd "$ROOT"
./scripts/privacy-check.sh
./scripts/no-webxdc-check.sh

echo "=== 1/3 Building pure-musl :alpineApp:fatJar ==="
./gradlew :alpineApp:fatJar "${GRADLE_FLAGS[@]}"
ALPINE_JAR="$ROOT/alpineApp/build/libs/tpost-alpine-${VERSION}-all.jar"
test -f "$ALPINE_JAR" || { echo "ERROR: missing $ALPINE_JAR" >&2; exit 1; }

export TPOST_VERSION="$VERSION"
export TPOST_ALPINE_JAR="$ALPINE_JAR"

TMP_CFG_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_CFG_DIR"' EXIT

render_nfpm_config() {
  local tmpl="$1"
  local out="$2"
  sed \
    -e "s|\${TPOST_VERSION}|${TPOST_VERSION}|g" \
    -e "s|\${TPOST_ARCH}|${TPOST_ARCH}|g" \
    -e "s|\${TPOST_STAGE_DIR}|${TPOST_STAGE_DIR}|g" \
    -e "s|\${TPOST_ALPINE_JAR}|${TPOST_ALPINE_JAR}|g" \
    "$tmpl" > "$out"
}

for arch in $ARCHES; do
  case "$arch" in
    amd64)
      DESKTOP_ARCH="linux-x64"
      RPM_ARCH="x86_64"
      APK_ARCH="x86_64"
      ;;
    arm64)
      DESKTOP_ARCH="linux-arm64"
      RPM_ARCH="aarch64"
      APK_ARCH="aarch64"
      ;;
    *)
      echo "ERROR: unsupported arch '$arch' (expected amd64 or arm64)" >&2
      exit 1
      ;;
  esac

  echo "=== 2/3 Staging :desktopApp for $DESKTOP_ARCH ($arch) ==="
  ./gradlew :desktopApp:stageLinuxDist "-PdesktopArch=$DESKTOP_ARCH" "${GRADLE_FLAGS[@]}"
  STAGE_DIR="$ROOT/desktopApp/build/linux-stage/$DESKTOP_ARCH/lib"
  test -d "$STAGE_DIR" || { echo "ERROR: missing $STAGE_DIR" >&2; exit 1; }

  export TPOST_ARCH="$arch"
  export TPOST_STAGE_DIR="$STAGE_DIR"

  DESKTOP_CFG="$TMP_CFG_DIR/nfpm-desktop-${arch}.yaml"
  ALPINE_CFG="$TMP_CFG_DIR/nfpm-alpine-${arch}.yaml"
  render_nfpm_config "$ROOT/packaging/nfpm-desktop.yaml" "$DESKTOP_CFG"
  render_nfpm_config "$ROOT/packaging/nfpm-alpine.yaml" "$ALPINE_CFG"

  echo "=== 3/3 Packaging .deb, .rpm, and Alpine .apk for $arch ==="
  "$NFPM" package -f "$DESKTOP_CFG" -p deb \
    --target "$OUT_DIR/tpost_${VERSION}_${arch}.deb"
  "$NFPM" package -f "$DESKTOP_CFG" -p rpm \
    --target "$OUT_DIR/tpost-${VERSION}-1.${RPM_ARCH}.rpm"
  "$NFPM" package -f "$ALPINE_CFG" -p apk \
    --target "$OUT_DIR/tpost-alpine-${VERSION}-r0.${APK_ARCH}.apk"
done

(cd "$OUT_DIR" && sha256sum *.deb *.rpm *.apk > SHA256SUMS.txt)
echo ""
echo "=== Linux Packaging Matrix Complete: $OUT_DIR ==="
ls -lh "$OUT_DIR"
cat "$OUT_DIR/SHA256SUMS.txt"
