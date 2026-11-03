# T-Bone XDC

A privacy-focused, single-purpose Nostr client for Android: **webxdc mini apps, everywhere**. No Google Play Services, analytics, or tracking. Licensed under MIT.

T-Bone XDC is a partial fork of [T-Bone](https://github.com/toddsmith456/T-Bone-) (v0.5.3) that keeps the sign-in flow, the webxdc tool, the theme & UI settings, and the profile & accounts settings — and ships them as a much simpler app whose only feature is webxdc. See [FORK.md](FORK.md) for exactly what was taken and what was left behind.

## Features

- **webxdc mini apps (the whole point):** A single-player [webxdc](https://webxdc.org/) player. Import `.xdc` files, browse the official webxdc.org store, or discover apps over Nostr (kind 1063, `#m application/x-webxdc`) from the T-Bone npub or every author. Saved apps run offline in a sandboxed WebView with no network access, and any saved app can be promoted to a tool with one of 20 icons. See [docs/WEBXDC.md](docs/WEBXDC.md).
- **Accounts and identity:** Multiple accounts; Amber (NIP-55), nsecBunker (NIP-46), or a device-local key protected by Android Keystore. Short BIP-39 word fingerprints make identities easier to recognize. Hidden accounts with a PIN live in account management.
- **Profile & accounts settings:** Edit your profile picture & banner (Blossom upload + kind-0 publish), manage accounts, hide/unhide accounts behind a PIN.
- **Theme & UI settings:** Youniversal offers light, dark, cream, and automatic themes, accent and Material You colors, rounded-by-default adjustable corners, app-wide text scaling, and two fonts. Plus the T-Bone classic theme with custom accent color.
- **Privacy and safety:** Optional Tor routing through Orbot; external-link confirmation gate. No push-notification service, no telemetry.
- **Two tabs, that's it:** a bottom bar with **Settings** and **Webxdc**.

See [docs/PRIVACY.md](docs/PRIVACY.md) for the binding privacy rules.

## Install

Download `T-Bone-XDC-<version>-release.apk` from Releases and install it on Android 8.0 or newer. The app ID is `social.tbone.xdc`, so it installs alongside the original T-Bone (`social.tbone`) and the T-Bone fork (`social.tbone.fork`).

Releases include the release APK and `SHA256SUMS.txt`. To verify the download, place both files in one folder and run:

```bash
sha256sum -c SHA256SUMS.txt
```

## Build from source

```bash
git clone <this repo>
cd T-Bone-XDC-
./gradlew :app:assembleDebug
```

The debug variant is for local development; it is not published with releases. Minimum supported Android version: 8.0 (API 26).

## Versioning

`version.properties` is the single source of truth for `versionName` and `versionCode`. `app/build.gradle.kts` reads it, and Android exposes the same values through `BuildConfig`. Bump releases with `./scripts/make-release.sh <version>`; CI rejects a `v<version>` tag that does not match.

## Project links

- [What this fork keeps](FORK.md)
- [Privacy rules and enforcement](docs/PRIVACY.md)
- [webxdc tool documentation](docs/WEBXDC.md)
- [Release process](docs/RELEASE.md)
- [Contributing](CONTRIBUTING.md)
- [Full changelog](CHANGELOG.md)

## License

MIT — see [LICENSE](LICENSE). Same license as upstream T-Bone.
