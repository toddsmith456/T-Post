#!/bin/sh
set -eu
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
  JAVA_BIN="java"
fi
exec "$JAVA_BIN" \
  -Djava.awt.headless=true \
  -jar /usr/share/tpost/tpost-alpine.jar "$@"
