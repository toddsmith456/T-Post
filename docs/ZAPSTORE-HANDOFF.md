# Zapstore: the exact steps, in order

Every command below is literal. If a prompt isn't listed, it means you won't see it —
`zapstore.yaml` already answers it.

**Time:** about 5 minutes of typing plus 4 taps in your signer app.
**Where:** on a computer you control (macOS or Linux), with a real terminal window.
**Why it can't be me:** the claim is a signature made by the APK's signing key *and*
by your Nostr key. I hold neither, and I shouldn't.

The code now lives in two places that agree: the Nostr repository (`nostr` remote) and
its GitHub mirror <https://github.com/toddsmith456/T-Post> (`github` remote), which is
what `zapstore.yaml` names as the source.

Current status: nothing is on Zapstore (`zsp check` → `listed: false`, page 404).
This procedure is what puts it there, under the T-Post profile.

## First: the short version

The procedure the rest of this file describes is the *manual* one. The project now
uses the same CI flow as T-Bone: **Actions → Publish to Zapstore → Run workflow**.
That run claims the app and publishes the newest GitHub release, with the keystore
coming from repository secrets and the listing signed by your own key. Nothing has to
be run on a laptop and no keystore has to leave the secrets store.

Secrets it needs (Settings → Secrets and variables → Actions): `KEYSTORE_BASE64`
(the contents of `tpost-release.jks.b64`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`tpost`),
`KEY_PASSWORD`, and `ZAPSTORE_SIGN_WITH` (your bunker URL or nsec). See
`docs/RELEASE.md`.

After that, publishing a release stays: attach the arm64 APK to a GitHub release
(the *Release APK Matrix* workflow does that on every `v*` tag), and the catalog
picks it up.

## The manual route (historical — the app is already claimed)

**Done 2026-11-21.** `social.tpost` is claimed by the T-Post profile (claim
`0e884102…`, expires 2028-11-27) and 0.8.4 is live; `zsp check` says `listed: true`,
`published_version_code: 142`. The CI workflow did it. Keep this section only for a
certificate rotation or a claim that has expired.

## Step 1 — download 4 files from this workspace

Click each file in the workspace file list, then Download. All four are at the top
level of the workspace unless a path is shown.

