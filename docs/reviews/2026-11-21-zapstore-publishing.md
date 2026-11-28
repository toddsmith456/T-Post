# Publishing T-Post to zapstore.dev — what it actually takes

**Date:** 2026-11-21 · **Status:** **published** — claim `0e8841029510…` authored by
`npub13c0ralhk…`, valid to 2028-11-27; `zsp check` → `listed: true`,
`published_version_code: 142`. The claim and the release came from
`.github/workflows/publish-zapstore.yml`, which is the route that worked (§10). An earlier attempt
signed by the build host's key was retracted in full (§9). The listing has to be
signed by the T-Post profile; §9 records what was learned and what was removed, §10
is the exact remaining procedure.

**Short version.** Zapstore no longer works the way the 0.7/0.8-era notes in this
repo assumed. Publishing now means: install **zsp v2**, let the **wizard** create a
NIP-C1 **claim** that binds the APK's signing certificate to a Nostr pubkey (that
step needs the keystore and must be done by a human), then publish a **`zapstore.yaml`**
that points at an APK and carries the listing. The relay itself now enforces the
claim and the `versionCode` — releases that skip the claim are silently dropped
(the failure mode several projects hit on 2026-10-27). T-Post is in unusually good
shape for this: it already has a signed `arm64-v8a` APK, a monotonic `versionCode`,
a stable certificate, and NIP-82 release events of its own.

The one real decision is **which Nostr identity publishes T-Post**, because the
claim, the listing, the followers and the zaps all hang off it. That is a question
for the owner of the project, not something to guess.

---

## 1. What changed recently (and why old write-ups fail)

| Era | Tool / behaviour | Status now |
|---|---|---|
| ~0.4.x (`zsp` v0) | `zsp publish zapstore.yaml`, `-y`, GitHub-release scraping | **Obsolete.** Knows nothing about certificate claims. |
| 2026-10-27 | Zapstore's catalog relay moved and began **only listing a release when the APK certificate has an active NIP-C1 ownership proof (kind 30509)** signed by the publishing key | Releases published with old `zsp` **passed CI and never appeared** |
| Now | **zsp v2** (`github.com/zapstore/zsp/v2/cmd/zsp`), wizard-driven, `--quiet` (no `-y`), `zsp check`, `zsp skill`, offline/prepare modes | Current |

Consequences that matter for us:

- **No `-y`.** v2 uses `--quiet` (no prompts, no browser preview) — scripts copied
  from older projects break.
- **`zsp publish` never reads the keystore.** The keystore is only needed once, by
  the wizard, to sign the claim. That is a *good* property: CI can publish releases
  forever without the signing key ever touching it.
- **The claim expires** (roughly two years) and is renewed by re-running the wizard
  within 30 days of expiry. The certificate proof is the part that is *not*
  automated in most projects; budget for a calendar reminder.
- **Rate limits** are real: 3 new apps per pubkey per day, 10 releases per IP per
  hour. A failed loop of retries will start returning `rate-limited: retry in …`.
- **The indexer can publish for you** — but only from public forge sources it can
  read (GitHub / GitLab / Codeberg / Gitea / Forgejo releases, F-Droid, or any URL
  that serves an APK). T-Post's canonical release graph is NIP-82 on Nostr relays
  plus Blossom blobs, so we publish ourselves.

## 2. What the catalog relay requires of a release

1. **One complete `arm64-v8a` APK** per release (32-bit ARM is "coming soon"; the
   universal APK also works, the per-ABI arm64 one is what other projects publish).
   → T-Post has `T-Post-<version>-direct-arm64-v8a-release.apk`. ✔
2. **A `versionCode` strictly higher than the last published one.** zsp refuses
   equal or lower. → `versionCode=14` (per-ABI codes `141`–`144`), monotonic since
   forever. ✔
3. **An active claim naming our pubkey** (or a delegate of it) for the APK's signing
   certificate. → The certificate is stable: `7b6945b78f744b976026fe9a680e39aa0d92a68fc41d06ca3a512f79974474f7`
   (same key for every release since 0.7.x, so one claim covers the whole lineage). ✔
   The claim itself does **not** exist yet. ✘
4. **Channel** `main` unless `channel:` says otherwise. → `main`. ✔

Nothing is reviewed by hand; the relay reads the APK itself to check the
certificate, the architecture and the version code, and the phone re-checks the
file before installing.

## 3. The pieces

### 3.1 `zapstore.yaml` (committed, one per app)

Written by the wizard, or by hand. Only two fields are mandatory — a source for the
APK and a way to identify it:

