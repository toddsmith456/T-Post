# Push guide — getting T-Bone XDC onto the repo

This fork's canonical home is a **git-over-nostr** repository on the ngit
grasp server `relay.ngit.dev`, browsable at
`https://gitworkshop.dev/<owner-npub>/relay.ngit.dev/T-Bone-XDC-`.

- Clone URL: `nostr://<owner-npub>/relay.ngit.dev/T-Bone-XDC-`
- HTTPS mirror (fetch): `https://relay.ngit.dev/<owner-npub>/T-Bone-XDC-.git`

## What you need

1. **ngit** (CLI + `git-remote-nostr` helper) — install from
   [gitworkshop.dev/ngit](https://gitworkshop.dev/ngit).
2. A **Nostr key** for the contributor identity. The project's agent identity
   is generated for this repo; the maintainer adds its `npub` to the
   repository announcement's maintainers so its pushes are accepted.

## Setup (one-time)

```bash
# make ngit's git-remote-nostr visible to git
export PATH="$PATH:/path/to/folder/with/git-remote-nostr"

# add the nostr remote (keep any https mirror as a separate remote)
git remote add origin 'nostr://<owner-npub>/relay.ngit.dev/T-Bone-XDC-'
```

Sign-in to the remote with your key when prompted (or hand the key to git via
config — see `ngit --customize`). **Never commit keys; never paste an nsec
into the repository.**

## Push

```bash
git push -u origin main
git push origin --tags          # release tags, if any
```

Notes (from real-world `git-remote-nostr` usage):

- Pushes are rejected unless your nostr account is listed as a maintainer in
  the repository announcement. If `git push` reports success but nothing
  changed, verify with
  `git ls-remote https://relay.ngit.dev/<owner-npub>/T-Bone-XDC-.git refs/heads/main`.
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