| File | Path | SHA-256 (check after download) |
|---|---|---|
| The APK | no longer needed from here — it is the asset on the [v0.8.4 release](https://github.com/toddsmith456/T-Post/releases/tag/v0.8.4) (`fde80d2f…`), or `T-Post/dist/zapstore/…` in this workspace | `fde80d2fcb203f0b3f7f35459d96aa010216bc35e2ec69c59d097e7069a94e5c` |
| The keystore | `tpost-release.jks` | `74843ba4eb48e8165e50dc2cbf22f5562b162cd592200d68c6085060f8398dfa` |
| The passwords | `tpost-release-keystore-info.txt` | `462464c3e55b78a6f7baa2d492399c96900971be13dd872d247b552170a68006` |
| The public cert | `tpost-release-cert.pem` | `204c78e89da4328868a608bf501e6923eccfa872583ba6d8aefd0c3811459d73` |

Put `tpost-release.jks` and the passwords somewhere durable (password manager,
encrypted disk). This keystore *is* the app's identity from now on: it signed 0.8.4,
and no future release can update over 0.8.4 without it. Tell me when you have them
and I'll delete every copy from this workspace.

## Step 2 — install `zsp`

```bash
# macOS or Linux, arm64 or x86-64:
brew install zapstore/tap/zsp

# no Homebrew:
curl -L https://github.com/zapstore/zsp/releases/download/v2.1.0/zsp-2.1.0-linux-amd64 \
  -o /usr/local/bin/zsp && chmod +x /usr/local/bin/zsp
# (swap the filename for -darwin-arm64 or -linux-arm64 as needed)

zsp --version      # want: 2.x
```

Nothing else is required: `zsp` checks the repository over plain HTTPS against GitHub,
so `ngit`/`git-remote-nostr` is not needed for this flow.

## Step 3 — prove the keystore matches the APK (15 seconds, do this first)

```bash
openssl pkcs12 -in tpost-release.jks -nokeys -clcerts \
  -passin pass:"$(awk -F': *' '/^Store password/{print $2}' tpost-release-keystore-info.txt)" \
  | openssl x509 -noout -fingerprint -sha256 -subject
```

(`keytool -list -v -keystore tpost-release.jks -alias tpost` does the same thing if
you have a JDK 17 or newer; older keytools cannot read this PKCS#12 file.)

Want exactly:

```
sha256 Fingerprint=7B:69:45:B7:8F:74:4B:97:60:26:FE:9A:68:0E:39:AA:0D:92:A6:8F:C4:1D:06:CA:3A:51:2F:79:97:44:74:F7
subject=C=US, O=T-Post, CN=T-Post Release
```

If it doesn't match, stop: you have the wrong keystore, and the wizard will refuse
anyway with "This keystore does not match the APK."

## Step 4 — get your bunker URL

In **Amber** (any NIP-46 signer works, e.g. nsec.app's *Create connection*):

1. Make sure the key selected is the T-Post one —
   `npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8`
2. Tap the ⋮ / Connect menu for that key → create a connection named `zsp`.
3. Copy the `bunker://…` string it shows you. Keep it in the clipboard.

If the signer offers permissions, `sign_event` for kinds `30509`, `3063`, `30063` and
`32267` is all `zsp` needs.

## Step 5 — get the repo onto that machine

You need a copy of `nostr/main` at commit `fb112f3` or later, because `zapstore.yaml`
lives in it and `zsp` reads it from the current directory.

```bash
git clone https://github.com/toddsmith456/T-Post   # or use your existing clone
cd T-Post
git log --oneline -1      # want f3ba466 or newer
mkdir -p ~/zapstore-keys && mv ~/Downloads/tpost-release.jks ~/zapstore-keys/
mv ~/Downloads/T-Post-0.8.4-direct-arm64-v8a-release.apk .
```

Point `release_source` at the APK you just moved, so the wizard's first prompt is
already correct:

```bash
# macOS
sed -i '' 's#^release_source:.*#release_source: ./T-Post-0.8.4-direct-arm64-v8a-release.apk#' zapstore.yaml
# Linux
sed -i 's#^release_source:.*#release_source: ./T-Post-0.8.4-direct-arm64-v8a-release.apk#' zapstore.yaml
```

## Step 6 — run the wizard, prompt by prompt

```bash
cd T-Post
zsp
```

What you see, and exactly what to do:

| # | Prompt | Your action |
|---|---|---|
| 1 | **Where is your APK?** | press **Enter** — `zapstore.yaml` now has no `release_source`, so zsp reads the newest GitHub release by itself. (A local path works too.) |
| 2 | *"Checking the repository https://github.com/toddsmith456/T-Post…"* | nothing to do — this is a plain HTTPS remote and it passes. If you instead see a warning plus **Keep this repository?**, answer **Yes**. |
| 3 | ~~"Where should the listing text come from?"~~ | not shown — `metadata_sources: []` in `zapstore.yaml` means "the file is the metadata". |
| 4 | *"Checking whether T-Post is on Zapstore…"* → `not listed` | nothing to do. |
| 5 | **Nostr signer** (two options) | pick **"Paste a bunker:// URL (recommended)"** |
| 6 | **Bunker URL** | paste the `bunker://…` string from step 4, Enter. It is masked and never echoed. |
| 7 | **Save this bunker URL to .env?** | **Yes** — so later releases don't ask. `.env` is written to `.gitignore`. |
| 8 | **Keystore or certificate** | `~/zapstore-keys/tpost-release.jks` (Tab completes) |
| 9 | **Keystore password** | the *Store password* from `tpost-release-keystore-info.txt` |
| 10 | **Key alias** | not asked — the keystore holds exactly one key, `tpost`. |
| 11 | *"Publishing your proof…"* | this is the claim going out (kind `30509`). |
| 12 | **Publish T-Post 0.8.4 now?** | **Publish now** |
| 13 | **How should new releases of T-Post reach Zapstore?** | **"Publish them yourself with zsp publish"** — a file on your disk is not a public release source, so indexer-managed updates can't work for this APK. |

Behind the scenes at prompt 11, `zsp` signs the sentence *"Verifying at … until …
that I control the following Nostr public key: npub13c0ralhk…"* with the **keystore**,
then signs the resulting event with **your bunker**. That's why both halves are needed
exactly once.

## Step 7 — approve in your signer app

Approve each request that appears, in order (4, occasionally 5 if a channel event
goes with it):

1. `kind 30509` — the ownership claim
2. `kind 3063` — the APK asset
3. `kind 30063` — the release `0.8.4`
4. `kind 32267` — the app listing (the one that renders the page)

If a prompt says the signer isn't connected, re-open the bunker connection in the app
and press Enter in the terminal again.

## Step 8 — verify it took

```bash
zsp check -s ./T-Post-0.8.4-direct-arm64-v8a-release.apk
```

Want:

```json
"listed": true,
"proof": { ... "owner": "npub13c0ralhk…" ... },
"published_version_code": 142
```

Then open <https://zapstore.dev/apps/social.tpost> — the page lags a few minutes
while the relay downloads and re-verifies the APK itself. You should see the
repository link (the NIP-34 source), not "no source".

Also worth 5 seconds:

```bash
git diff zapstore.yaml     # should show only the release_source line you edited
```

## Step 9 — every release after this

Preferred, and nothing to run: attach the arm64-v8a APK to a GitHub release. The
Zapstore indexer follows <https://github.com/toddsmith456/T-Post> and publishes it
under your listing.

If you want the release pushed the moment it is published, `.github/workflows/zapstore.yml`
does it with a delegate key — see `docs/RELEASE.md`.

Publishing by hand from a checkout also still works and needs no keystore:

```bash
SIGN_WITH='bunker://…' ./scripts/publish-zapstore.sh
```

The script refuses to publish when the claim is missing, when the claim belongs to a
key other than the T-Post profile, or when the versionCode doesn't beat the live one.

## Step 10 — diarise the renewal

The claim expires **two years** after step 6 (i.e. around November 2028). Renewal is
the same wizard run again — it needs the keystore, so it can't live in CI. Put it in
a calendar with a 30-day reminder.

---

## If something goes wrong

| Message | Cause | Fix |
|---|---|---|
| `keystore password was incorrect` | used the key password for the store, or a typo | re-read `tpost-release-keystore-info.txt`; both passwords are the same string for this keystore |
| `This keystore does not match the APK. No proof was changed` | wrong keystore file | repeat step 3 |
| `the certificate key signed for a different Nostr key than SIGN_WITH` | the bunker is for a different npub than the one you intended | your signer app has the wrong key selected; the claim names whichever npub answers |
| `An app whose repository Zapstore can't read is listed as closed source` | repository probe failed (no `git-remote-nostr`) | answer **Keep** anyway — the naddr is still published as the source |
| `zsp publish` finished but the page still says unlisted | relay verified and rejected the asset | run `zsp check -s …` for the reason; usually a versionCode that doesn't beat `published_version_code` |
| `no active NIP-C1 claim…` from `scripts/publish-zapstore.sh` | step 6 hasn't been done | do step 6 — the script can't create the claim |
| `remote helper 'nostr' aborted session` (git push) | ngit relay session expired | `ngit account login --secret-storage file`, then push again |

## Two rules

- **No `nsec` anywhere.** The wizard only takes a bunker URL. Having the key in Amber
  and the keystore in a password manager means neither half can leak on its own.
- **The `repository:` line stays in `zapstore.yaml`.**
  `https://github.com/toddsmith456/T-Post` is the source the app page shows; deleting
  it brings back the "no source" defect. Development stays on Nostr (ngit); GitHub is
  the mirror readers and Zapstore both look at.
