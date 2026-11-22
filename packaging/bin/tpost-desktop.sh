#!/bin/sh
set -eu
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
  JAVA_BIN="java"
fi
exec "$JAVA_BIN" \
  -Dawt.useSystemAAFontSettings=on \
  -Dswing.aatext=true \
  -cp "/usr/lib/tpost/lib/*" \
  social.tbone.desktop.DesktopMainKt "$@"
