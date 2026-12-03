#!/bin/sh
# T-Post Alpine daemon launcher.
#
# The package depends on `cmd:java` (any JRE provider) rather than a hard-coded
# openjdkNN package, so this script verifies the version it actually got and adds
# the CVE-2026-114938 stopgap. The daemon is a loopback HTTP server that decodes
# attacker-influenced Base64 behind a bearer token, which is exactly the shape the
# Java2Shell primitive wants; keep the flag until the runtime is >= 21.0.13.1.
# Set TPOST_NO_BASE64_WORKAROUND=1 to opt out.
set -eu

JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$JAVA_BIN" >/dev/null 2>&1 || JAVA_BIN=java

if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
  echo "tpost-alpine: no Java runtime found. Install one with: apk add openjdk21-jre-headless" >&2
  exit 1
fi

JAVA_VER="$("$JAVA_BIN" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
JAVA_MAJOR="${JAVA_VER%%[!0-9]*}"

if [ -z "$JAVA_MAJOR" ] || [ "$JAVA_MAJOR" -lt 17 ]; then
  echo "tpost-alpine: Java $JAVA_VER is too old; T-Post needs Java 17 or newer." >&2
  echo "  apk add openjdk21-jre-headless   (or openjdk17-jre-headless)" >&2
  exit 1
fi

BASE64_FLAG=""
if [ "${TPOST_NO_BASE64_WORKAROUND:-0}" != "1" ]; then
  BASE64_FLAG="-XX:-UseBASE64Intrinsics"
fi

exec "$JAVA_BIN" \
  $BASE64_FLAG \
  -Djava.awt.headless=true \
  -jar /usr/share/tpost/tpost-alpine.jar "$@"
