# This fork

## Lineage

```
daomah/bony (upstream, MIT, package social.bony — approximate)
  └─ T-Bone / T-bone (MIT, package social.tbone)
       └─ T-Bone fork v0.5.3 (MIT, package social.tbone.fork)
            └─ THIS FORK — "T-Bone XDC" (MIT, package social.tbone.xdc)  ← you are here
```

- **Upstream source:** `https://github.com/toddsmith456/T-Bone-` release tag
  `v0.5.3` (commit `c5bbe5d`). The kept code is a **direct copy** of that tree,
  not a re-implementation.
- **License:** MIT, unchanged. See `LICENSE`. Fully open source, forever.
- **App label:** "T-Bone XDC" (`app/src/main/res/values/strings.xml`).

## What this fork is

T-Bone XDC is T-Bone reduced to its webxdc tool as **the only feature**:

| Kept from T-Bone v0.5.3 | Where it lives |
|---|---|
| **Sign-in** — onboarding, Amber (NIP-55) / nsecBunker (NIP-46) / local keystore key, BIP-39 word fingerprints, signing overlay | `ui/onboarding/`, `account/` + `account/signer/`, `nostr/identity/Phrase.kt`, `updates/AmberInstallManager.kt` |
| **Webxdc tool** (main function) — import `.xdc`, webxdc.org store, Nostr discovery (kind 1063), sandboxed offline player, "add as tool" with 20 icons | `webxdc/`, `ui/toolbox/webxdc/`, `docs/WEBXDC.md` |
| **Theme & UI settings** — theme engine (T-Bone classic / Youniversal), appearance (light/dark/cream/auto, accents, Material You, fonts, corners, text size), avatar style, UI declutter | `dev/youniversal/theme/`, `ui/theme/`, `settings/ThemeMode.kt`, `UiTheme.kt`, `AvatarMode.kt`, settings sections `THEME ENGINE`, `APPEARANCE`, `AVATARS` |
| **Profile & accounts settings** — profile picture & banner (Blossom + kind-0), account management incl. hidden accounts behind a PIN | `ui/profile/ProfileEdit*`, `ui/settings/AccountManagementScreen.kt`, `profile/ProfileRepository.kt`, settings sections `ACCOUNT`, `PROFILE` |
| **Privacy gate & templates/rules** — the no-Google-services/no-tracking CI gate, release/version gates, privacy policy | `scripts/privacy-check.sh`, `.github/workflows/privacy.yml`, `docs/PRIVACY.md`, `docs/RELEASE.md`, `CONTRIBUTING.md` |
| **Shared core** — Nostr events/relays/crypto, accounts storage, Room profile cache, settings store, Tor plumbing, Blossom uploads | `nostr/`, `db/`, `settings/`, `media/`, `di/`, `lists/`, `util/` |

## What was removed vs T-Bone v0.5.3

Everything social and everything not on the list above: home/global feeds,
threads, composer, notifications inbox, notes/checklists/folders, decoy notepad
& launcher disguise, bookmarks, calendar, geohash chat, wallet/zaps, search,
follow-lists tool, relay management screen, content filters & screen time,
app lock & duress PIN, toolbox home (voice recorder, update center), and the
self-update manager.

The bottom navigation bar that used to have five tabs (HOME / WRITE / NOTIF /
TOOLS / CONF) now has **two: WEBXDC and SETTINGS**.

## Structural notes (same approach as the T-Bone fork)

- `applicationId` = `social.tbone.xdc` — installs side-by-side with T-Bone
  (`social.tbone`) and the T-Bone fork (`social.tbone.fork`), never replaces them.
- `namespace` (generated code) stays `social.tbone` — avoids touching 200+
  files; install identity comes from `applicationId`.
- Kotlin packages stay `social.tbone.*` (kept files are verbatim copies;
  trimmed files only had their removed sections deleted).
- Webxdc "add as tool" still persists tools (with icons) in settings; the
  toolbox home that used to display them is gone for now, so tools currently
  surface as badges on saved apps in the webxdc screen.
- FileProvider authority `${applicationId}.fileprovider` resolves to
  `social.tbone.xdc.fileprovider` — no conflict.

## Adding features ("whenever I want")

1. Branch from `main`, code, run `./scripts/privacy-check.sh`.
2. Open a PR (CI runs the privacy gate) or commit straight to `main`.
3. Release with `./scripts/make-release.sh <version>` → tag → push.
   Details: `CONTRIBUTING.md`, `docs/RELEASE.md`.
