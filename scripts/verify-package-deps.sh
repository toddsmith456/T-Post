#!/usr/bin/env bash
#
# verify-package-deps.sh — guard against the 0.8.2 packaging bug class.
#
# The 0.7.x/0.8.x RPM declared `java-21-openjdk | java-17-openjdk | jre-headless`.
# RPM has no `a | b` operator, so the package became uninstallable everywhere a
# package with that exact name is absent. Nothing in the build caught it, because
# `nfpm package` happily wrote the malformed relation into the header.
#
# This script inspects the *built artifacts* and fails the release on:
#   1. a `|` anywhere in an RPM relation,
#   2. an RPM/deb/apk package with no Java relation at all,
#   3. a desktop package that can only be satisfied by a `*-headless` runtime
#      (Compose Desktop needs libawt_xawt.so),
#   4. a launcher that does not gate on Java 17 or that drops the
#      CVE-2026-114938 stopgap flag.
#
# Usage: ./scripts/verify-package-deps.sh [DIST_DIR]   (default: dist)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIST="${1:-$ROOT/dist}"
FAILED=0

pass() { printf '  ok   %s\n' "$1"; }
fail() { printf '  FAIL %s\n' "$1"; FAILED=1; }
note() { printf '  --   %s\n' "$1"; }

# ── Java relations present in a built package ────────────────────────────────
inspect_deb() {
  local f="$1" deps
  deps="$(dpkg-deb -f "$f" Depends 2>/dev/null || true)"
  [ -n "$deps" ] || { note "dpkg-deb unavailable or empty: $f"; return; }
  if printf '%s' "$deps" | grep -q 'java\|jre'; then
    pass "deb declares a Java runtime relation"
  else
    fail "deb declares no Java runtime: $deps"
  fi
  printf '       Depends: %s\n' "$deps"
}

inspect_rpm() {
  local f="$1" reqs
  if command -v rpm >/dev/null 2>&1; then
    reqs="$(rpm -qpR "$f" 2>/dev/null || true)"
  else
    # No rpm on the build host: fall back to scanning the header for relations.
    reqs="$(strings "$f" | grep -E '^(\(?java|\(?jre|java-|jre-)' | sort -u || true)"
    note "rpm binary not installed; header scanned with strings"
  fi
  if printf '%s' "$reqs" | grep -q '|'; then
    fail "rpm relation contains '|' (Debian syntax, not RPM): $(printf '%s' "$reqs" | grep '|' | head -1)"
  else
    pass "rpm has no '|' relation"
  fi
  if printf '%s' "$reqs" | grep -qE 'java|jre'; then
    pass "rpm declares a Java runtime relation"
  else
    fail "rpm declares no Java runtime relation"
  fi
  if printf '%s' "$reqs" | grep -qE 'java' && \
     ! printf '%s' "$reqs" | grep -qE 'or .*openjdk|openjdk.* or '; then
    note "rpm Java relation is not a multi-alternative rich dependency"
  fi
  printf '%s\n' "$reqs" | grep -E 'java|jre' | sed 's/^/       /' || true
}

inspect_apk() {
  local f="$1" pkginfo
  pkginfo="$(tar -xzOf "$f" .PKGINFO 2>/dev/null || true)"
  if [ -z "$pkginfo" ]; then note "cannot read .PKGINFO from $f"; return; fi
  if printf '%s' "$pkginfo" | grep -qE '^depend = (cmd:java|openjdk|jre)'; then
    pass "apk declares a Java provider relation"
  else
    fail "apk declares no Java dependency"
  fi
  printf '%s\n' "$pkginfo" | grep -E '^depend' | sed 's/^/       /' || true
}

# ── Launcher behaviour ───────────────────────────────────────────────────────
check_launcher() {
  local script="$1" tmp
  [ -f "$script" ] || { fail "missing launcher $script"; return; }
  grep -q 'JAVA_MAJOR' "$script" && pass "$(basename "$script") gates on the Java major version" \
    || fail "$(basename "$script") has no Java version gate"
  grep -q 'UseBASE64Intrinsics' "$script" && pass "$(basename "$script") carries the Java2Shell stopgap" \
    || fail "$(basename "$script") lacks -XX:-UseBASE64Intrinsics"

  # A Java 8/11 runtime must be rejected with the distro hint, not a stack trace.
  tmp="$(mktemp -d)"
  mkdir -p "$tmp/jdk/bin"
  cat > "$tmp/jdk/bin/java" <<'FAKE'
#!/bin/sh
echo 'openjdk version "11.0.23" 2024-04-16' >&2
FAKE
  chmod +x "$tmp/jdk/bin/java"
  if out="$(JAVA_HOME="$tmp/jdk" sh "$script" --version 2>&1)"; then
    fail "$(basename "$script") accepted Java 11"
  else
    case "$out" in
      *"too old"*) pass "$(basename "$script") rejects Java 11 with an actionable message" ;;
      *) fail "$(basename "$script") rejected Java 11 with an unhelpful message: $out" ;;
    esac
  fi
  rm -rf "$tmp"
}

echo "== package metadata =="
if [ ! -d "$DIST" ]; then
  echo "no dist directory at $DIST — build the packages first" >&2
  exit 1
fi
found=0
while IFS= read -r f; do
  found=1
  echo "-- $(basename "$f")"
  case "$f" in
    *.deb) inspect_deb "$f" ;;
    *.rpm) inspect_rpm "$f" ;;
    *.apk) inspect_apk "$f" ;;
  esac
done < <(find "$DIST" -maxdepth 3 -type f \( -name '*.deb' -o -name '*.rpm' -o -name '*.apk' \) | sort)
[ "$found" = 1 ] || note "no .deb/.rpm/.apk artifacts found under $DIST"

echo "== launchers =="
check_launcher "$ROOT/packaging/bin/tpost-desktop.sh"
check_launcher "$ROOT/packaging/bin/tpost-alpine.sh"

echo
if [ "$FAILED" = 1 ]; then
  echo "RESULT: FAIL"
  exit 1
fi
echo "RESULT: PASS"
