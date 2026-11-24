#!/usr/bin/env bash
#
# build-android-matrix.sh — Build & verify the complete Phase 1 Android APK matrix:
#   1. direct release (universal + arm64-v8a + armeabi-v7a + x86_64 + x86)
#   2. fdroid release (universal, verified ZERO REQUEST_INSTALL_PACKAGES)
#   3. direct beta    (universal, side-by-side package social.tpost.beta) [optional via INCLUDE_BETA=1]
#
# Usage:
#   ./scripts/build-android-matrix.sh [OUT_DIR]
#
# Environment variables:
#   KEYSTORE_PATH / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD
#   EXPECTED_CERT_SHA256  (optional: assert signer SHA-256 matches)
#   MINIFY_RELEASE=true   (optional: build with -PminifyRelease=true)
#   INCLUDE_BETA=1        (optional: also assemble directBeta universal APK)
#   SKIP_LINT=1           (default 1 on small hosts: skips lintVital OOM-prone tasks)
#   GRADLE_EXTRA_ARGS     (optional: e.g. "--no-daemon --max-workers=1")
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${1:-$ROOT/dist}"
mkdir -p "$OUT_DIR"

VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*([^[:space:]#]+).*/\1/p' "$ROOT/version.properties" | head -n 1)"
MINIFY="${MINIFY_RELEASE:-false}"
INCLUDE_BETA="${INCLUDE_BETA:-0}"
SKIP_LINT="${SKIP_LINT:-1}"
EXPECTED_CERT="${EXPECTED_CERT_SHA256:-}"

GRADLE_FLAGS=(--stacktrace --no-configuration-cache)
if [ "$MINIFY" = "true" ]; then
  GRADLE_FLAGS+=("-PminifyRelease=true")
fi
if [ "$SKIP_LINT" = "1" ]; then
  GRADLE_FLAGS+=(-x lintVitalDirectRelease -x lintVitalAnalyzeDirectRelease -x lintVitalReportDirectRelease)
  GRADLE_FLAGS+=(-x lintVitalFdroidRelease -x lintVitalAnalyzeFdroidRelease -x lintVitalReportFdroidRelease)
  GRADLE_FLAGS+=(-x lintVitalDirectBeta -x lintVitalAnalyzeDirectBeta -x lintVitalReportDirectBeta)
fi
if [ -n "${GRADLE_EXTRA_ARGS:-}" ]; then
  # shellcheck disable=SC2206
  GRADLE_FLAGS+=(${GRADLE_EXTRA_ARGS})
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_ROOT" ] && [ -f "$ROOT/local.properties" ]; then
  SDK_ROOT="$(sed -nE 's/^sdk\.dir=(.*)/\1/p' "$ROOT/local.properties" | head -n 1)"
fi
BUILD_TOOLS_DIR="$(find "$SDK_ROOT/build-tools" -maxdepth 1 -mindepth 1 -type d | sort -V | tail -n 1)"
APKSIGNER="$BUILD_TOOLS_DIR/apksigner"
ZIPALIGN="$BUILD_TOOLS_DIR/zipalign"
AAPT2="$BUILD_TOOLS_DIR/aapt2"

cd "$ROOT"
./scripts/privacy-check.sh
./scripts/no-webxdc-check.sh
./scripts/verify-release-version.sh

echo "=== Building directRelease (universal + ABI splits) ==="
./gradlew :app:assembleDirectRelease "${GRADLE_FLAGS[@]}"

echo "=== Building fdroidRelease (reproducible FOSS universal) ==="
./gradlew :app:assembleFdroidRelease -PenableAbiSplits=true "${GRADLE_FLAGS[@]}"

if [ "$INCLUDE_BETA" = "1" ]; then
  echo "=== Building directBeta (side-by-side social.tpost.beta) ==="
  ./gradlew :app:assembleDirectBeta "${GRADLE_FLAGS[@]}"
fi

SUFFIX=""
[ "$MINIFY" = "true" ] && SUFFIX="-slim"

copy_and_verify() {
  local src="$1"
  local dst_name="$2"
  local expected_pkg="$3"
  local forbid_install_perm="$4"

  [ -f "$src" ] || { echo "ERROR: Missing expected APK: $src" >&2; exit 1; }
  local dst="$OUT_DIR/$dst_name"
  cp "$src" "$dst"

  echo "--- Verifying $dst_name ---"
  "$ZIPALIGN" -c -v 4 "$dst" >/dev/null
  local sig_out
  sig_out="$("$APKSIGNER" verify --verbose --print-certs "$dst")"
  echo "$sig_out" | grep -q 'Verified using v2 scheme (APK Signature Scheme v2): true'
  echo "$sig_out" | grep -q 'Verified using v3 scheme (APK Signature Scheme v3): true'

  if [ -n "$EXPECTED_CERT" ]; then
    echo "$sig_out" | grep -iq "Signer #1 certificate SHA-256 digest: $EXPECTED_CERT" || {
      echo "ERROR: Signer cert mismatch for $dst_name" >&2
      exit 1
    }
  fi

  local badging perms
  badging="$("$AAPT2" dump badging "$dst")"
  echo "$badging" | grep -q "package: name='$expected_pkg'" || {
    echo "ERROR: Expected package $expected_pkg in $dst_name" >&2
    exit 1
  }

  perms="$("$AAPT2" dump permissions "$dst")"
  if echo "$perms" | grep -Eq 'android\.permission\.(BLUETOOTH_SCAN|BLUETOOTH_CONNECT|BLUETOOTH_ADVERTISE|NEARBY_WIFI_DEVICES|UWB_RANGING)'; then
    echo "ERROR: Forbidden nearby-device permission in $dst_name" >&2
    exit 1
  fi
  if [ "$forbid_install_perm" = "1" ] && echo "$perms" | grep -q 'android\.permission\.REQUEST_INSTALL_PACKAGES'; then
    echo "ERROR: F-Droid APK $dst_name must NOT contain REQUEST_INSTALL_PACKAGES" >&2
    exit 1
  fi

  local vcode
  vcode="$(echo "$badging" | sed -nE "s/.*versionCode='([0-9]+)'.*/\1/p" | head -n 1)"
  echo "OK: $dst_name (pkg=$expected_pkg, versionCode=$vcode, size=$(du -h "$dst" | cut -f1))"
}

DIRECT_DIR="$ROOT/app/build/outputs/apk/direct/release"
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  copy_and_verify \
    "$DIRECT_DIR/app-direct-${abi}-release.apk" \
    "T-Post-${VERSION_NAME}-direct-${abi}${SUFFIX}-release.apk" \
    "social.tpost" \
    0
done

FDROID_DIR="$ROOT/app/build/outputs/apk/fdroid/release"
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  copy_and_verify \
    "$FDROID_DIR/app-fdroid-${abi}-release.apk" \
    "T-Post-${VERSION_NAME}-fdroid-${abi}${SUFFIX}-release.apk" \
    "social.tpost" \
    1
done

if [ "$INCLUDE_BETA" = "1" ]; then
  BETA_DIR="$ROOT/app/build/outputs/apk/direct/beta"
  copy_and_verify \
    "$BETA_DIR/app-direct-arm64-v8a-beta.apk" \
    "T-Post-${VERSION_NAME}-beta-arm64-v8a${SUFFIX}.apk" \
    "social.tpost.beta" \
    0
fi

(cd "$OUT_DIR" && sha256sum T-Post-"${VERSION_NAME}"-*.apk > SHA256SUMS.txt)
echo ""
echo "=== Matrix Build Complete: $OUT_DIR ==="
cat "$OUT_DIR/SHA256SUMS.txt"
