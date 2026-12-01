#!/usr/bin/env bash
#
# publish-zapstore.sh — publish a signed T-Post APK to zapstore.dev.
#
# Zapstore (zsp v2) needs three things this script makes sure of before it spends
# a publish attempt:
#   1. the APK is the arm64-v8a release APK for the version in version.properties;
#   2. it carries the T-Post release certificate (a claim binds exactly one cert);
#   3. its versionCode is higher than the one already on the relay.
# The publish itself is then a single `zsp publish`, which is idempotent and
# reports `pending` while the catalog relay runs its own checks.
#
# Usage:
#   SIGN_WITH='bunker://…' ./scripts/publish-zapstore.sh [APK]
#   SIGN_WITH='nsec1…'     ./scripts/publish-zapstore.sh dist/zapstore/T-Post-0.8.4-…apk
#
# Environment:
#   SIGN_WITH            required — bunker:// (recommended) or nsec1… The identity
#                        that owns the app's claim, i.e. the T-Post profile. Never a
#                        borrowed or build-host key: the claim is the listing's
#                        developer identity.
#   ZAPSTORE_OWNER_NPUB  npub that must own the claim (default: the T-Post profile)
#   HOTBOX_SOCKET/PIN    optional — lets zsp create/renew the NIP-C1 claim
#   EXPECTED_CERT_SHA256 override for the certificate check
#   SKIP_PUBLISH=1       run every check, then stop (for CI rehearsal)
#
# The claim that authorises publishing expires (two years) and is renewed by
# re-running the zsp wizard or by publishing with hotbox; ordinary releases only
# need SIGN_WITH. See docs/reviews/2026-11-21-zapstore-publishing.md.

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEFAULT_EXPECTED_CERT="7b6945b78f744b976026fe9a680e39aa0d92a68fc41d06ca3a512f79974474f7"
EXPECTED_CERT="${EXPECTED_CERT_SHA256:-$DEFAULT_EXPECTED_CERT}"
# The T-Post profile: the repository owner, and the only key that may claim this app.
# A listing published from any other key is the wrong listing even when it verifies —
# that mistake has been made once and had to be retracted with kind 5 deletions.
DEFAULT_OWNER_NPUB="npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8"
OWNER_NPUB="${ZAPSTORE_OWNER_NPUB:-$DEFAULT_OWNER_NPUB}"

die() { echo "publish-zapstore: $*" >&2; exit 1; }
info() { echo "publish-zapstore: $*"; }

VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*([^[:space:]#]+).*/\1/p' "$ROOT/version.properties" | head -n 1)"
VERSION_CODE="$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' "$ROOT/version.properties" | head -n 1)"
[ -n "$VERSION_NAME" ] && [ -n "$VERSION_CODE" ] || die "version.properties is missing versionName/versionCode"

APK="${1:-$ROOT/app/build/outputs/apk/direct/release/app-direct-arm64-v8a-release.apk}"
# zsp publishes the arm64-v8a APK, whose versionCode is `versionCode * 10 + 2`
# (see the per-ABI offsets in app/build.gradle.kts); the universal APK uses +0.
EXPECTED_CODE="${ZAPSTORE_ABI_OFFSET:-2}"
EXPECTED_CODE=$(( VERSION_CODE * 10 + EXPECTED_CODE ))
[ -f "$APK" ] || die "APK not found: $APK
Build it with: ./gradlew :app:assembleDirectRelease
Elsewhere: download the released arm64-v8a APK and pass its path."

command -v zsp >/dev/null || die "zsp is not on PATH — install zsp v2 (github.com/zapstore/zsp/releases)"

info "APK:     $APK"
info "version: $VERSION_NAME (versionCode $VERSION_CODE → APK $EXPECTED_CODE)"

# ── 1. The APK zsp will accept: arm64-v8a, this version, this certificate ─────
CHECK_JSON="$(zsp check "$APK")"
python3 - "$CHECK_JSON" "$VERSION_NAME" "$EXPECTED_CODE" "$EXPECTED_CERT" <<'PY'
import json, sys
doc = json.loads(sys.argv[1])
apk = doc.get("apk") or {}
want_name, want_code, want_cert = sys.argv[2], int(sys.argv[3]), sys.argv[4].lower()
problems = []
if apk.get("app_id") != "social.tpost":
    problems.append(f"package is {apk.get('app_id')!r}, expected 'social.tpost'")
if apk.get("version_code") != want_code:
    problems.append(
        f"versionCode is {apk.get('version_code')}, expected {want_code} "
        f"(version.properties x10 + ABI offset)"
    )
if apk.get("version_name") != want_name:
    problems.append(f"versionName is {apk.get('version_name')!r}, version.properties says {want_name!r}")
if (apk.get("certificate_hash") or "").lower() != want_cert:
    problems.append(f"certificate is {apk.get('certificate_hash')}, expected {want_cert}")
# A lower or equal versionCode is refused by the relay; --overwrite-release is the
# only way past an equal one and it should never be used for a real release.
published = doc.get("published_version_code") or 0
if want_code <= published:
    problems.append(f"versionCode {want_code} is not greater than the published {published}")
proof_owner = (doc.get("proof") or {}).get("owner")
listed = doc.get("listed")
print("publish-zapstore: listing state: listed=%s proof=%s published_code=%s" % (
    listed, proof_owner, published))

# The claim decides who T-Post's developer identity on Zapstore is. Publishing a
# release under a claim that names a different profile is the wrong listing, so
# refuse it unless the owner is explicitly overridden.
if proof_owner and want_owner and proof_owner != want_owner:
    problems.append(
        f"the claim is owned by {proof_owner}, not by {want_owner} — "
        f"re-claim with the T-Post profile (or set ZAPSTORE_OWNER_NPUB to acknowledge)"
    )
# No claim yet means the keystore work has not been done. Publishing first would
# spend an attempt on a release the relay is required to refuse.
if not proof_owner:
    problems.append(
        "no active NIP-C1 claim for this certificate — run `zsp` (the wizard) once "
        "with the release keystore and the T-Post profile, then re-run this script"
    )
if problems:
    print("publish-zapstore: refusing to publish:", file=sys.stderr)
    for p in problems:
        print("  - " + p, file=sys.stderr)
    sys.exit(1)
PY

if [ "${SKIP_PUBLISH:-0}" = "1" ]; then
  info "SKIP_PUBLISH=1 — checks passed, not publishing."
  exit 0
fi

# ── 2. Publish ───────────────────────────────────────────────────────────────
[ -n "${SIGN_WITH:-}" ] || die "SIGN_WITH is not set (bunker://… or nsec1…). It is the identity that owns the claim."

COMMIT="$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || true)"
ARGS=(publish --quiet --skip-preview -s "$APK")
[ -n "$COMMIT" ] && ARGS+=(--commit "$COMMIT")

info "publishing… (the relay answers 'pending' while it verifies the APK)"
set +e
OUT="$(zsp "${ARGS[@]}" 2>&1)"
RC=$?
set -e
echo "$OUT"

if [ $RC -ne 0 ]; then
  die "zsp exited $RC — run 'zsp check' for the reason"
fi
case "$OUT" in
  *'"status":"pending"'*|*'"status": "pending"'*) info "accepted: pending relay verification (~2–5 min)" ;;
  *'"status":"published"'*|*'"status": "published"'*) info "published" ;;
  *) info "zsp returned an unexpected shape — run 'zsp check'" ;;
esac
info "follow up with: zsp check -s '$APK'   (listed + proof)"
