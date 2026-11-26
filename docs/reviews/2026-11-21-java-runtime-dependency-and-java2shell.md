# The `java-21-openjdk` dependency, and what Java2Shell (CVE-2026-114938) means for T-Post

**Status:** open — report with options, no code changed yet
**Date:** 2026-11-21
**Trigger:** user report on `tpost-0.7.5-1.x86_64`
**Related:** `docs/reviews/2026-11-21-bug-audit.md`, `packaging/nfpm-desktop.yaml`,
`packaging/nfpm-alpine.yaml`, `packaging/flatpak/social.tpost.TPost.yml`

---

## 0. TL;DR

Two separate problems landed in one bug report, and it is important not to fix the
second one with the first one's tools.

1. **The install failure is a packaging bug, not a Java-version opinion.**
   `tpost-0.7.5-1.x86_64` declared
   `java-21-openjdk | java-17-openjdk | jre-headless` as an RPM dependency. `|` is
   Debian syntax; RPM has no such operator, so the string was parsed as a hard
   requirement on the *first* token — `java-21-openjdk` — and nothing else. Any
   machine without a package of exactly that name (openSUSE Leap with only Java 17,
   Fedora with only `java-25-openjdk`, a minimal SLES install with `jre-headless`
   instead) refuses to install. The `.deb` never had this problem because APT *does*
   understand `a | b | c`. Already corrected in the `0.8.2` sources for the *build*
   (`nfpm` was rejecting the malformed relation outright), but the dependency
   *policy* still needs a decision — see §5.

2. **Java2Shell is real and it is not a packaging problem.**
   CVE-2026-114938 is a heap out-of-bounds write in HotSpot's AVX-512 Base64
   decoder. It affects OpenJDK 17.0.6+, 21, 25 and 27; fixed builds are
   17.0.21.1 / 21.0.13.1 / 25.0.5.1 / 27.0.1.1. It only fires on x86-64 CPUs that
   expose `avx512vbmi`, and only when attacker-controlled Base64 reaches
   `java.util.Base64.Decoder` after C2 has compiled the intrinsic. T-Post's
   **Android** builds are not affected (ART, not HotSpot; no AVX-512 path).
   T-Post **Desktop** is not remotely exploitable in the current code because no
   remote Base64 payload reaches the decoder without a user action — but that is a
   property of today's feature set, not of the design (§4), and it costs us almost
   nothing to harden.

**Recommendation:** do both, in this order.
**0.8.3 hotfix (days):** correct RPM/implicit dependency metadata + add a launcher
version gate + add `-XX:-UseBASE64Intrinsics` (Option **B**, §5.2).
**0.9.0 (structural):** ship a bundled, jlink-trimmed runtime in the `.deb`/`.rpm`
so T-Post stops depending on a distro JVM at all, which also puts the JDK patch
level under our control (Option **A**, §5.1).

---

## 1. The reported error, reconstructed from the source

The exact string shipped in `packaging/nfpm-desktop.yaml` at `v0.7.0`/`v0.7.5`:

```yaml
overrides:
  rpm:
    depends:
      - java-21-openjdk | java-17-openjdk | jre-headless
```

`nFPM` writes each list entry into the RPM `Requires` header. RPM's dependency
grammar is `NAME [OP VERSION]`, where `OP` ∈ `= < > <= >=`; there is no `|`, so the
whole string cannot survive as three alternatives. Two pieces of evidence pin the
outcome down:

* **The user's zypper error:** `nothing provides java-21-openjdk needed by
  tpost-0.7.5-1.x86_64 from @commandline`. Only the first alternative became a hard
  requirement, and `@commandline` tells us the file was installed directly
  (`zypper in ./tpost-…rpm`), not from a repository.
* **A newer nFPM refuses to build it at all:** while rebuilding the matrix for
  0.8.2, nFPM 2.49 aborted with `Rpm: malformed relation "java-21-openjdk |
  java-17-openjdk | jre-headless"`. The 0.7.5 packages were produced by an nFPM
  version that passed the malformed string through to the RPM header instead, where
  it degraded into the single hard dependency above.

Either way the lesson is the same: `|` in this file is never doing what it looks
like it is doing, and the build should not be able to produce an artifact that
carries it.

Why it bit now and not on Fedora:

