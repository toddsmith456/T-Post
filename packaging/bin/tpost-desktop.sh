#!/bin/sh
# T-Post Desktop launcher.
#
# 0.8.3 replaced the bare `exec java …` of earlier releases for three reasons:
#
#  1. The package used to depend on `java-21-openjdk` by name, which does not exist
#     on every RPM distro. The dependency is now a rich dependency that accepts 17,
#     21 or 25 — so this script has to *check* the version it was given instead of
#     assuming the package manager enforced one.
#  2. A wrong JVM used to surface as `UnsupportedClassVersionError` with a stack
#     trace. It now prints the exact command for the user's distro.
#  3. CVE-2026-114938 ("Java2Shell") is a heap overflow in HotSpot's AVX-512 Base64
#     decoder. `-XX:-UseBASE64Intrinsics` disables the vulnerable intrinsic on any
#     JVM that has not been patched yet; it is cheap at T-Post's volumes and can be
#     dropped once the packaged runtime is known to be >= the fixed builds
#     (17.0.21.1 / 21.0.13.1 / 25.0.5.1). Set TPOST_NO_BASE64_WORKAROUND=1 to opt out.
set -eu

JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$JAVA_BIN" >/dev/null 2>&1 || JAVA_BIN=java

if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
  cat >&2 <<'EOF'
tpost: no Java runtime found.
T-Post needs Java 17 or newer. Install one of:
  Fedora / RHEL:   sudo dnf install java-21-openjdk
  openSUSE / SLES: sudo zypper install java-17-openjdk
  Debian/Ubuntu:   sudo apt install openjdk-21-jre
Or set JAVA_HOME to any JRE 17+ and run tpost again.
EOF
  exit 1
fi

JAVA_VER="$("$JAVA_BIN" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
JAVA_MAJOR="${JAVA_VER%%[!0-9]*}"          # "21.0.13" -> 21, "1.8.0_402" -> 1

if [ -z "$JAVA_MAJOR" ] || [ "$JAVA_MAJOR" -lt 17 ]; then
  cat >&2 <<EOF
tpost: Java $JAVA_VER is too old; T-Post needs Java 17 or newer.
  Fedora / RHEL:   sudo dnf install java-21-openjdk
  openSUSE / SLES: sudo zypper install java-17-openjdk
  Debian/Ubuntu:   sudo apt install openjdk-21-jre
  (found: $JAVA_BIN)
EOF
  exit 1
fi

# CVE-2026-114938 stopgap. Harmless on unaffected CPUs and on patched JVMs.
BASE64_FLAG=""
if [ "${TPOST_NO_BASE64_WORKAROUND:-0}" != "1" ] && [ "$JAVA_MAJOR" -ge 17 ]; then
  BASE64_FLAG="-XX:-UseBASE64Intrinsics"
fi

exec "$JAVA_BIN" \
  $BASE64_FLAG \
  -Dawt.useSystemAAFontSettings=on \
  -Dswing.aatext=true \
  -cp "/usr/lib/tpost/lib/*" \
  social.tbone.desktop.DesktopMainKt "$@"
