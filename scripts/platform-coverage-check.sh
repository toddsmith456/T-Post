#!/usr/bin/env bash
#
# platform-coverage-check.sh — fail builds that introduce a feature area
# that does not apply to all the operating systems T-Post ships to, unless
# docs/platform-coverage.md contains a logical reason that it is exclusive
# to a certain platform (android-only vs desktop, by OS version, ...).
#
# Run locally:   bash scripts/platform-coverage-check.sh
# CI runs it on PRs and every release build (see .github/workflows/).
#
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MANIFEST="$ROOT/docs/platform-coverage.md"
FAIL=0

say()  { printf '%s\n' "$*"; }
fail() { printf 'PLATFORM-COVERAGE FAILED: %s\n' "$*"; FAIL=1; }
pass() { printf 'ok: %s\n' "$*"; }

# ── Base: what "newly added" means ──────────────────────────────────────────
# CI (PRs): diff against the merge-base with the target branch.
# Releases / local: diff against the last release tag before the current one.
BASE="${PLATFORM_COVERAGE_BASE:-}"
if [ -z "$BASE" ] && [ -n "${GITHUB_BASE_REF:-}" ]; then
  BASE="$(git -C "$ROOT" merge-base HEAD "origin/${GITHUB_BASE_REF}" 2>/dev/null)"
  if [ -z "$BASE" ]; then
    BASE="$(git -C "$ROOT" merge-base HEAD "${GITHUB_BASE_REF}" 2>/dev/null)"
  fi
fi
if [ -z "$BASE" ]; then
  # Latest release tag that is not HEAD itself (a tagged release build), then
  # fall back to the repo root commit.
  BASE="$(git -C "$ROOT" describe --tags --abbrev=0 HEAD^ 2>/dev/null || true)"
fi
if [ -z "$BASE" ]; then
  BASE="$(git -C "$ROOT" rev-list --max-parents=0 HEAD | tail -n 1)"
fi
say "== base: $BASE =="

# ── Collect newly-added files in platform-specific roots ────────────────────
# Status letters: A = added, ? = untracked. Others (M, D, R...) are changes to
# existing areas — not "newly added".
ADDED="$(cd "$ROOT" && {
  git diff --name-status "$BASE" -- \
    'app/src/main/kotlin/social/tbone' \
    'desktopApp/src/main/kotlin/social/tbone' \
    'alpineApp/src/main/kotlin/social/tbone' 2>/dev/null \
  | awk '$1 == "A" { print $2 }'
  git ls-files --others --exclude-standard -- \
    'app/src/main/kotlin/social/tbone' \
    'desktopApp/src/main/kotlin/social/tbone' \
    'alpineApp/src/main/kotlin/social/tbone' 2>/dev/null
} | sort -u || true)"

say "== added candidate files =="
[ -n "$ADDED" ] && echo "$ADDED" || say "(none)"

# Only keep files inside the very first feature area (the 4th path component,
# i.e. social/tbone/<area>/<file>).
AREAS="$(echo "$ADDED" | awk -F/ '
  NF >= 5 && $1 ~ /^(app|desktopApp|alpineApp)$/ {
    # path: <root>/src/main/kotlin/social/tbone/<area>/... or <root>/src/main/<area>/...
    if ($1 == "alpineApp") {
      for (i = 1; i <= NF; i++) if ($i == "social" && $(i+1) == "tbone") { print $(i+2); break }
    } else {
      for (i = 1; i <= NF; i++) if ($i == "social" && $(i+1) == "tbone") { print $(i+2); break }
    }
  }' | sort -u)"

say "== added feature areas =="
[ -n "$AREAS" ] && echo "$AREAS" || say "(none)"

if [ -z "$AREAS" ]; then
  pass "no new feature areas"
  exit 0
fi

# ── Parse the allow-list ─────────────────────────────────────────────────────
if [ ! -f "$MANIFEST" ]; then
  fail "docs/platform-coverage.md is missing (create it and list why the feature is exclusive)"
  exit 1
fi

declare -A REASON_FOR=()
declare -A SCOPE_FOR=()
current_feature=""
while IFS= read -r line || [ -n "$line" ]; do
  case "$line" in
    "## feature: "*)
      current_feature="${line#*## feature: }"
      current_feature="${current_feature# }"
      REASON_FOR["$current_feature"]=""
      SCOPE_FOR["$current_feature"]=""
      ;;
    "- scope:"*)
      SCOPE_FOR["$current_feature"]="${line#- scope: }"
      ;;
    "- reason:"*)
      REASON_FOR["$current_feature"]="${line#- reason: }"
      ;;
  esac
done < "$MANIFEST"

# ── Verdict ──────────────────────────────────────────────────────────────────
for area in $AREAS; do
  platform=""
  if echo "$ADDED" | grep -q "^app/src/"; then platform="android"; fi
  if echo "$ADDED" | grep -q "^desktopApp/src/"; then platform="desktop"; fi
  if echo "$ADDED" | grep -q "^alpineApp/src/"; then platform="alpine"; fi

  shared="$ROOT/shared-core/src/jvmMain/kotlin/social/tbone/$area"
  shared_present=0
  [ -d "$shared" ] && shared_present=1
  # Parent package may still cover this area (e.g. shared-core/jvmMain/kotlin/social/tbone/media).
  if [ "$shared_present" -eq 0 ]; then
    # fall back: any shared-core feature area literally named this area?
    [ -d "$ROOT/shared-core/src/jvmMain/kotlin/social/tbone/$area" ] && shared_present=1
  fi

  if [ "$shared_present" -eq 1 ]; then
    pass "area '$area' exists in shared-core — covered by every OS"
    continue
  fi

  reason="${REASON_FOR[$area]:-}"
  scope="${SCOPE_FOR[$area]:-}"
  if [ -z "$reason" ]; then
    fail "'$area' was added under $platform (not shared) but docs/platform-coverage.md has no entry with a reason"
    echo "   → add a '## feature: $area' section to docs/platform-coverage.md stating scope and a logical reason"
    echo "     (or move the area to shared-core so it applies to every OS)."
    continue
  fi

  # scope must name one of the platforms currently in play
  ok=0
  IFS=',' read -ra scopes <<< "$scope"
  for s in "${scopes[@]}"; do
    s="${s// /}"
    if [ "$s" = "android" ] || [ "$s" = "desktop" ] || [ "$s" = "alpine" ]; then ok=1; fi
  done
  if [ "$ok" -eq 0 ]; then
    fail "'$area' has a reason but scope '$scope' is not a platform (android|desktop|alpine)"
    continue
  fi
  pass "'$area' is exclusive to [$scope] — reason: $reason"
done

echo ""
if [ "$FAIL" -ne 0 ]; then
  say "RESULT: FAIL — platform-exclusive features need a logical reason in docs/platform-coverage.md, or move them to shared-core."
  exit 1
fi
say "RESULT: PASS — every new feature area is shared or has a documented reason."
