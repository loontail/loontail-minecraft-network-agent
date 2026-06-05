# Version Support & Mappings Strategy

Date: 2026-06-02
Author: Claude (Opus) deep-audit pass — supplements `agent-architecture-audit.md` §"Recommended
Version/Mappings Architecture" with web-researched licensing/versioning facts, a worked storage
design, and a concrete runbook.

This is the design doc for the user's two questions:
1. **How are new Minecraft versions added today, and how should that improve?**
2. **The proposal: "save all release-Minecraft obfuscation mappings into the repo and work out the
   agent per version from them."** — answered below, with a critical licensing caveat that changes
   the shape of the solution.

---

## 1. How adding a version works **today**

```
launch --version <id>
   │
   ▼
McVersion.parse(id)            McVersion.java:31  — regex ^1\.(\d+)(?:\.(\d+))?$
   │  match → (release,patch)            non-match (snapshot/calendar/garbage/blank) → NEWEST=Integer.MAX_VALUE
   ▼
VersionProfiles.select(v)      VersionProfiles.java:25 — first profile whose supports() is true
   │  only ModernProfile registered; supports = isAtLeast(20,2) → true for everything ≥1.20.2 AND every NEWEST
   ▼
Mappings.load(gameDir,id,profile.mappedClasses())   Mappings.java:72
   │  find versions/<id>/client.txt, else read versions/<id>/<id>.json → download client_mappings → cache
   │  if not found → identity()           (every name resolves to itself)
   ▼
MemberResolver.resolveAll(profile, mappings, loader)   MemberResolver.java:53
   │  CORE first, failures PROPAGATE (UI off);  other groups each try/catch (degrade independently)
   ▼
MinecraftBindings → MinecraftBridge ready (or safe-mode disabled)
```

**To add a version today** (per `VersionProfile` javadoc): if all signatures match, just widen
`ModernProfile.supports`; if a few drifted, copy the nearest profile, change only the drifted
`MemberBinding`s/`HookSpec`s, and narrow both ranges; register in `VersionProfiles`. The
cross-version check is `verify-versions.ps1` → `VersionVerify`, which resolves the profile's
bindings/hooks against each release's real `client.txt` **without launching the game** and prints a
per-`FeatureGroup` OK/DEGRADED report.

This is a genuinely good design (it is the same stable-key → per-version-binding pattern that Mixin
refmaps and Fabric intermediary use). The problems are not the shape — they are four specific gaps.

## 2. The four gaps that undercut cheap version support

### G1 — Dead native-widget bindings are `CORE`, so drift disables the whole UI for nothing  *(HIGH)*

The immediate-mode overlay draws everything via `GuiGraphics.fill/drawString` and uses **zero** native
`Button`/`EditBox` widgets. Yet 14 `CORE` bindings still describe that dead native-widget API
(`BUTTON_BUILDER*`, `EDIT_*`, `SCREEN_ADD/REMOVE_WIDGET`, `WIDGET_ACTIVE`, `SCREEN_CHILDREN`,
`BUTTON_ON_PRESS_CLASS`). Because `MemberResolver` resolves CORE first and **propagates any failure**
(`MemberResolver.java:62-66`), a signature drift in `Button.builder(...)` or `EditBox.<init>(...)` on
a future version throws during resolution and disables the entire in-game UI — even though nothing
live needs those members. `Button.Builder`/`EditBox` are exactly the kind of API that drifts.

**Fix:** delete the dead native-widget cluster (see `dead-code-inventory.md`). The genuine CORE
surface is the 16 essentials pinned in `ProfileConsistencyTest.java:51-58` (Minecraft instance/font,
`GuiGraphics` fill/drawString/scissor/pose, `Component.literal`, `Screen` width/height, Title/Pause
classes) + the 2–3 toast bindings. Shrinking CORE from ~34 to ~18 roughly halves the mandatory
surface every future version must satisfy.

### G2 — `Mappings.load` conflates "mappings unavailable" with "deobfuscated identity runtime"  *(HIGH)*

`load()` returns `Mappings.identity()` whenever `resolveMappingsFile` returns `null`
(`Mappings.java:74-82`), and `resolveMappingsFile` returns `null` for **five** different causes:
null gameDir/version, missing `<id>.json`, missing `client_mappings` key, **and a download/network
failure** (`Mappings.java:115-118` swallows the exception). Only the *"version JSON exists but has no
`client_mappings` key"* case legitimately means a deobfuscated runtime.