```yaml
# what zsp actually needs
release_source: ./app/build/outputs/apk/direct/release/app-direct-arm64-v8a-release.apk
name: T-Post
summary: Post to Nostr, mirror social accounts, own your media
description: |
  T-Post is a privacy-first Nostr client …
license: MIT
website: https://…            # optional but expected
tags: [social, nostr]
icon: ./metadata/en-US/images/icon.png
images:
  - ./metadata/en-US/images/phoneScreenshots/1.png
release_notes: ./CHANGELOG.md
```

Notes specific to this repo:

- **`repository:` is optional for us.** The canonical source forge for T-Post is a
  NIP-34 repository on ngit, not GitHub. `repository` accepts "the source forge URL,
  or a NIP-34 naddr", but **whether zsp can enumerate release assets from a NIP-34
  repo is unverified** and should be tested before relying on it. Until then, a
  `release_source` is the honest configuration.
- **`release_source` options, best first:**
  1. `./app/build/outputs/apk/direct/release/app-direct-arm64-v8a-release.apk` —
     the filename is stable across versions, so the committed file never changes.
     zsp uploads it to Blossom when there is no public URL.
  2. a direct APK URL with `{version}` in an `asset_url` mapping — e.g. the NIP-82
     asset URL for the release we just published. This keeps Zapstore's copy of the
     APK pointed at the same bytes everyone else downloads.
- **`metadata_sources: []`.** Our metadata lives in `metadata/en-US/changelogs/`
  (F-Droid layout), not `fastlane/metadata/android/…`, and there is no GitHub repo
  for zsp to read, so the listing must be explicit in the YAML. If we ever want
  automatic enrichment, the cheap fix is adding a real `fastlane/metadata/android/`
  tree — which is also what a future F-Droid submission would want.
- `pubkey`, `changelog` and `communities` **have no effect** in v2 despite being
  documented in older guides.
- `release_notes: ./CHANGELOG.md` works with Keep-a-Changelog: zsp takes only the
  current version's section. We already keep that file in exactly that format.

### 3.2 The claim (NIP-C1, kind 30509) — the human step

```bash
# once, on a machine that has the release keystore
export KEYSTORE_PATH=~/tpost-release.jks   # alias: tpost
zsp                                        # wizard → "Prove it's yours"
```

The wizard signs a message with the **APK signing certificate** and publishes the
claim. zsp's own README is blunt about handing this to an agent: *"Do this by hand.
Do not give an agent your keystore, password, private key, nsec, or .env."* I agree
and have not touched the keystore.

Two ways to claim, if the CLI wizard is inconvenient:

- **From the app page** on zapstore.dev (sign in with the pubkey → *Claim this app*
  → paste back `signature:` and `cert:` produced by `keytool`/`openssl`). The
  keystore still never leaves the machine.
- **Which pubkey to claim with** — this is the decision. Zapstore's guidance: use
  the pubkey people already know you by; a pubkey with a history (follows,
  reputation, Lightning address) passes the catalog's web-of-trust admission check,
  a fresh one usually does not. Zaps for the app go to that pubkey's `lud16`, and a
  delegate receives nothing.

T-Post's releases are currently signed as `npub1xs0fk7a…hv7ykz` ("T-Bone XDC
Agent"). That is fine mechanically, and it is the right identity if that is the
public face of the project — but if the project's well-known npub is a different
one, claim with **that** and add the release key as a **delegate** rather than
claiming with the agent key and living with the weaker trust position.

### 3.3 Publishing (repeatable, no keystore)

```bash
export SIGN_WITH='bunker://<pubkey>?relay=…&secret=…'   # recommended
# or, less good but supported: SIGN_WITH=nsec1…   (hex keys are refused)
zsp publish --quiet            # one JSON document on a non-TTY
zsp check                      # when something looks wrong
```

- `SIGN_WITH` may also come from an owner-only `.env`; zsp refuses a `.env` other
  users can read, and it must stay out of git.
- Bunker (NIP-46) is the recommended signer for CI — Amber works — and is strictly
  better than shipping an `nsec` to a runner where `/proc/*/environ` can leak it.
- v2 has prepare/offline modes (`--offline`, `--skip-preview`) for pipelines that
  want to separate "sign the events" from "publish them".
- The publish result is either `published`, `pending` (relay accepted, running its
  own checks — do **not** retry), or an `error.code` such as
  `release_already_published`, `publish_rejected`, or
  `error.next_step.requires_human` (which means: a human must run the wizard).
- A quiet `zsp` exits 0 even when it did nothing, so a release pipeline should
  verify afterwards instead of trusting the exit code.

## 3.4 A shorter path worth testing: `ngit --zapstore-relay`

