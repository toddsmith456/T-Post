# Releases

A pushed version tag (`v*`) triggers GitHub Actions to run the privacy check and tests, build the Android **release variant**, and publish one release APK with its SHA-256 checksum. Debug APKs are not built or attached to releases. Debug builds remain available locally for development.

> The workflows live under `.github/workflows/` and run where this repository is mirrored to GitHub. The canonical git host of this project is the ngit grasp server (`relay.ngit.dev`) — see [PUSH-GUIDE.md](PUSH-GUIDE.md).

## Version identity (single source of truth)

`version.properties` at the repository root holds the only release literals:

```properties
versionCode=1
versionName=0.1.0
```

`app/build.gradle.kts` reads those values into `versionCode`/`versionName`; Android generates `BuildConfig.VERSION_CODE` and `BuildConfig.VERSION_NAME` from them. No in-app screen hardcodes a separate release string. `scripts/verify-release-version.sh` runs on PRs and tagged builds; on `v*` tags it also requires `v<versionName>` to match exactly.

Use the helper for every release — it increments both values together:

```bash
./scripts/make-release.sh 0.2.0
```

## One-time setup: release signing key

Configure a stable signing key so users can install updates over an existing release. Without it, CI can still build the release variant, but it falls back to the runner's debug signing key; that is not a debug APK, but it is not a stable release identity.

Generate a key and encode it for GitHub Actions:

```bash
keytool -genkeypair -alias tbone-xdc -keyalg RSA -keysize 4096 \
  -validity 9125 -keystore xdc-release.jks
base64 -w0 xdc-release.jks > xdc-release.jks.b64   # Linux
# macOS: base64 -i xdc-release.jks | tr -d '\n' > xdc-release.jks.b64
```

In **GitHub → repository → Settings → Secrets and variables → Actions**, add:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | Contents of `xdc-release.jks.b64` |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias, such as `tbone-xdc` |
| `KEY_PASSWORD` | Key password |

Then pin the signing certificate so CI rejects a release signed by anything else: set the repository **variable** `RELEASE_CERT_SHA256` to the SHA-256 digest printed by the "Verify production signing identity" step of the first release build (or from `keytool -list -v -keystore xdc-release.jks`).

Keep the keystore and passwords backed up in a secure place. Never commit them. Local builds can use the same values in `local.properties` (which is git-ignored).

## Publish a release

1. Bump `version.properties` and stage release notes:
   ```bash
   ./scripts/make-release.sh 0.2.0
   ./scripts/verify-release-version.sh
   ```
2. Edit `CHANGELOG.md`, then commit `version.properties`, Gradle wiring, and release notes.
3. Create the matching annotated tag and push:
   ```bash
   git tag -a v0.2.0 -m "Release v0.2.0"
   git push origin main --tags
   ```
4. Check the **Release APK** workflow in GitHub Actions. When it succeeds, the GitHub Release contains:
   - `T-Bone-XDC-<version>-release.apk`
   - `SHA256SUMS.txt`

Verify the APK after downloading it:

```bash
sha256sum -c SHA256SUMS.txt
```

## What the release workflow does

1. **Privacy gate** — `scripts/privacy-check.sh`; the release aborts on failure.
2. **Version/tag gate** — `scripts/verify-release-version.sh`; the release aborts on mismatch.
3. **Build** — `./gradlew :app:assembleRelease` with the release keystore (v1+v2+v3 signatures).
4. **Signing identity check** — the APK must verify and carry the pinned release certificate (if `RELEASE_CERT_SHA256` is set) and the `social.tbone.xdc` package name.
5. **Unit tests** — `./gradlew :app:testDebugUnitTest`; the release aborts on failure.
6. **Publish** — one release APK named `T-Bone-XDC-<tag>-release.apk` plus `SHA256SUMS.txt`. No debug APK.
