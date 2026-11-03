# Beta builds

The `beta` branch is a testing integration branch. Its beta build has Android
application ID `social.tbone.xdc.beta` and label `T-Bone XDC Beta`; production
remains `social.tbone.xdc`. They install side by side with separate app data.
Beta APKs are Actions artifacts, not GitHub Releases, so the production release
feed is unchanged. Do not point Obtanium's production source at beta artifacts
or publish beta APKs as normal GitHub Releases.

## Signing (required)

The beta workflow uses the existing `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, and `KEY_PASSWORD` repository Actions secrets described in
[RELEASE.md](RELEASE.md). Beta builds never fall back to debug signing.

## When a beta build runs

A push to `beta` whose commit message contains `[build beta]`, or a manual
`workflow_dispatch` of the **Beta APK** workflow.

## What it produces

`T-Bone-XDC-beta-<sha>.apk` + `SHA256SUMS.txt` uploaded as the
`T-Bone-XDC-beta-<run number>` Actions artifact (retained 90 days). The
workflow also builds and unit-tests the production release variant and checks
that both APKs carry the expected package names and signatures.
