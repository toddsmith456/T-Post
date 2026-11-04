# Contributing to T-Post

Small project, simple rules. The non-negotiable one: **privacy first**.

## Workflow

1. Branch from `main`: `git checkout -b feat/my-thing`
2. Code. Keep the fork-only edits intact (see below).
3. Run checks:
   ```bash
   ./scripts/privacy-check.sh    # REQUIRED — must pass
   ./scripts/no-webxdc-check.sh  # REQUIRED — must pass
   ./gradlew :app:assembleDebug  # if you have the Android SDK
   ```
4. Update `CHANGELOG.md` under `[Unreleased]`.
5. PR or direct commit to `main`, then release per `docs/RELEASE.md`.

## Do not break these (fork identity)

- `applicationId = "social.tpost"` in `app/build.gradle.kts` — this is
  what keeps the app side-by-side with T-Bone (`social.tbone`) and the T-Bone
  fork (`social.tbone.fork`). Never change it back to `social.tbone`.
- `namespace = "social.tbone"` — generated-code package; leave it unless you
  also rename all `social.tbone.*` Kotlin packages and imports.
- Kept T-Bone files are **direct copies** of v0.5.3. When editing them, keep
  changes minimal and note them in `FORK.md` so future upstream diffs are easy.

## Privacy rules (hard)

Read `docs/PRIVACY.md` before adding **any** dependency, permission, or
network call. Summary: no Google services, no Firebase, no analytics/crash/
tracking SDKs, no location/SMS/contacts permissions, no telemetry, keys never
leave the signer. PRs adding a dependency/permission/network call must explain
why they comply.

## Scope

T-Post is deliberately minimal: **Blossom is the only feature**, plus the
privacy toolbox that guards it. Three things are permanent:

- No mini-app runtime (no WebView-based app player) may be added back. Run
  `./scripts/no-webxdc-check.sh`; CI runs it too.
- The MEDIA tab stays the landing screen. There is no timeline and no note
  composer to fall back to: files go to Blossom and you copy the link.

## License

MIT — same as upstream T-Bone. Every contribution is MIT-licensed. Keep `LICENSE`
and copyright notices intact.
