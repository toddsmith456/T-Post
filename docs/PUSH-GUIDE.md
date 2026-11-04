# Push guide — getting T-Post onto the repo

T-Post's canonical home is a **git-over-nostr** repository (NIP-34) on the ngit
grasp server `relay.ngit.dev`.

- Repository announcement: `naddr1qvzqqqrhnypzprs78ml0v5ymnm7y20vrtyy5pdhx24es04vt382lwr60s4rucmsfqy2hwumn8ghj76twv3jhstnwva5hgtnyv4mz7qgkwaehxw309aex2mrp0yhxummnw3ezumn9wshsqpj594gx7um5hhsqle`
  (`30617`, identifier `T-Post`)
- Owning npub: `npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8`
- Clone URL: `nostr://npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8/relay.ngit.dev/T-Post`
- HTTPS mirror (fetch): `https://relay.ngit.dev/npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8/T-Post.git`
- Web UI: `https://gitworkshop.dev/npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8/relay.ngit.dev/T-Post`

## What you need

1. **ngit** (CLI + `git-remote-nostr` helper) — install from
   [gitworkshop.dev/ngit](https://gitworkshop.dev/ngit).
2. A **Nostr key** for the contributor identity, logged in with
   `ngit account login -n <nsec>`. The key's `npub` must appear in the
   repository announcement's `maintainers` tag, or the push is rejected.

## Setup (one-time)

```bash
# make ngit's git-remote-nostr visible to git
export PATH="$PATH:/path/to/folder/with/git-remote-nostr"

# add the nostr remote (keep any https mirror as a separate remote)
git remote add origin 'nostr://npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8/relay.ngit.dev/T-Post'
```

Log in once with `ngit account login -n <nsec>` (the secret is stored in
ngit's own credential store, never in the repo). **Never commit keys; never
paste an nsec into the repository.**

## Push

```bash
git push -u origin main
git push origin --tags          # release tags, if any
```

Notes (from real-world `git-remote-nostr` usage):

- Pushes are rejected unless your nostr account is listed as a maintainer in
  the repository announcement. If `git push` reports success but nothing
  changed, verify with
  `git ls-remote https://relay.ngit.dev/npub13c0ralhk2zdealz98kp4jz2qkmn92uc86k9cn40hpa8c237vdcyszpe8s8/T-Post.git refs/heads/main`.
- The source side of a push refspec must be a **ref name**; pushing a bare SHA
  fails. Push a branch.
- `ngit init` replaces `origin` with a nostr remote — if you are only a
  contributor, add the remote manually instead (as above).

## Contribute without maintainer access

Anyone can propose changes as a nostr pull request:

```bash
git checkout -b pr/my-change      # MUST use the pr/ prefix
git push -u origin pr/my-change   # add -o 'title=…' -o 'description=…' for multi-commit PRs
```

Maintainers review and merge with `ngit pr checkout` / `ngit merge`.

## If you push this repo to GitHub as a mirror

The `.github/workflows/` privacy gate + release pipeline (see
[RELEASE.md](RELEASE.md)) run there. Keep the GitHub remote named `github`
and the nostr remote as `origin`.