Consequence: a transient network failure (or a wrong `gameDir`) on a genuinely obfuscated version is
silently treated as an identity/Mojmap runtime. There is also an asymmetry — a **parse** failure
returns `null` (UI off), but a **download** failure returns identity (UI on against wrong names).
Under identity, `obfClass/obfMethod/obfField` echo Mojmap names verbatim and never throw "unmapped"
(`Mappings.java:219-253`), so the failure only surfaces later at the reflective lookup; for CORE it
propagates and disables the UI (no crash — degrades safely — but the UI is silently lost and no
download is ever retried).

**Fix:** return a typed result instead of a boolean identity flag:

```
sealed interface MappingSource
  OBFUSCATED(Path clientTxt)     // parse the table
  IDENTITY_RUNTIME               // ONLY when <id>.json exists AND has no client_mappings key AND version ≥ 26.1
  MISSING_METADATA               // no gameDir / no <id>.json
  DOWNLOAD_FAILED                // fetch threw / non-200
  PARSE_FAILED                   // client.txt unreadable
```

Treat `MISSING_METADATA`/`DOWNLOAD_FAILED`/`PARSE_FAILED` as **safe-mode UI disable, never identity.**
Log the selected source per version so the verifier explains *why* a version is identity.

### G3 — "Supports 1.20.2+ and everything newer" is **asserted, not verified**  *(MEDIUM)*

`ModernProfile.supports = isAtLeast(20,2)` and `McVersion` maps every unparseable/snapshot/calendar/
far-future id to `NEWEST`, so the profile claims `1.22`, `1.40`, `25w10a`, and `26.1` alike. CI
(`run-tests.ps1` → `MappingsResolutionTest`) only verifies bindings against a real `client.txt` for
the single baseline `1.21.4`. The broad claim rests on the `NEWEST` fallback, not evidence — and the
verifier already shows optional groups degrading from `1.21.6+`/`1.21.9+`, so the README's "everything
newer works with no code change" overstates reality.

**Fix:** make the verifier authoritative and commit its output as a support matrix (see §5).

### G4 — Calendar releases (26.x) parse as "newest" and run on identity mappings  *(MEDIUM)*

`McVersion`'s regex requires a literal `1.` prefix, so `26.1`/`26.1.2` fail to parse exactly like
snapshots → `NEWEST` → claimed by `ModernProfile`. `McVersion` cannot **order** them (they are
indistinguishable from a snapshot sentinel), which blocks any calendar-specific profile selection.

**Fix:** teach `McVersion` the calendar scheme as a distinct, orderable family (see §4).

---

## 3. Mappings storage & licensing — the proposal, corrected

> The user's instinct ("collect all release obfuscation mappings, then work out the agent per
> version") is the right *workflow*. But **committing the raw `client.txt` files is exactly what
> Mojang's license forbids**, and that changes the storage shape. The good news: a *derived*
> approach gives you the same benefit, legally and at a fraction of the size.

### 3.1 The license (researched, high-confidence)

Every modern `client.txt` carries this header verbatim:

> "(c) 2020 Microsoft Corporation. These mappings are provided "as-is" … You may copy and use the
> mappings for development purposes, but **you may not redistribute the mappings complete and
> unmodified.** … Use and modification … is governed by the Minecraft EULA."

- **Committing raw, complete `client.txt` into git = redistribution of "complete and unmodified"
  mappings = the prohibited act.** Pushing to a remote *is* distribution. The license has **no
  private-repo carve-out**; a private repo only lowers enforcement likelihood, it does not make it
  compliant. (Forge/cpw's official stance: do not redistribute the maps; "development purposes" is
  ambiguous and untested.)
- A **derived, minimal, reformatted slice** (only the classes/members the active profiles reference,
  emitted in a non-ProGuard format) is neither "complete" nor "unmodified" — the property that keeps
  it defensible. This is exactly what Parchment does (ships only derived data) and what Fabric Loom
  does (downloads + caches the raw maps at build time, never vendors them).
