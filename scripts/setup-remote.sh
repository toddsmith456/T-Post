#!/usr/bin/env bash
#
# setup-remote.sh — point this fork at its git-over-nostr (ngit) remote and push.
#
# Usage: ./scripts/setup-remote.sh <owner-npub> [relay-host] [identifier]
#   e.g. ./scripts/setup-remote.sh npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8 relay.ngit.dev T-Bone-XDC-
#
# Requires ngit's git-remote-nostr helper on PATH (https://gitworkshop.dev/ngit).
#
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: $0 <owner-npub> [relay-host] [identifier]"
  exit 2
fi
NPUB="$1"
RELAY="${2:-relay.ngit.dev}"
IDENT="${3:-T-Bone-XDC-}"
URL="nostr://${NPUB}/${RELAY}/${IDENT}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if ! command -v git-remote-nostr >/dev/null 2>&1; then
  echo "warning: git-remote-nostr not found on PATH — install ngit first:"
  echo "  https://gitworkshop.dev/ngit"
fi

if git remote get-url origin >/dev/null 2>&1; then
  echo "origin already set to: $(git remote get-url origin)"
  read -r -p "Replace it with $URL? [y/N] " ans
  if [ "${ans:-N}" != "y" ] && [ "${ans:-N}" != "Y" ]; then
    echo "Aborted. (Remove manually: git remote remove origin)"
    exit 1
  fi
  git remote set-url origin "$URL"
else
  git remote add origin "$URL"
fi

git branch -M main
echo ""
echo "Remote set. Pushing main (your nostr key must be a maintainer of $URL)..."
git push -u origin main
echo ""
echo "Done. Browse the repo: https://gitworkshop.dev/${NPUB}/${RELAY}/${IDENT}"
echo "Next: create your first release tag to test CI (if mirrored to GitHub):"
echo "  git tag v0.1.0 && git push origin v0.1.0"
