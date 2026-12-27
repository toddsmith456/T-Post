# Platform Coverage — plain-language guide

T-Post runs in three places: the **Android app**, the **Desktop app**
(Linux desktop), and the **Alpine Linux** build. A feature that only works in
one of them needs a reason for being that way — otherwise it silently ships as
a hole.

## What the gate does

A script called `platform-coverage-check.sh` runs on every pull request and
before every release build. It looks at the files this change adds:

1. If you add a **brand-new feature** (a whole new area under
   `app/.../<area>`, `desktopApp/.../<area>`, or `alpineApp/.../<area>`), the
   gate asks: is this feature also present in `shared-core`, which is the
   code every OS shares?
   - If yes — great, the feature works everywhere for free. The gate passes.
   - If no — the gate stops the build unless one of the sections below
     explains why it is allowed to be exclusive to one OS.
2. "Exclusive to one OS" means the code under `app/` (Android only),
   `desktopApp/` or `alpineApp/` (Desktop/Alpine only) does something that
   doesn't exist for the other OS. Correct, as long as you justify it.

## How to pass the gate when you add an exclusive feature

Add a new section in this file:

- a heading of the form `## feature: <area-name>` where `<area-name>` is the
  folder name of the new feature (for example `widget_pack`),
- a line that looks like `- scope: android` (or `desktop` or `alpine` —
  or a comma-separated list),
- a line that looks like `- reason: <why>` explaining in plain English why
  the feature only makes sense on that OS.

Three working examples of scope line + reason line:
`- scope: android` and `- reason: this feature drives a background upload that
only exists as a WorkManager worker on Android; desktop has no equivalent and
is not planned`, or for a genuinely-shared feature the right fix is to move it
into `shared-core` instead of adding an entry here.

A thin reason like "we only built it for one platform" is **not** acceptable
in review — that is what the reviewers of the change will check. If you want
the feature everywhere, put it in `shared-core` instead.

## Current exclusions

(There are none yet. This file is meant to be edited by the feature that adds
one — if you add a new exclusive feature, add your section above.)

## Why do this at all?

So that a feature shipping on Android but not Desktop (or not Alpine) is a
deliberate, documented decision — not an accident — and the release notes
always match what's actually in the binary.
