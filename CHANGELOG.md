# Changelog

All notable changes to T-Post are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/);
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.2.0] — 2026-11-03

The fork that turns T-Bone XDC into a post-first client: webxdc out, the
privacy toolbox, Blossom and the composer back in.

### Added — the WRITE tab (from upstream T-Bone)

- The composer is now a **top-level tab** and the app's landing screen: text
  with `@mention` autocomplete, hashtags, image/video/audio attachments,
  NIP-88 polls, content warnings, drafts, quoted-note cards, and a full preview
  dialog before publishing.
- Note rendering that the composer needs: `NoteBodyText` (linkified notes with
  block/NSFW filtering), `NoteContent` (`parseNoteContent`, media strip, image
  and video viewers) and a new compact `QuotedNoteCard`.
- `ComposeViewModel.resetAfterPublish()` so the writer clears itself after a
  successful publish, since there is no feed to pop back to.

### Added — full Blossom server mechanism (from upstream T-Bone)

- Pooled uploader with BUD-01 signed auth, per-server enable + default server,
  custom servers, image/audio compression toggles, and a one-tap sync of the
  published BUD-03 (kind 10063) server list.
- **Settings → MEDIA → Blossom servers** screen (`BlossomSettingsScreen`), plus
  the composer's per-upload server picker.

### Added — every privacy feature from upstream T-Bone

- **App lock**: PIN with scrambled keypad, auto-lock timeout, background
  timeout that survives process death, lock screen drawn instead of the app.
- **Duress PIN**: wipes the Room database, DataStore, internal files, caches and
  Keystore entries, then restarts into onboarding.
- **Screenshot blocker**: app-wide `FLAG_SECURE`.
- **Screen time**: daily allowance, parental PIN, 30-minute grace unlock.
- **Content filters**: blocked authors, NIP-36 NSFW hiding, hidden words,
  bleeped words — behind an optional parental gate.
- **Stealth Notepad front**: launcher alias disguise (icon + label), a decoy
  notepad vault with notes, checklists and folders, and the secret tap sequence
  that unlocks the real app. Real notes are never composed while the front is on.
- **Tor / Orbot** routing with an opt-in kill-switch, and the external-link
  confirmation gate.
- Content-filter provider and brightness overlay wired at the activity level so
  every screen honours them.

### Removed — webxdc, completely

- All webxdc source: `social/tbone/webxdc/*` (9 files) and
  `social/tbone/ui/toolbox/webxdc/*` (6 files).
- All webxdc tests (7 files) and `docs/WEBXDC.md`.
- NIP-DC event kinds (`WEBXDC_UPDATE` 4932, `WEBXDC_REALTIME` 20932) and the
  NIP-DC wording in the relay filter docs.
- The `xdcCustomTools` preference, its codec, the `webxdc_share` FileProvider
  path, the `webxdc_share` cache sweep and the `xdcFixtures` / `xdcHarnessOut`
  Gradle test flags.
- The `WEBXDC` bottom-bar tab (replaced by `WRITE`) and the `webxdc` /
  `webxdc_player` navigation routes.
- `scripts/no-webxdc-check.sh` + CI job so none of it can come back unnoticed.

### Changed

- `applicationId` `social.tbone.xdc` → **`social.tpost`**; label **T-Post**
  (beta: T-Post Beta); package `social.tbone.fork`-style siblings still install
  side by side.
- Stealth launcher alias `.LauncherTBone` → **`.LauncherTPost`**; the manifest
  now declares the two launcher aliases the disguise needs (T-Bone XDC had
  removed them but kept the resource files).
- Bottom bar is now **WRITE | SETTINGS**.
- Settings screen rebuilt around T-Post's feature set: ACCOUNT, PROFILE,
  MEDIA (incl. Blossom), AVATARS, THEME ENGINE, APPEARANCE, CONTENT, POSTING,
  PRIVACY, STEALTH, DEBUG. Relay-management, follow-lists and note-action
  sections were dropped with the screens they linked to.
- Release artifacts from T-Bone XDC v0.1.0 removed from `releases/` (they are
  XDC builds, not T-Post builds).
- The app no longer ships the update manager, the notification inbox, the
  toolbox, calendar, geohash, wallet or feed screens that T-Bone XDC had already
  removed — those stay out by design.

### Added — branding

- New launcher icon: the bottom of a T-post with two strands of fence wire,
  generated from one SVG by `scripts/make-icon.py` (adaptive vector layers +
  every legacy mipmap + 1024 px artwork in `docs/icon/`).
- README, FORK, PRIVACY and the release/push docs rewritten for T-Post.

## [0.1.0] — 2026-11-02

T-Bone XDC, the fork T-Post starts from: a partial fork of T-Bone v0.5.3
(`social.tbone.xdc`) whose only feature was the webxdc mini-app tool, with the
sign-in flow, theme/UI settings and profile/accounts settings kept from
upstream. See the previous revision of this file in T-Bone XDC's history.
