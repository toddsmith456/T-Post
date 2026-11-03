# Changelog

All notable changes to T-Bone XDC are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/);
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.1.0] — 2026-11-02

### Added

- Initial release: partial fork of T-Bone v0.5.3 (`social.tbone.xdc`).
- webxdc mini-app tool as the app's only feature: import `.xdc` files, the
  official webxdc.org store, Nostr discovery (kind 1063), a sandboxed offline
  player, and "add as tool" with 20 icons ([docs/WEBXDC.md](docs/WEBXDC.md)).
- Full sign-in flow from T-Bone: Amber (NIP-55), nsecBunker (NIP-46), and a
  device-local key in Android Keystore; BIP-39 word fingerprints.
- Theme & UI settings: theme engine (T-Bone classic / Youniversal), appearance
  (light/dark/cream/auto, accent color, Material You, fonts, corners, text
  size), avatar style, UI declutter.
- Profile & accounts settings: profile picture & banner editing (Blossom upload
  + kind-0 publish), account management with hidden accounts behind a PIN.
- Bottom navigation bar with two tabs: **Settings** and **Webxdc**.
- Privacy gate and release machinery carried over from the T-Bone fork:
  `scripts/privacy-check.sh` + CI enforcement ([docs/PRIVACY.md](docs/PRIVACY.md)).

### Removed

- All social features (feeds, threads, composer, notifications, search),
  notes/toolbox tools, calendar, geohash, wallet/zaps, decoy notepad & launcher
  disguise, app lock & duress PIN, content filters & screen time, and the
  self-update manager. See [FORK.md](FORK.md).