| Distro | Packages that exist | Would `java-21-openjdk` resolve? |
|---|---|---|
| Fedora 42 | `java-21-openjdk`, `java-21-openjdk-headless` | yes |
| Fedora 44 | `java-25-openjdk`, `java-latest-openjdk` (21 dropped) | **no** |
| RHEL 9 / Rocky 9 / Alma 9 | `java-17-openjdk`, `java-21-openjdk` (AppStream) | yes |
| RHEL 10 | `java-21-openjdk`, split `jre-21*` naming | usually |
| openSUSE Leap 15.6 | `java-17-openjdk`, `java-21-openjdk` (update channel) | yes, *if the update repo is enabled* |
| openSUSE Leap 15.5 / SLES 15-SP5 | `java-17-openjdk` only | **no** |
| Minimal SLES / containers | `jre-headless` / `java-17-openjdk-headless` | **no** |

So the report is a legitimate, reproducible packaging defect with a wide blast
radius: the package is simply not installable on a meaningful slice of RPM
distributions, and every one of them gets the same unhelpful "install a JDK 21 you
cannot install" message.

### Also wrong, in the same family

* `packaging/nfpm-alpine.yaml` hard-codes `openjdk21-jre-headless`. Alpine 3.19/3.20
  ship `openjdk21-jre-headless`; 3.21+ moved to `openjdk21-jre-headless` still, but
  edge/musl variants sometimes only carry `openjdk17-jre-headless`. `apk` has no
  "or" syntax either, but it *does* support virtual providers (`cmd:java`, `so:`).
* Neither package actually verifies the JVM it gets. A user with only
  `java-21-openjdk-headless` satisfies a headless-declared dependency and then gets
  `java.awt.HeadlessException` at startup, because **Compose Desktop needs the full
  runtime package** (`libawt_xawt.so`), not the headless one. See §2.
* `packaging/bin/tpost-desktop.sh` runs whatever `java` is on `PATH` and dies with
  `UnsupportedClassVersionError` if it is older than 17 — no diagnosis, no hint.

---

## 2. What T-Post actually needs from the JVM

Measured from the build files, not assumed:

| Artifact | Bytecode target | Where set |
|---|---|---|
| `:shared-core` (JVM) | 17 | `shared-core/build.gradle.kts:12` |
| `:desktopApp` | 17 | `desktopApp/build.gradle.kts:28` |
| `:alpineApp` | 17 | `alpineApp/build.gradle.kts:20` |
| `:app` (Android) | 17 | `app/build.gradle.kts:215` |

Consequences:

* **Any JRE ≥ 17 runs T-Post Desktop.** Requiring 21 is stricter than the code
  needs, and the stricter name is exactly what broke the install.
* **Desktop needs the GUI package, not headless.** Compose Desktop rides on AWT +
  Skiko; the headless packages ship `libawt_headless.so` / `libfontmanager.so` but
  not `libawt_xawt.so`. Declaring a `*-headless` dependency is a trap that installs
  cleanly and crashes at startup.
* **Alpine's daemon is genuinely headless** (`-Djava.awt.headless=true`,
  `-jar tpost-alpine.jar`), so `openjdk21-jre-headless` is correct *there* — the two
  packages should not share one policy.
* Modules actually touched: `java.base`, `java.desktop`, `java.net.http`,
  `java.logging`, `java.naming` (TLS/SNI), `java.security.jgss` (rarely),
  `jdk.crypto.ec` (ECDHE — mandatory for `wss://`), `jdk.zipfs`, `jdk.unsupported`
  (Skiko/`sun.misc.Unsafe`), `java.management` (some coroutines diagnostics). This
  list is the short version of the `jlink` module set in §5.1.

---

## 3. Java2Shell / Java4Shell — the CVE, in the terms that matter to us

One CVE, two nicknames. "Java4Shell" is the name Calif.io gave it when disclosing on
2026-11-17; "Java2Shell" came from independent lab work published under that name.
Same bug, same CVE, same 62-byte write.

