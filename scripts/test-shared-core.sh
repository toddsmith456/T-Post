#!/usr/bin/env bash
#
# test-shared-core.sh — Fast, pure-JVM verification of the `:shared-core` KMP module
# (requires ZERO Android SDK; runs identically on Debian, Fedora, macOS, and Alpine musl).
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

./scripts/privacy-check.sh
./scripts/no-webxdc-check.sh
./gradlew :shared-core:jvmTest --stacktrace --no-configuration-cache "$@"
