#!/usr/bin/env bash
#
# no-webxdc-check.sh — hard guarantee: T-Post carries no webxdc integration.
#
# T-Post is a fork of T-Bone XDC whose defining change is that the webxdc
# feature was removed from the app *and* from the code. This gate fails if any
# piece of it comes back: sources, tests, docs, resources, Gradle flags or
# NIP-DC event kinds.
#
# Run locally:   ./scripts/no-webxdc-check.sh
# CI runs it on every PR and every release build (.github/workflows/privacy.yml).
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FAIL=0

say()  { printf '%s\n' "$*"; }
fail() { printf 'NO-WEBXDC-CHECK FAILED: %s\n' "$*"; FAIL=1; }
pass() { printf 'ok: %s\n' "$*"; }

# 1. No webxdc source directories may exist.
say "== 1/3 webxdc source directories =="
for d in "$ROOT/app/src/main/kotlin/social/tbone/webxdc" \
         "$ROOT/app/src/main/kotlin/social/tbone/ui/toolbox/webxdc" \
         "$ROOT/app/src/test/kotlin/social/tbone/webxdc"; do
    if [ -e "$d" ]; then fail "directory present: ${d#"$ROOT"/}"; fi
done
[ "$FAIL" -eq 0 ] && pass "no webxdc source directories"

# 2. No webxdc identifiers anywhere in the shipped sources, resources, Gradle
#    files or docs. The gate script itself and this doc mention the word on
#    purpose, so they are excluded.
say "== 2/3 webxdc identifiers in code, resources and Gradle config =="
MATCHES=$(grep -r -n -i -E 'webxdc|\.xdc\b|xdcCustomTools|XdcModels|XdcRepository|LauncherXdc' \
    "$ROOT/app/src" "$ROOT/app/build.gradle.kts" "$ROOT/shared-core/src" "$ROOT/shared-core/build.gradle.kts" "$ROOT/desktopApp/src" "$ROOT/desktopApp/build.gradle.kts" "$ROOT/alpineApp/src" "$ROOT/alpineApp/build.gradle.kts" "$ROOT/gradle" "$ROOT/docs" \
    --include='*.kt' --include='*.xml' --include='*.kts' --include='*.toml' \
    --include='*.md' --include='*.pro' --include='*.json' \
    2>/dev/null \
    | grep -v 'scripts/no-webxdc-check.sh' \
    | grep -v 'docs/PRIVACY.md' \
    | grep -v 'docs/RELEASE.md' \
    || true)
if [ -n "$MATCHES" ]; then
    printf '%s\n' "$MATCHES"
    fail "webxdc identifiers found (see lines above)"
fi
[ "$FAIL" -eq 0 ] && pass "no webxdc identifiers"

# 3. NIP-DC event kinds must not be declared.
say "== 3/3 NIP-DC event kinds =="
if grep -n -E 'WEBXDC_UPDATE|WEBXDC_REALTIME|4932|20932' \
    "$ROOT/shared-core/src/jvmMain/kotlin/social/tbone/nostr/EventKind.kt" \
    "$ROOT/app/src/main/kotlin/social/tbone/nostr/EventKind.kt" 2>/dev/null; then
    fail "NIP-DC event kinds declared in EventKind.kt"
fi
[ "$FAIL" -eq 0 ] && pass "no NIP-DC event kinds"

printf '\n'
if [ "$FAIL" -ne 0 ]; then
    printf 'no-webxdc-check: FAILED\n'
    exit 1
fi
printf 'no-webxdc-check: PASSED\n'