| Field | Value |
|---|---|
| CVE | **CVE-2026-114938** |
| Component | HotSpot x86-64 **AVX-512 Base64 decoder intrinsic** |
| Class | Heap out-of-bounds write (CWE-122), 62 bytes past the output buffer |
| Trigger shape | padded Base64 tail (public PoC: 64 `A`s + `=` on 21/25; 128 `A`s + `=` on 17) |
| Preconditions | (a) OpenJDK-based 17.0.6+, 21, 25 or 27; (b) x86-64 CPU with `avx512f`+`avx512bw`+`avx512vbmi`+`bmi2`; (c) attacker-controlled Base64 reaches `java.util.Base64.Decoder.decode` *after* C2 compiles the intrinsic |
| Affected | OpenJDK 17 (17.0.6 → 17.0.21.0.3), 21 (≤ 21.0.13.0.3), 25 (≤ 25.0.5.0.3), 27 (≤ 27.0.1.0.3); Oracle GraalVM for JDK; Oracle 8u511b33-**perf** |
| **Not** affected | Standard Java 8 and 11 (no such intrinsic), **ARM64/aarch64**, IBM Semeru/OpenJ9, **GraalVM native-image / Mandrel binaries**, **Android/ART** |
| Fixed builds | 17.0.21.1 · 21.0.13.1 · 25.0.5.1 · 27.0.1.1 (vendor numbering may append a build suffix) |
| Scores | Oracle CVSS 3.1 **8.1** (AC:H); researcher CVSS 4.0 **9.2**; Red Hat reported as 9.8 |
| Exploitation | No confirmed in-the-wild compromise; public memory-corruption PoC only; not in CISA KEV as of 2026-11-20; internet-wide scanning observed (GreyNoise: hundreds of probes against Confluence/Jenkins/Spring paths) |
| Manual workaround | `-XX:-UseBASE64Intrinsics` (or `-XX:UseAVX=2`) |

Vendor patch timing was uneven in the first 72 hours (Red Hat/Alma/Rocky lagging on
2026-11-20 while Oracle, Corretto, Temurin and the Debian/Ubuntu security updates
moved). **Treat the per-vendor state as "verify at build time", not as a fact to
bake into this document.**

### Why this is a *runtime* problem, not a *dependency* problem

Log4Shell was a library: bump the version, done. This is the JVM itself. The fix is
a different JVM binary — which is precisely why the packaging decision in §5 matters
so much: the only reliable way to guarantee T-Post Desktop runs a fixed HotSpot is
to ship the one we built and tested against.

---

## 4. Is T-Post exposed? — code-level analysis

### 4.1 Android: not affected

The Android APK runs on ART (`libart.so`), which has no HotSpot intrinsics and no
AVX-512 code paths. `android.util.Base64` (used in `AccountRepository`) is AOSP
libcore, not OpenJDK. **No action needed beyond keeping the usual app updates.**

### 4.2 Desktop and Alpine: affected *runtime*, limited *reachability*

Every `java.util.Base64` decode site in the JVM codebase:

| Site | Input origin | Reaches decoder from remote input? |
|---|---|---|
| `Nip44.decrypt(payload, …)` — `shared-core/.../nostr/Nip44.kt:52,78` | NIP-44 ciphertext from a relay / DM sender | **Yes, if DMs are ever wired into the desktop UI.** Today the desktop GUI has MEDIA / TOOLS / SETTINGS only and no DM inbox, so this path is latent, not live. |
| `DesktopKeyVault` (`saltBase64`, `ivBase64`, `ciphertextBase64`) | local `vault.enc` | Only if an attacker can write the file. |
| `FacebookBridgeBackupCrypto:204` | a `.tpost-bridge` backup file the **user opens** | Yes, but requires user action on a hostile file. |
| `BlossomAuth` | we *encode*; no untrusted decode | No. |
| `TPostAlpineServer:193` (`backupBase64`) | HTTP request body to `/api/bridges/backup/import` | Yes — but behind bearer-token auth, and the server binds `127.0.0.1` by default. |
| `TPostAlpineServer:300` | our own token generation | No. |

**Verdict.**

* The desktop client is **not remotely exploitable in the shipped feature set**:
  nothing that arrives from a relay reaches `Base64.Decoder` without the user
  opening a file. The CVE's "pre-auth RCE" framing describes servers (Keycloak,
  Jenkins, Jira, Confluence), not a GUI client.
* The **Alpine daemon is the closer analogue**: it is an HTTP server that decodes
  attacker-influenced Base64. It is protected by bearer auth and loopback binding,
  but users do expose it (there is a `bindHost` parameter and people put daemons
  behind reverse proxies).
* Both risks are cheap to cut: the JVM flag costs nothing at our workload sizes, and
  the real fix is running a patched JVM — which we do not control today because we
  depend on the distro's.
* Add one more consideration: the CVE class (a client that decodes attacker Base64)
  is exactly what a DM inbox will introduce on desktop. Harden before adding the
  feature, not after.

---