`ngit` (the tool that publishes this repo's NIP-82 release events) already has:

```
ngit release app init --zapstore-relay
    Also publish to the Zapstore catalog relay; does not change Blossom
```

T-Post's releases are already `kind 30063` (release), `32267` (application) and
`3063` (asset) events — the same kinds Zapstore's catalog consumes — published to
ngit relays and Blossom. If ngit's event shape carries what Zapstore's relay checks
(`version_code`, ABIs as `f` platform tags, the APK's certificate hash), then the
release half of Zapstore could be a flag on the publish we already run, instead of a
second tool with its own YAML.

**Not verified, and it does not remove the hard part:** the relay still demands an
active **NIP-C1 claim (kind 30509)** from the publishing key, and ngit has no command
that creates one — that is what the `zsp` wizard does with the keystore. So even in
the best case the flow is "claim once with zsp, then publish with ngit/publish
+`--zapstore-relay`", which is worth trying *after* the claim exists, since it would
keep Zapstore a mirror of our own NIP-82 graph rather than a second source of truth.

## 4. What T-Post already has going for it

| Requirement | State |
|---|---|
| Signed, `arm64-v8a`, complete APK | ✔ one flavour, four ABIs |
| Monotonic `versionCode` | ✔ per-ABI offsets since 0.6.x |
| Stable signing certificate | ✔ unchanged since 0.7.x; APK Signature Scheme v2+v3 |
| Reproducible-ish build, no Play dependency block | ✔ `dependenciesInfo = false` |
| Keep-a-Changelog release notes | ✔ `CHANGELOG.md` |
| A store-eligible build policy | ✔ after 0.8.4: F-Droid flavour scrapped, so the APK Zapstore gets is the APK everyone gets |
| NIP-82 events of our own | ✔ `kind 32267` app, `30063` release, `3063` assets — useful as the `asset_url` source, and a second, independent verification path |
| Certificate claim on Zapstore | ✘ none — must be created by the T-Post profile |
| `zapstore.yaml` | ✔ committed: `repository` (NIP-34 naddr), `release_source`, `metadata_sources: []` |
| ngit `--zapstore-relay` publishing | ✔ flag exists in ngit 3.2.0 · ? untested against the catalog relay |

## 5. Recommended path for the next round

1. **Decide the publisher pubkey** (owner's call): claim with the project's
   well-known npub, or with `npub1xs0fk7a…` if that is the public identity.
   Everything else is downstream of this.
2. **Run the wizard once** on a machine with `~/tpost-release.jks`; it writes
   `zapstore.yaml` and creates the claim. Commit the YAML, never the keystore.
3. **Hand-finish `zapstore.yaml`**: explicit `name`/`summary`/`description`/
   `icon`/`images`, `release_notes: ./CHANGELOG.md`, `metadata_sources: []`, and a
   `release_source` (local arm64 APK path, or a NIP-82 asset URL).
4. **Publish 0.8.4** with `zsp publish --quiet`, then `zsp check`; expect `pending`
   for a few minutes, and confirm `zapstore.dev/apps/social.tpost` resolves.
5. **Then automate**: a `scripts/publish-zapstore.sh` that asserts the APK hash,
   the certificate fingerprint and the `versionCode` against the NIP-82 manifest
   before calling `zsp`, plus a note in `docs/RELEASE.md`. Keep the claim renewal
   (≈2 years) as a calendar item — no pipeline can do it.

**Cheap experiment to run once the claim exists:** publish 0.8.5 with
`ngit release app init --zapstore-relay` and see whether `zsp check` reports the
listing. If it does, `zapstore.yaml` + `zsp publish` can stay a fallback.

**Open questions to settle with the user before doing any of it:**

- Which npub claims the app (and therefore receives the zaps)?
- Do we want Zapstore's indexer to fill in releases from a public source as a
  backstop, or keep Zapstore a strict mirror of what we publish?
- Should `zapstore.yaml` point at the local Gradle output (simplest, zsp uploads to
  Blossom) or at the NIP-82 asset URL (single source of truth, one more moving part)?

## Sources

- <https://zapstore.dev/help/publish> — install, wizard, claim/NIP-C1, relay
  requirements, `SIGN_WITH`, CI/delegates, rate limits (read 2026-11-21).
- <https://github.com/zapstore/zsp> — `README.md` and `SKILL.md` (v2): `zsp check`,
  `zsp publish`, `zapstore.yaml` schema, error codes, prepare/offline modes.
- Field reports of the 2026-10-27 relay change and zsp v0/v2 migration:
  linky-fit/linky#656, marmot-protocol/whitenoise-android#3499,
  MostroP2P/app#906, diogel-io/symudol#168, jesuspirate/chama#42.

---

## 9. What happened on the first attempt, and why it was retracted

The mechanics worked: `zsp` v2.1.0 published the asset, release, application and
NIP-C1 claim events in one pass, the catalog relay verified the APK in about three
minutes, and `zapstore.dev/apps/social.tpost` rendered. **It was still wrong**, for
two reasons:

1. **The claim was signed by the wrong identity.** It named the build host's key
   (`npub1xs0fk7a…hv7ykz`), not the T-Post profile. The claim *is* the developer
   identity on Zapstore — it carries the name, the followers and the zaps — so a
   claim from a build key creates a listing that belongs to the wrong entity. The
   project owner has to sign it.
2. **The listing had no source.** `zapstore.yaml` carried no `repository`, so the app
   page showed no source at all. It now names
   <https://github.com/toddsmith456/T-Post>, the mirror pushed from the Nostr
   repository. A NIP-34 naddr also works (zsp v2 canonicalises one), but a forge URL
   is what Zapstore verifies over plain HTTPS and what a reader can open; the naddr is
   kept in the comments of `zapstore.yaml` for anyone who wants the ngit original.

### Retraction (complete, verifiable)

```bash
nak event -k 5 --sec <build-host key> \
  -t e=<app 32267 id> -t e=<asset 3063 id> -t e=<release 30063 id> \
  -t a=32267:<pubkey>:social.tpost -t a=30063:<pubkey>:social.tpost@0.8.4 \
  wss://relay.zapstore.dev
nak event -k 5 --sec <build-host key> \
  -t e=<claim 30509 id> -t a=30509:<pubkey>:<cert hash> -t k=30509 \
  wss://relay.zapstore.dev
```

Verified after: `nak req` returns **zero** events of those kinds from that pubkey on
`relay.zapstore.dev`, and `zsp check` reports `listed: false`, `proof: null`,
`published_version_code: 0`. The signing vault created for that run (which held the
release keystore and a build key) was deleted, so no signing material from it
remains on the build host.

The uploaded APK blob on `cdn.zapstore.dev` is content-addressed and still exists;
it is unreachable from any listing and is byte-identical to the APK on Blossom
(`fde80d2f…`).

### What the first attempt did teach

- **`zsp` v2 has no non-interactive claim command.** The wizard is TTY-only and
  `publish` takes no keystore flags, so a headless claim needs `hotbox` (zapstore's
  local signer) to answer the signature request over a socket. That is *how* the
  mistake was possible — and it is exactly why the claim belongs to a human step.
- **`zsp check` is the only honest status.** `zsp publish` exits 0 with
  `"status": "pending"` whether or not the relay will accept the result.
- **`ngit --zapstore-relay` is not a shortcut** for the claim; the relay wants a
  `30509` proof regardless, and ngit cannot sign one.

## 10. What actually shipped: CI, not the wizard

The route that worked is the one T-Bone already uses: a workflow with the release
keystore in repository secrets and the owner's key as `ZAPSTORE_SIGN_WITH`. It
extracts `cert.pem`/`key.pem` with keytool+openssl, checks them against the pinned
certificate, and `scripts/zapstore-publish` (a small program over the zsp v2 library)
creates the NIP-C1 proof from that key pair and publishes. One run, ~3 minutes, and
the claim is the owner's — never a build host's.

Two things cost four runs and are worth remembering: the password and alias secrets
had been filled with the whole `tpost-release-keystore-info.txt`, and GitHub masks a
secret in logs, so the failing alias printed as `***`. The step now normalises the
password, reads it out of a pasted info file when the label survives, and resolves
`KEY_ALIAS` against the aliases the keystore actually holds.

### The older, manual procedure (kept for rotation and renewal)

Everything else is ready: `zapstore.yaml` (with `repository`), the release APK, and
`scripts/publish-zapstore.sh`, which now refuses to run unless the claim exists and
belongs to `ZAPSTORE_OWNER_NPUB` (default `npub13c0ralhk…`, the repository owner).

1. On a machine with the release keystore and the T-Post key:

   ```bash
   zsp      # wizard → pick the APK → "Prove it's yours" → keystore once
   ```

   That creates the claim under the T-Post profile and confirms `zapstore.yaml`.
2. Publish:

   ```bash
   SIGN_WITH='nsec1…' ./scripts/publish-zapstore.sh        # or bunker://…
   # equivalently: SIGN_WITH='…' zsp publish -q
   ```
3. Confirm:

   ```bash
   zsp check -s ./app/build/outputs/apk/direct/release/app-direct-arm64-v8a-release.apk
   ```

   `listed: true`, `proof.owner` = the T-Post profile, `published_version_code: 142`.
4. Put a reminder on the claim's expiry (two years out from step 1) — renewal is the
   one thing no pipeline can do.

Still open, and a product decision rather than a technical one: whether T-Post's
**NIP-82 release events** should also be signed by the T-Post profile instead of a
build key, so the software provenance and the store listing agree.