- Size reality: ~39 release `client.txt` files since 1.14.4 ≈ **~299 MB raw** (~43 MB even after
  git's zlib compression) of permanently-churning history if committed. A profile-scoped slice is a
  few hundred KB.
- Fully libre alternative: **Fabric Yarn / intermediary is CC0** and *can* be committed freely — but
  it gives stable *Yarn* names, not Mojang's exact official names. Use it only if the agent does not
  need exact Mojmap names (it currently does, because the bindings are written in Mojmap).

> This is engineering research, not legal advice. If the repo is ever distributed publicly or the
> stakes are high, have a lawyer review the plan to commit derived slices. Put the verbatim license
> header in `docs/MAPPINGS_LICENSE.md` so future contributors understand the constraint.

### 3.2 Recommended three-layer storage model

| Layer | What | Committed? | Why |
|---|---|---|---|
| **1. Version matrix** | `config/minecraft-versions.json` — per version: `id`, `releaseTime`, `metadataUrl`, `mappingKind` (`client_mappings`/`identity`), `client.txt` `sha1`+`size`, selected `profileId`, per-`FeatureGroup` status, per-`HookKind` status, `verifiedAt` | **Yes** | Pure factual metadata copied from Mojang's manifest. Safe, tiny, diffable, the evidence record. |
| **2. Full `client.txt` cache** | downloaded on demand, verified against the committed `sha1`, kept under `build/verify/...` | **No (gitignored)** | This is the "complete and unmodified" file the license forbids redistributing. Treat as a build artifact, like Loom does. Never package into the agent jar. |
| **3. Derived minimal slice** | generated: only the classes/members the active profiles reference, reformatted (Tiny v2 or a compact JSON), tagged with source `id`+`sha1` | **Yes (after the licensing call above)** | Lets offline tests resolve bindings without the raw map. Few hundred KB. Reproducible from layer 1 + 2. |

So the user's "save all mappings into the repo" becomes: **save the matrix (always) and the derived
slices (after the licensing call); cache the raw maps but never commit them.** You still get
"work out the agent per version from the mappings" — the generator in §5 reads the cached raw maps.

### 3.3 The 2026 obfuscation cliff — gate identity on version, not on a missing key

Researched, high-confidence:

- Minecraft Java moved to **calendar versioning** in the Spring 2026 drop. Live manifest (2026-06-02):
  `latest.release = 26.1.2`, `latest.snapshot = 26.2-pre-3`. `1.21.11` (2025-12-09) was the last `1.x`
  release.
- **Starting `26.1-snapshot-1` (2025-12-16), Mojang stopped obfuscating the client/server jars.**
  `26.x` version JSONs have only `{client, server}` downloads — **no** `client_mappings`/
  `server_mappings`. The shipped jar uses Mojang's official names at runtime; intermediary ceases to
  exist for `26.x` (confirmed by Mojang's "Removing obfuscation in Java Edition", the Fabric team, and
  the Minecraft Wiki). `26.x` also requires **Java 25** (`java-runtime-epsilon`).

**Therefore the project's rule "no `client_mappings` ⇒ identity/Mojmap runtime" is correct only for
versions ≥ 26.1.** For every version `19w36a … 1.21.11` the jar is genuinely obfuscated and ships
`client_mappings`; there, a missing/failed mapping must be an **error (safe-mode)**, never identity.
The fix in G2 (typed `MappingSource`) plus a version check (`id ≥ 26.1` **or** `releaseTime ≥
2025-12-16`) makes this robust. Do not rely on the absence of the key alone — a transient download
failure on an old version would otherwise be misread as "unobfuscated".

## 4. `McVersion` should recognise three coexisting ID families

A correct parser must handle all three, and must **order by `releaseTime`, not lexically** (because
`26.1` is newer than `1.21.11` despite the smaller-looking number):

1. Old weekly snapshots: `\d\dw\d\d[a-z]` (e.g. `24w44a`, **still emitted in 2026** as `26w14a`).
2. Old releases/pre/rc: `1.x`, `1.x.y`, `1.x-preN`, `1.x-rcN` (no hyphen before the number).
3. New calendar: `YY.drop[.patch]` and `YY.drop-snapshot-N` / `YY.drop-pre-N` / `YY.drop-rc-N`
   (note the **hyphens** in `-pre-`/`-rc-`/`-snapshot-`, unlike the old `-pre1`).

Today `McVersion` only matches family 2's release form and collapses everything else to a single
`NEWEST` sentinel, so it cannot tell a calendar release from a snapshot from garbage. Extend it to
recognise the calendar family as a distinct, orderable `McVersion` so a `CalendarIdentity_26_1_plus`
profile can own it and be selected before `ModernProfile`. Keep snapshots/garbage as "experimental,
assume newest" but only let the open-ended fallback claim them after the matrix has verified at least
the current latest release.

## 5. Target architecture: evidence-driven, one-command version addition

Make the verifier authoritative and reduce "add a version" to a single idempotent command.

### 5.1 Profile composition (split the 281-line monolith)

`ModernProfile` will accrete drift exceptions forever as one table. Split into small per-`FeatureGroup`
binding **fragments** and compose them per version window:

```
CoreBindings           DrawingBindings      ToastBindings
AvatarBindings         WorldHostingBindings DirectConnectBindings
TextureIconBindings    SoundBindings        HookBindings
```

A profile becomes "pick the fragment variant per group + a `supports()` range". Introduce a narrow
window **only where the verifier proves drift** (do not pre-create from guesses). Given current
verifier evidence:

- `Modern_1_20_2_to_1_21_5` — full modern, before texture/blit drift.
- `Modern_1_21_6_to_1_21_8` — `GuiGraphics` blit / `RenderType.guiTextured` → `RenderPipelines.GUI_TEXTURE`
  drift, and the 1.21.6 "drawString needs explicit alpha" change, isolated.
- `Modern_1_21_9_to_1_21_11` — avatar/operator/input-hook drift isolated.
- `CalendarIdentity_26_1_plus` — identity runtime; verify signatures against the **client jar's class
  metadata**, not `client.txt` (there is none).

Keep the text/fill primitives in CORE (so safe-mode triggers if they truly break) but keep
`blit`/textured-icon members in `TEXTURE_ICONS` so icon-API churn degrades to pixel icons rather than
disabling the panel — this is already the grouping and must be preserved through the split.

### 5.2 The committed support matrix + CI gate

`VersionVerify` should emit a machine-readable `config/minecraft-versions.json` (the §3.2 layer 1),
and CI should:

1. Read the matrix, download each version's `client.txt`, verify `sha1`, regenerate the matrix.
2. **Fail** the build when a version marked supported has a `CORE`-group or required-`HookKind`
   resolution failure, **or** when a version that previously bound a CORE member now cannot.
3. **Warn (not fail)** on non-CORE degradations and update the matrix — preserving the
   graceful-degradation contract while making CORE loss a hard stop.

This is the OpenAPI-`oasdiff` pattern applied to mappings: the verifier already computes per-version
per-group resolve status; committing it and diffing it turns "supports 1.20.2+" from a claim into a
regression-protected fact.

### 5.3 Codegen, not hand-typing

Add a `tools/` generator that, given a cached `client.txt`, resolves every active `MemberRef` and
emits (a) the matrix row, (b) the derived slice, and (c) for a *new* window, a fragment skeleton
pre-filled with the resolvable bindings and `TODO` markers only on the members that failed to resolve.
(This mirrors how multi-version mod libraries generate per-version holders from mappings, and the repo
already has a `tools/` dir hosting `IconGen`/`PreviewGen`.)

## 6. Runbook: "add Minecraft version X" (target flow)

1. `add-version.ps1 X` → fetch `version_manifest_v2.json`, find X, resolve `client_mappings.url`
   (or detect identity when absent **and** `X ≥ 26.1`).
2. Download + cache `client.txt` under `build/verify/...`; verify `sha1`.
3. Run the verifier; regenerate `config/minecraft-versions.json` and the derived slice.
4. Read the verdict:
   - **CORE + hooks resolve cleanly** → the only change is the matrix row + widening the existing
     `supports()` range. No profile hand-edits.
   - **Drift flagged in group Z** → hand-edit only fragment Z (or add a narrow window), re-run.
5. `run-tests.ps1` (offline) must stay green; the CI matrix gate must pass.

## 7. Quick checklist when touching versions

- [ ] No new obfuscated literal names — everything goes through `Mappings`/`MemberRef`.
- [ ] No new `CORE` binding unless the overlay genuinely cannot draw without it.
- [ ] No raw `client.txt` committed; only the matrix (+ derived slice after the licensing call).
- [ ] Identity is chosen only when proven (`<id>.json` has no `client_mappings` AND `id ≥ 26.1`).
- [ ] `McVersion` orders the version correctly (by family/releaseTime, not lexically).
- [ ] Verifier matrix updated; CI gate green; README version wording matches the matrix.

## References

- Mojang manifest: `https://piston-meta.mojang.com/mc/game/version_manifest_v2.json`
- Mappings license: header of any `client.txt`; `https://minecraft.wiki/w/Obfuscation_map`;
  Forge/cpw `http://cpw.github.io/MinecraftMappingData.html`
- 2026 de-obfuscation: `https://www.minecraft.net/en-us/article/removing-obfuscation-in-java-edition`;
  Fabric `https://fabricmc.net/2025/10/31/obfuscation.html`
- New numbering: `https://www.minecraft.net/en-us/article/minecraft-new-version-numbering-system`
- Loom/Parchment/Yarn storage patterns: `https://wiki.fabricmc.net/tutorial:mappings`,
  `https://parchmentmc.org/docs/getting-started`, `https://github.com/FabricMC/yarn`
