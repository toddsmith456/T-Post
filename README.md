# T-Post

A privacy-first Nostr **writer** for Android. No feed, no algorithm, no Google
Play Services, no analytics, no tracking. You open it, you post. MIT licensed.

<img src="docs/icon/tpost-icon-1024.png" alt="T-Post icon" width="160" align="right" />

T-Post is a fork of [T-Bone XDC](FORK.md) (itself a fork of
[T-Bone](https://github.com/toddsmith456/T-Bone-)), rebuilt as a post-first
client: the webxdc feature that T-Bone XDC was built around has been removed
from the app and from the code, and the WRITE tab now takes its place. The
privacy toolbox and the Blossom media pipeline that the XDC fork had dropped
were brought back from upstream T-Bone. See [FORK.md](FORK.md) for the exact
lineage and the change list.

## Features

- **WRITE tab, front and centre.** The composer is a top-level tab, not a
  button behind a timeline: text with mention autocomplete and hashtags, image,
  video and audio attachments uploaded to your own Blossom servers, NIP-88
  polls, content warnings, drafts, quoted-note cards, and a full preview before
  you publish. Publishes as a signed kind-1 note (kind 1068 for polls).
- **All of upstream's privacy toolbox:**
  - **App lock PIN** with an optional scrambled keypad and a configurable
    auto-lock timeout that survives process death.
  - **Duress PIN** — a second PIN that *wipes* the app (database, DataStore,
    internal files, Keystore entries) and restarts into onboarding instead of
    unlocking.
  - **Screenshot blocker** — `FLAG_SECURE` across the whole app.
  - **Screen time** — a daily budget with a parental PIN and 30-minute grace
    unlock.
  - **Content filters** — blocked authors, NIP-36 NSFW hiding, hidden words and
    bleeped words, all behind an optional parental gate.
  - **Tor / Orbot routing** with an opt-in kill-switch.
  - **Stealth Notepad front** — the launcher icon and label become "Notepad",
    and opening it shows only a decoy notepad vault; the real app is reachable
    only through the secret tap sequence described in Settings.
  - **External-link confirmation** and link-parameter stripping.
- **Blossom, in full.** Server pool with per-server enable/default, custom
  servers, compression toggles, and a one-tap sync of your published BUD-03
  (kind 10063) server list. Uploads are signed with BUD-01 auth and sent to the
  server you pick in the composer.
- **Accounts:** multiple accounts; Amber (NIP-55), nsecBunker (NIP-46) or a
  device-local key protected by the Android Keystore; hidden accounts behind a
  PIN; BIP-39 word fingerprints to tell identities apart at a glance.
- **Appearance:** Youniversal (light/dark/cream/auto, accent + Material You,
  adjustable corners, text scaling, two fonts) plus the classic T-Bone theme.
- **Two tabs, that's it:** **WRITE** and **SETTINGS**.

There is no webxdc integration of any kind: no `.xdc` importer, no WebView
player, no NIP-DC kinds, no store, no tool promotion, no `webxdc` asset or
permission left in the tree. `scripts/no-webxdc-check.sh` enforces that.

## Install

Download `T-Post-<version>-release.apk` from Releases and install it on Android
8.0 (API 26) or newer. The application ID is `social.tpost`, so it installs
side-by-side with T-Bone (`social.tbone`), the T-Bone fork
(`social.tbone.fork`) and T-Bone XDC (`social.tbone.xdc`).

## Build from source

```bash
git clone <this repo>
cd t-post
./gradlew :app:assembleDebug
```

Requirements: JDK 17, Android SDK Platform 34, build-tools 34.0.0. The debug
variant is for local development and is not published. On a 2 GiB build host,
use the memory profile in [docs/RELEASE.md](docs/RELEASE.md).

The launcher icon is generated from one SVG source of truth:

```bash
python3 -m pip install cairosvg pillow
python3 scripts/make-icon.py
```

## Privacy

The binding rules live in [docs/PRIVACY.md](docs/PRIVACY.md) and are enforced
by `scripts/privacy-check.sh` in CI on every push.

## Project links

- [Fork lineage and change list](FORK.md)
- [Privacy rules and enforcement](docs/PRIVACY.md)
- [Blossom uploads](docs/BLOSSOM.md)
- [Release process](docs/RELEASE.md)
- [Nostr git push guide](docs/PUSH-GUIDE.md)
- [Contributing](CONTRIBUTING.md)
- [Changelog](CHANGELOG.md)

## License

MIT — see [LICENSE](LICENSE). Upstream T-Bone and T-Bone XDC are MIT too; the
copyright notices are preserved.
