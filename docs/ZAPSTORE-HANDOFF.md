# Zapstore handoff — how *you* claim and sign T-Post

Plain-English runbook. Everything in the repo is ready; the one thing that cannot
be automated or done by a build machine is the claim, because it must be signed by
**your** APK signing keystore *and* published under **your** Nostr key.

Status as of 2026-11-21: **nothing is on Zapstore.** An earlier listing published
from a build-host key was retracted with kind 5 deletions (published_version_code
back to 0, app page 404). The source field is fixed in `zapstore.yaml`.

---

## What you need on the machine where you run this

1. **The APK**: `T-Post-0.8.4-direct-arm64-v8a-release.apk`
   (versionCode 142, cert SHA-256 `7b6945b7…7474f7`).
2. **The release keystore**: `tpost-release.jks`, alias `tpost`, with its password.
   *This is the key that signed 0.8.4. Without it you cannot claim this APK, and
   losing it means no future release can update over this one.*
3. **`zsp` v2** on PATH (`zsp --version` should say 2.x).
4. **A bunker URL for the T-Post profile** — npub
   `npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8`.
   In Amber: open the key → Connect → copy the `bunker://…` string, or create a
   connection for `zsp`. Any NIP-46 signer works.
5. A real terminal. The wizard is TTY-only; it will not run from a script.

## Step 1 — claim the app (once, ~3 minutes + your approvals)

```bash
cd /path/to/T-Post        # a clone of nostr/main, c8435b0 or later
zsp
```

Answer the prompts:

| Prompt | Answer |
|---|---|
| Where is your APK? | path to `T-Post-0.8.4-direct-arm64-v8a-release.apk` |
| repository check | it probes the NIP-34 repo on `relay.ngit.dev`; "Keep this repository?" → **yes** |
| Nostr signer | **Paste a bunker:// URL (recommended)** → paste it |
| Save this bunker URL to .env? | yes (`.env` is git-ignored, owner-readable) |
| Signing keystore | `tpost-release.jks` + its password |

What happens: `zsp` signs a short message with the **keystore key** ("…that I control
the following Nostr public key: <your npub>…"), wraps it in a kind `30509` event and
signs that event with **your bunker**. The relay accepts it only if both halves agree,
so the claim proves the person holding the APK signing key and the person holding the
Nostr key are the same party. Expect **3–4 approval requests** in your signer app
(asset, release, app metadata, claim). Approve them.

The claim is valid for **two years** from that moment and expires. Diarise the renewal
— it needs the keystore again.

## Step 2 — check it took

```bash
zsp check -s ./T-Post-0.8.4-direct-arm64-v8a-release.apk
```

Want: `"listed": true`, `"proof"` naming your npub, `"published_version_code": 142`.
The catalog relay reads and verifies the APK itself, so the page can lag a few
minutes: <https://zapstore.dev/apps/social.tpost>

## Step 3 — future releases: bunker only, no keystore

```bash
SIGN_WITH='bunker://…' ./scripts/publish-zapstore.sh
```

The script refuses to run if the claim is missing, if the claim belongs to a key other
than `ZAPSTORE_OWNER_NPUB` (default: the T-Post profile), or if the versionCode is not
higher than what is published. That guard exists because this went wrong once.

## Notes

- **Never** paste an `nsec` into `zsp` — it doesn't take one, by design. Bunker only.
- `zsp publish` exits 0 even when it publishes nothing. `zsp check` is the only
  truthful status.
- Keep the keystore and the bunker key apart: together they are full control of the
  T-Post listing (name, followers, zaps).
- The `repository` field in `zapstore.yaml` must stay — it is the repo's NIP-34 naddr,
  and without it the page shows no source.