## 5. Options

### 5.1 Option A — Bundle a trimmed runtime in the `.deb`/`.rpm` *(recommended for 0.9.0)*

Build a `jlink` image at package time and ship it inside `/usr/lib/tpost/runtime/`;
the launcher uses it and never looks at the system Java.

```bash
jlink --add-modules java.base,java.desktop,java.net.http,java.logging,java.naming,\
jdk.crypto.ec,jdk.zipfs,jdk.unsupported,java.management \
      --strip-debug --no-header-files --no-man-pages --compress=zip-6 \
      --output build/runtime-linux-x64
```

* **Fixes:** the reported install failure (no Java dependency at all), the headless
  trap, the `UnsupportedClassVersionError` class of report, *and* puts the HotSpot
  patch level under our release process.
* **Size:** ~45–60 MB per arch before compression, ~25–35 MB compressed; the current
  `.deb` is 56 MB, so expect ~+20 MB.
* **Cost/risk:** we now own JDK CVE response. A Java2Shell-class bug becomes *our*
  emergency release rather than something `zypper patch` handles. Mitigate with a
  documented rebuild calendar (every quarterly OpenJDK CPU: January, April, July,
  October) and a CI check that the bundled `java -version` ≥ the current fixed
  builds.
* **Effort:** ~1 day (Gradle task + nfpm `contents` entries + launcher change +
  package-size tests). `jpackage` already produces exactly this layout via
  `createDistributable`; the quick version is to consume its `runtime/` directory.
* **Precedent in-repo:** the Flatpak manifest already bundles `openjdk21` from the
  SDK extension. Option A makes `.deb`/`.rpm` behave like the Flatpak.

### 5.2 Option B — Fix the metadata, keep the distro JVM *(recommended for 0.8.3)*

Do not bundle; make the dependency correct, tolerant and diagnosable.

```yaml
# packaging/nfpm-desktop.yaml  (rpm)
overrides:
  rpm:
    depends:
      # RPM rich dependency (rpm >= 4.13 — every EL8+, Fedora and openSUSE Leap 15+).
      # The full (non-headless) runtime is required: Compose Desktop needs
      # libawt_xawt.so, which the *-headless packages do not ship.
      - (java-21-openjdk or java-17-openjdk or java-25-openjdk or java-latest-openjdk)
      - libX11
      - libXext
      - libXrender
      - libXtst
      - libXi
      - fontconfig
      - mesa-libGL
    suggests:
      - java-21-openjdk        # 21 is what we test on
```

```yaml
# deb stays equivalent, but make the GUI package explicit
  deb:
    depends:
      - default-jre | openjdk-21-jre | openjdk-17-jre | openjdk-25-jre
      - libx11-6
      …
```

Plus a **launcher version gate** in `packaging/bin/tpost-desktop.sh` (drop-in
replacement, also carries the Java2Shell stopgap):

```sh
#!/bin/sh
set -eu
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$JAVA_BIN" >/dev/null 2>&1 || JAVA_BIN=java

# Major version gate: bytecode is Java 17. Fail with a fix, not a stack trace.
JAVA_VER="$("$JAVA_BIN" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
JAVA_MAJOR="${JAVA_VER%%[!0-9]*}"          # "21.0.13" -> 21, "1.8.0_402" -> 1
if [ -z "$JAVA_MAJOR" ] || [ "$JAVA_MAJOR" -lt 17 ]; then
  cat >&2 <<'EOF'
T-Post needs Java 17 or newer.
  Fedora/RHEL:  sudo dnf install java-21-openjdk
  openSUSE:     sudo zypper install java-21-openjdk   (or java-17-openjdk)
  Debian/Ubuntu:sudo apt install openjdk-21-jre
  Or point JAVA_HOME at any JRE 17+.
EOF
  exit 1
fi

# CVE-2026-114938 (Java2Shell) stopgap until the runtime is known-good.
exec "$JAVA_BIN" \
  -XX:-UseBASE64Intrinsics \
  -Djdk.serialFilter='!*' \
  -Dawt.useSystemAAFontSettings=on \
  -Dswing.aatext=true \
  -cp "/usr/lib/tpost/lib/*" \
  social.tbone.desktop.DesktopMainKt "$@"
```

* **Fixes:** the reported install failure; gives a real error instead of a class-file
  version exception; immediately reduces CVE exposure.
