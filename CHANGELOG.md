# Changelog

All notable changes to T-Post are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/);
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.6.1] — 2026-11-21

### Added — Android Build Matrix & FOSS Store Readiness (Phase 1)

- **ABI-Split + Universal Release APKs**: Release builds now emit `universal`,
  `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` APKs with monotonic
  per-ABI `versionCode` offsets (`*10 + 0..4`) so Obtainium, Zapstore,
  Waydroid (`x86_64`), and 32-bit Android devices match their exact ABI with
  guaranteed forward upgrade compatibility.
- **F-Droid / IzzyOnDroid Reproducible Build Flavor (`fdroid`)**:
  - New `distribution` flavor dimension (`direct` default + `fdroid`).
  - `fdroid` removes `REQUEST_INSTALL_PACKAGES` via flavor manifest overlay.
  - Reproducible FOSS build hygiene: disables Google Play `dependenciesInfo`
    blocks, omits `vcsInfo`, and enforces deterministic archive ordering and
    timestamps.
  - Added `metadata/social.tpost.yml` and Fastlane metadata under
    `fastlane/metadata/android/en-US/`.
- **Optional R8 Minified Release (`-PminifyRelease=true`)**: Complete
  `app/proguard-rules.pro` keep rules for Nostr core, Room, Kotlinx
  Serialization, BouncyCastle, OkHttp, Media3, and Coil.
- **ChromeOS / Waydroid / Non-Touch Compatibility**: Declared
  `android.hardware.touchscreen` as `required="false"` in `AndroidManifest.xml`.
- **FOSS Distribution Configs & CI Matrix**:
  - Added `zapstore.yaml` (Zapstore Nostr app store manifest),
    `distribution/obtainium-tpost.json` (Obtainium import config), and
    `scripts/build-android-matrix.sh` (full local/CI build + verification).
  - Updated `.github/workflows/build-release.yml` and `build-beta.yml` to build,
    verify, and publish the complete Android build matrix (`direct` splits +
    universal, `fdroid` reproducible universal, and `beta` side-by-side).
  - Settings screen now displays the active distribution/variant badge alongside
    the app version.

## [0.6.0] — 2026-11-21

### Added — Scheduled Notes, Dead Man's Switch & Media Blossom Link Import

- **Scheduled Notes** (`Tools → scheduled notes`):
  - Full note writer modeled on upstream T-Bone's Write tab with Blossom server
    selector chips and all upload options (images, video, audio + original audio
    toggle, arbitrary files, media library insert, `#hashtags`, NIP-36 content
    warnings, NIP-88 polls, and note preview).
  - Native calendar date picker, clock time picker, and quick schedule presets
    (`+15m`, `+1h`, `+6h`, `tomorrow 9am`, `+7 days`).
  - Notes remain stored locally in Room (database v22, migration 21→22) until
    the exact scheduled timestamp arrives, then `AlarmManager` + foreground
    service signs and publishes them automatically over your account's relays
    (with Tor/Orbot support).
- **Dead Man's Switch** (`Tools → dead man's switch`):
  - Shares the same scheduled-note composer and `AlarmManager` publishing engine.
  - Configurable inactivity timeout (`12h`, `24h`, `3 days`, `7 days`,
    `14 days`, `30 days`, or custom hours). Every App Lock unlock automatically
    resets the countdown; failing to unlock before expiry publishes all armed
    notes automatically.
  - Requires an App Lock PIN — displays an explainer with a direct shortcut to
    PIN setup when App Lock is not yet enabled.
  - **Stealth mode with secondary PIN**: set a separate 4-digit stealth PIN
    (distinct from both unlock and duress PINs) and hide Dead Man's Switch
    completely from the Tools tab. Entering the stealth PIN on the App Lock
    keypad unlocks T-Post directly into Dead Man's Switch.
- **Media tab — Add Blossom Link**:
  - New **Add Blossom link** option inside the MEDIA `+` panel lets you paste
    any existing Blossom URL (with optional custom name and automatic HTTP HEAD
    metadata lookup for MIME type & file size) and track it directly in your
    MEDIA gallery without re-uploading bytes.

## [0.5.0] — 2026-11-21

### Added — Unified Social Bridges (Open Social Pack)

- Upgraded the Facebook Bridge tool into a unified **Social Bridges** hub
  supporting **4 platforms** with zero login, zero API keys, and Tor/Orbot
  routing through T-Post's network stack (Room v21, migration 20→21):
  - **Facebook** — public profiles and pages (existing engine preserved).
  - **Bluesky** — official unauthenticated AT Protocol AppView
    (`public.api.bsky.app` `getProfile` + `getAuthorFeed`), expanding rich-text
    link facets, multi-photo/external-card/quote embeds, and bridging author
    self-replies as NIP-10 replies.
  - **Mastodon / Fediverse** — public Mastodon REST API
    (`/api/v1/accounts/lookup` + `/statuses`) with automatic `.rss` XML fallback
    for Pleroma, Akkoma, GoToSocial, Pixelfed, and Fediverse-enabled Threads
    accounts; preserves NIP-36 `content-warning` tags and author self-replies.
  - **Telegram Public Channels** — static `https://t.me/s/<channel>` parser
    with sequential `data-post` deduplication, multi-photo albums, link
    previews, and forwarded-from attribution.