* **Does not fix:** we still inherit whatever JDK the distro ships, so on a distro
  that has not backported 21.0.13.1 we are still exposed (the flag covers this CVE,
  not the next one).
* **Effort:** ~2 hours including a rebuild and a container test matrix.
* **Compatibility check before shipping:** `-Djdk.serialFilter='!*'` is safe here
  (kotlinx.serialization, not Java serialization) but should be smoke-tested;
  `-XX:-UseBASE64Intrinsics` costs a few percent on Base64-heavy paths — irrelevant
  at T-Post's volumes, and removable once a fixed JVM is confirmed.

### 5.3 Option C — Drop the dependency entirely, detect at runtime

No `Requires: java`, only `Recommends:`/`Suggests:`, and the launcher gate above.

* **Pro:** package installs everywhere, immediately; nothing to maintain per distro.
* **Con:** every offline/air-gapped or minimal install gets a working install that
  aborts at first launch. For a GUI app that is a bad first run, and it converts a
  resolvable package error into an unresolved runtime error.
* **Effort:** ~1 hour. **Verdict:** acceptable as an *interim* release valve, not as
  the destination.

### 5.4 Option D — AppImage / portable tarball as the primary Desktop artifact

Ship a self-contained AppImage (or the `jpackage` app-image as `tar.gz`) and keep
`.deb`/`.rpm` as thin wrappers or drop them.