- **Smart Add Bridge UI**: platform selector chips with automatic platform
  detection when pasting a URL or Fediverse handle, platform badges (`FB`,
  `BSKY`, `FEDI`, `TG`), and a platform filter bar when bridging multiple
  networks.
- **Backwards-compatible `.tpost-bridge` backups**: encrypted exports now store
  the source platform and seamlessly import v0.4.0 Facebook backups as well as
  multi-platform v0.5.0 backups.

## [0.4.0] — 2026-11-21

### Added — Tools tab & Facebook Bridge

- **Tools tab (`MEDIA | TOOLS | SETTINGS`)** in the bottom navigation bar,
  matching upstream T-Bone's toolbox pattern.
- **Facebook Bridge** (`social.tbone.bridge`):
  - Automatically generates a dedicated local-key Nostr account mirroring the
    Facebook profile's name, bio, profile picture, and cover banner (re-hosted
    via Blossom) without switching away from the active account.
  - Periodic Android `AlarmManager` wakeup sync (`RTC_WAKEUP`, configurable
    interval down to 15 minutes, survives reboot and package updates, cleared on
    duress wipe).
  - Downloads post images (including albums and shared stories), strips EXIF via
    `MediaProcessor`, uploads to Blossom, and publishes kind-1 notes with NIP-92
    `imeta` and NIP-12 `#hashtag` tags.
  - **Pinned author comment bridging**: detects pinned/top comments authored by
    the same Facebook account (such as follow-up links or photos), unwraps
    `l.facebook.com` redirect shims, uploads comment photos to Blossom, and
    publishes them as NIP-10 kind-1 replies under the bridged post (Room v20,
    migration 19→20).
  - **Encrypted bridge export & import (`.tpost-bridge`)**: exports a complete
    bridge — Nostr private key, relay list, settings, and bridged-post
    deduplication history — encrypted with PBKDF2-HMAC-SHA256 (310,000
    iterations) + AES-256-GCM so a bridge account can be moved seamlessly to
    another phone.

### Fixed

- Enabled v1, v2, and v3 APK signing schemes on `debug` builds to match
  `release` compatibility on GrapheneOS and strict Android package installers.

## [0.3.0] — 2026-11-04

T-Post stops pretending to be a note client. The composer is gone; in its place
is a Blossom file manager with an upload button.

### Added — the MEDIA tab

- **Gallery of everything you uploaded**, indexed locally in Room (`blossom_blobs`,
  database v18, migration 17→18) and scoped per account.
- **Grid and list layouts**, sortable by **date added · name · size · type ·
  server** in either direction; the choice is remembered across launches.
- **File-manager glyphs** for images, video, audio, PDF, text, source code,
  archives, documents, spreadsheets, slides, APKs, fonts and JSON/SQLite data,
  with a fallback category for everything else (`FileKinds`, unit-tested).
- **3-dot menu per file**: copy link · copy sha256 · share link · open in browser
  · **request Blossom delete** (BUD-02 `DELETE` with a `t=delete` token, row
  dropped only on 2xx) · remove from this list.
- **Tap to preview** — images open the full-screen viewer, videos the player,
  everything else copies its link.
- **Upload panel on a floating + button**: IMAGE · VIDEO · AUDIO · **ANY FILE**,
  with a server picker (`AUTO` or a specific server) and automatic clipboard copy
  of the resulting link.
- **`ANY FILE` uploads**: any bytes at all, staged in cache, uploaded verbatim
  with a real MIME type (extension lookup, then `application/octet-stream`).
- **18 default Blossom servers** (see README) with a one-time pool migration
  (`BLOSSOM_POOL_VERSION`) so existing installs gain them without resurrecting a
  server the user removed.
- `docs/MEDIA.md`.

### Removed — the composer and everything that existed only to serve it

- `ui/compose/` in full: `ComposeScreen`, `ComposeViewModel`, `MentionTransformation`,
  `ComposeExitGate`.
- `ui/feed/` in full: `NoteContent`, `NoteBodyText`, `QuotePreview`.
- `ui/media/InlineAudioPlayer.kt` and `ui/media/InlineVideoPolicy.kt`.
- Note publishing, NIP-88 polls, drafts, content warnings, mention autocomplete,
  quote/reply/quote-folder support, and the `WRITE` tab itself.

### Changed

- Bottom bar is now **MEDIA | SETTINGS**; the active-tab **dot** is gone (the
  accent border and label already mark the selected tab, and the dot read as a
  notification badge).
- `ROUTE_WRITE` → `ROUTE_MEDIA`; the app now starts on the gallery.
- Blossom uploads no longer pass through a composer's queue: `BlossomLibrary`
  prepares, uploads, records and copies the link in one step.
- Gallery view state (sort key, direction, layout) lives in `AppSettings`.

### Branding

- **New launcher icon in the original T-Bone style**: a white line drawing (no
  fills, no gradients, round-capped strokes) of the bottom of a T-post with two
  barbed wire strands, on pure black. Generated by `scripts/make-icon.py`:
  adaptive vector layers, every legacy mipmap, 1024 px art.
- README rewritten around the MEDIA tab; `docs/BLOSSOM.md` updated for the new
  upload/delete path.
- Version 0.3.0 (versionCode 3).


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