* **Pro:** the runtime travels with the app (Option A's benefits), works on any
  glibc distro including ones with no `java` at all; no root; no repo.
* **Con:** new release-engineering surface (AppImage tooling, FUSE expectations),
  and the Flatpak already covers "sandboxed, auto-updating, bundled runtime" on most
  desktops.
* **Effort:** ~1–2 days. **Verdict:** worth doing *after* A, not instead of it.

### 5.5 Option E — Native binaries (GraalVM `native-image` / Mandrel)

Compile the desktop client to a native executable.

* **Security:** removes HotSpot from the product entirely — Java2Shell, and this
  whole class of CVE, stops applying. GraalVM native-image is explicitly listed as
  *not affected* by CVE-2026-114938.
* **Reality check:** Compose Desktop/Skiko relies on reflection, JNI and AWT; a
  Porting Blueprint already exists in this workspace and the effort is measured in
  weeks, not days. Cold-start and memory wins are real, packaging wins are real,
  but this is a 1.0 conversation.
* **Verdict:** keep as the long-term direction; do not let it block the fix.

### 5.6 Option F — Do nothing but document

Rejected. The package is *uninstallable* for a class of users, which is a release
blocker independent of any CVE, and the CVE workaround is a one-line flag.

### 5.7 Decision matrix

| | Fixes install? | Controls JDK patch level? | Package size | Effort | Maintenance load |
|---|---|---|---|---|---|
| **A** bundled jlink runtime | ✅ removes the dep | ✅ ours | +20–35 MB | ~1 day | quarterly rebuilds + CVE triage |
| **B** rich dep + launcher gate | ✅ (correct names) | ❌ distro | 0 | ~2 h | low |
| **C** no dep, runtime detect | ✅ | ❌ | 0 | ~1 h | low, worse UX |
| **D** AppImage/portable | ✅ | ✅ | +35 MB | 1–2 days | medium |
| **E** native-image | ✅ | ✅ (no JVM) | −20 MB | weeks | low after landing |
| **F** document only | ❌ | ❌ | 0 | 0 | — |

---

## 6. Recommendation

1. **Ship 0.8.3 within days = Option B.** It closes the reported bug, improves the
   error message, and applies the Java2Shell stopgap. Small, testable, reversible.
2. **Ship 0.9.0 = Option A.** Bundled runtime, and from then on every T-Post release
   states its embedded JDK build (e.g. "Temurin 21.0.13.1") in
   `docs/releases/vX.Y.Z.md`, exactly like we state the APK certificate fingerprint.
3. **Keep Flatpak and, later, an AppImage as peers of the `.deb`/`.rpm`** — they
   already give users a bundled-runtime escape hatch today (Option 5.4).
4. **Revisit E when the desktop client stabilises.** Not urgent, genuinely
   attractive: it deletes a whole CVE class from the product.

Interim user-facing workaround for the reporter (until 0.8.3 is out), in the order
to suggest it:

```bash
# 1. openSUSE / SLES: install a JRE and skip the broken requirement
sudo zypper install java-17-openjdk
sudo rpm -i --nodeps tpost-0.7.5-1.x86_64.rpm     # --nodeps is safe here: the
                                                  # only wrong dep was the Java one
# 2. or use the Flatpak (bundled runtime, no system Java at all)
flatpak install flathub social.tpost.TPost
```

Document this in `docs/RELEASES.md`/README FAQ so the next report is self-service.

---

## 7. Verification plan for whichever option lands

1. **Dependency metadata:** build the package, then
   `rpm -qpR tpost-0.8.3-1.x86_64.rpm` must show exactly one Java relation and it
   must print as a rich dependency, not as a bare `java-21-openjdk`; `dpkg-deb -f
   tpost_0.8.3_amd64.deb Depends` likewise; `apk info -R` for the Alpine package.
2. **Install matrix in containers** (this is the step that would have caught the
   report): `opensuse/leap:15.5`, `opensuse/leap:15.6`, `fedora:44`,
   `almalinux:9`, `debian:12`, `ubuntu:24.04`, `alpine:3.20` — `zypper/dnf/apt/apk`
   install must succeed with the dependency auto-resolved, and `tpost --version`
   must start under `Xvfb`.
3. **Launcher gate:** with `JAVA_HOME` pointed at a Java 11 and at "no java at all",
   the message must be the three-line distro hint, exit code 1, no Java stack trace.
4. **Stopgap active:** `jcmd <pid> VM.flags | tr ' ' '\n' | grep UseBASE64Intrinsics`
   shows the flag; `java -version` of the runtime is recorded in the release notes.
5. **CVE check in CI (Option A):** a job that asserts the bundled runtime's
   `java -version` is ≥ `17.0.21.1`/`21.0.13.1`/`25.0.5.1` (whatever line we ship),
   failing the release if not.

---

## 8. Residual risks and open questions

* **A distro JVM we do not control (Option B)** can be older than the fixed builds
  for weeks; the `-XX:-UseBASE64Intrinsics` flag covers CVE-2026-114938 but nothing
  else. This is an argument for A, not against B.
* **Bundled runtime (Option A)** makes us the CVE responder for a JVM. Budget a
  quarterly rebuild and a documented 72-hour hotfix process, otherwise A is strictly
  worse than B over time.
* **`-Djdk.serialFilter='!*'`** is a hardening guess, not a finding; validate before
  shipping and drop it if anything regresses.
* **Alpine daemon exposure** deserves its own look: it decodes attacker-influenced
  Base64 and users are told they can bind it to a network interface. If we keep that
  documented, the daemon should get the same flag *and* a note in its docs.
* **The DM inbox** is the feature that will turn desktop's latent NIP-44 path into a
  live remote path into `Base64.Decoder`. Harden first.
* **Android** requires no action for this CVE; treat it as a useful reminder that
  "T-Post runs Java" is only true for two of the four artifacts.

---

## Appendix — sources

* SecurityCipher, *Inside Java2Shell (CVE-2026-114938)*, 2026-11-19 — hardware gate,
  trigger shapes, `-XX:-UseBASE64Intrinsics` control result.
* threatdefence.com, *Java4Shell CVE-2026-114938: Java 17 to 27 Fixes and Hunting*,
  2026-11-22 — fixed build numbers, exploit-effort table, KEV/GreyNoise status.
* pentestit.com, *Java4Shell: Exposure, Fixes and Detection*, 2026-11-18 — Oracle
  affected/fixed matrix per product line, Java 8/11 unaffected.
* beamreach.ai, *Java2Shell / Java4Shell: What's Known*, 2026-11-17 — early status and
  the "confirmed vs reported" framing.
* JFrog Security Research, *Java4Shell: What We Know*, 2026-11-17 — corruption→RCE
  mechanics, heap grooming, JavaBleed.
* oufrid.com, *Critical Java vulnerability (Java2Shell/Java4Shell)*, 2026-11-20 —
  vendor patch lag on 2026-11-18/19, `/proc/cpuinfo` check.
* rpmfind.net package pages for `java-21-openjdk-headless` (openSUSE Tumbleweed) —
  `Provides: java-headless, jre-headless, java-21-headless`; and openSUSE/SUSE
  advisories for `java-21-openjdk` on Leap 15.6.
* wheels-dev/wheels PR #4237 (2026-10-04) — real-world evidence that Fedora 44 ships
  only `java-25-openjdk`/`java-latest-openjdk` and that
  `(java-21-headless or java-headless >= 1:21)` is the portable rich-dependency form.
