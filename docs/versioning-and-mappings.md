# Version Support & Mappings Strategy

How new Minecraft versions are added, how the agent resolves obfuscated names, the Mojang mappings
**licensing** reality, and the storage model. The durable research below (the license, the 2026
de-obfuscation cliff, the storage layers) is unchanged; the "how it works today" sections describe the
**implemented** `MappingProvider`/`MappingTable` split and the per-fragment version profiles.

The two original design questions this answered:

1. How are new Minecraft versions added, and how should that improve? (§§1, 5, 6.)
2. The proposal: "save all release-Minecraft obfuscation mappings into the repo and work out the agent
   per version from them." — answered in §3, with the licensing caveat that shapes the solution.

---

## 1. How adding a version works today

```
launch --version <id>
   │
   ▼
McVersion.parse(id)            — recognises three coexisting ID families (release 1.x[.y][-pre/-rc],
   │                             old weekly snapshots NNwNNx, and the calendar YY.drop[.patch]
   │                             [-pre-/-rc-/-snapshot-N]); orders by family, not lexically.
   ▼
VersionProfiles.select(v)      — first profile (narrow→broad) whose supports() is true. Profiles are
   │                             composed from per-FeatureGroup binding fragments + a supports() window;
   │                             a narrow window exists only where the verifier proved drift.
   ▼
MappingProvider.load(gameDir, id, keepMembers)  → a typed MappingSource:
   │   Obfuscated(MappingTable)   parsed from versions/<id>/client.txt
   │   IdentityRuntime(MappingTable)  the 26.x deobfuscated era (identity lookup, no download)
   │   MissingMetadata | DownloadFailed | ParseFailed   → safe-mode (UI disabled), NEVER identity
   ▼
MemberResolver.resolveAll(profile, table, loader)
   │   CORE first, failures PROPAGATE (UI off);  every other FeatureGroup try/catch (degrades alone)
   ▼
MinecraftBindings → MinecraftBridge ready (or NoopNetworkUi safe-mode)
```

`MappingProvider` (acquisition/IO) is split from `MappingTable` (pure Mojmap→obf lookup: `identity()` +
`obfClass`/`obfMethod`/`obfField`), so the table is unit-testable without IO and the integrity controls
live in one place. Both `MemberResolver` and the hook target builder read only the pure `MappingTable`,
so the obfuscated outputs both consumers depend on are byte-stable.

**To add a version** (per the `VersionProfile` contract): if every signature matches, widen the
existing profile's `supports()` window and add the matrix row — no profile hand-edits. If a few
signatures drifted, add a narrow window (or a fragment variant for the drifted `FeatureGroup`), change
only the drifted `MemberBinding`s/`HookSpec`s, and narrow the ranges. The cross-version check is
`npm run verify:versions` → `VersionVerify`, which resolves the profile's bindings/hooks against each
release's real `client.txt` **without launching the game** and prints a per-`FeatureGroup` OK/DEGRADED
report.

This is the same stable-key → per-version-binding pattern that Mixin refmaps and Fabric intermediary
use. The four gaps the 2026-06-02 audit raised against it (§2) are now **closed** — recorded below so
the history is legible.

## 2. The four original gaps — all resolved

### G1 — dead native-widget `CORE` bindings — **RESOLVED**

The immediate-mode overlay draws everything via `GuiGraphics.fill/drawString` and uses zero native
`Button`/`EditBox` widgets, yet ~14 `CORE` bindings once described that dead native-widget API, so a
signature drift in `Button.builder`/`EditBox.<init>` on a future version would disable the whole UI for
nothing. Those bindings were deleted; the genuine CORE surface is now the overlay essentials
(Minecraft instance/font, `GuiGraphics` fill/drawString/scissor/pose, `Component.literal`, `Screen`
width/height, the Title/Pause classes, the toast bindings). `CoreBindingsAreOnlyOverlayEssentialsTest`
+ `EveryBindingReachableTest` pin this — no dead binding can grow back into the mandatory surface.

### G2 — `load()` conflated "mappings unavailable" with "identity runtime" — **RESOLVED**

`MappingProvider.load(...)` now returns a typed `MappingSource` (sealed):

```
Obfuscated(MappingTable)        parse the table
IdentityRuntime(MappingTable)   ONLY when version metadata proves the deobfuscated era (≥ 26.1)
MissingMetadata                 no gameDir / no <id>.json
DownloadFailed                  fetch threw / non-2xx / integrity failure
ParseFailed                     client.txt unreadable
```

`MissingMetadata`/`DownloadFailed`/`ParseFailed` are **safe-mode UI-disable, never identity**, so a
transient network failure on a genuinely obfuscated version no longer silently runs against wrong
names. `MappingsLoadStatesTest` covers every branch.

### G3 — "supports 1.20.2+" asserted, not verified — **RESOLVED (mechanism in place)**

`VersionVerify` resolves each profile's bindings/hooks against real `client.txt` and emits a
machine-readable support matrix; `VersionMatrixTest` re-resolves the committed `CORE-OK` rows so the
claim is regression-protected rather than resting on the newest-version fallback. The CI version-verify
lane runs it on a schedule against cached mappings.

### G4 — calendar (26.x) releases parsed as "newest" on identity mappings — **RESOLVED**

`McVersion` recognises the calendar scheme as a distinct, orderable family, so a calendar-era identity
profile owns 26.x and is selected ahead of the broad modern profile; the identity-runtime path verifies
against the client jar's class metadata (there is no `client.txt`) and bypasses download entirely.

## 3. Mappings storage & licensing — the proposal, corrected

> Collecting all release obfuscation mappings and working out the agent per version is the right
> *workflow*. But **committing the raw `client.txt` files is what Mojang's license forbids**, which
> shapes the storage model. A *derived* approach gives the same benefit, legally and far smaller.

### 3.1 The license (researched, high-confidence)

Every modern `client.txt` carries this header verbatim:

> "(c) 2020 Microsoft Corporation. These mappings are provided "as-is" … You may copy and use the
> mappings for development purposes, but **you may not redistribute the mappings complete and
> unmodified.** … Use and modification … is governed by the Minecraft EULA."

- **Committing raw, complete `client.txt` into git = redistribution of "complete and unmodified"
  mappings = the prohibited act.** Pushing to a remote *is* distribution; there is no private-repo
  carve-out (a private repo only lowers enforcement likelihood).
- A **derived, minimal, reformatted slice** (only the classes/members the active profiles reference,
  emitted in a non-ProGuard format) is neither "complete" nor "unmodified" — the property that keeps it
  defensible. This is what Parchment ships and what Fabric Loom does (download + cache at build time,
  never vendor).
- Size reality: ~39 release `client.txt` files since 1.14.4 ≈ ~299 MB raw (~43 MB even after git's
  zlib compression) of permanently-churning history if committed. A profile-scoped slice is a few
  hundred KB.
- Fully libre alternative: **Fabric Yarn / intermediary is CC0** and can be committed — but it gives
  Yarn names, not Mojang's exact official names. Use it only if the agent does not need exact Mojmap
  names (it currently does, because the bindings are written in Mojmap).

> Engineering research, not legal advice. If the repo is distributed publicly, have a lawyer review the
> plan to commit derived slices.

### 3.2 Three-layer storage model

| Layer | What | Committed? | Why |
|---|---|---|---|
| **1. Version matrix** | `config/minecraft-versions.json` — per version: `id`, `releaseTime`, `metadataUrl`, `mappingKind`, `client.txt` `sha1`+`size`, selected `profileId`, per-`FeatureGroup` + per-`HookKind` status, `verifiedAt` | **Yes** | Pure factual metadata from Mojang's manifest. Tiny, diffable, the evidence record. |
| **2. Full `client.txt` cache** | downloaded on demand into `versions/<id>/client.txt`, verified against the manifest `sha1`+`size` | **No (gitignored)** | The "complete and unmodified" file the license forbids redistributing. A build artifact, like Loom's cache. Never packaged into the jar. |
| **3. Derived minimal slice** | generated: only the classes/members the active profiles reference, reformatted, tagged with source `id`+`sha1` | **Yes (after the licensing call)** | Lets offline tests resolve bindings without the raw map. Few hundred KB. Reproducible from layers 1+2. |

So "save all mappings into the repo" becomes: save the matrix (always) and the derived slices (after the
licensing call); cache the raw maps but never commit them.

### 3.3 The 2026 obfuscation cliff — gate identity on version, not on a missing key

Researched, high-confidence:

- Minecraft Java moved to **calendar versioning** in the Spring 2026 drop. `1.21.11` (2025-12-09) was
  the last `1.x` release.
- **Starting `26.1-snapshot-1` (2025-12-16), Mojang stopped obfuscating the client/server jars.** `26.x`
  version JSONs carry only `{client, server}` downloads — no `client_mappings`/`server_mappings`. The
  shipped jar uses official names at runtime; intermediary ceases to exist for `26.x`. `26.x` also
  requires **Java 25**.

Therefore "no `client_mappings` ⇒ identity/Mojmap runtime" is correct **only for versions ≥ 26.1**. For
every version `19w36a … 1.21.11` the jar is genuinely obfuscated and ships `client_mappings`; there a
missing/failed mapping must be an **error (safe-mode)**, never identity. The typed `MappingSource` plus
the version check (`id ≥ 26.1` / `releaseTime ≥ 2025-12-16`) implement exactly this — a transient
download failure on an old version is `DownloadFailed`, not "unobfuscated".

## 4. The mappings integrity controls (implemented)

The `Obfuscated`-yielding download path in `MappingProvider`:

- reads `downloads.client_mappings.sha1` + `size` from the version JSON;
- enforces **HTTPS-only** (rejects a non-`https` URL before any request) and `followRedirects(NORMAL)`;
- downloads to a sibling **temp file**, verifies status + byte count + SHA-1, then
  `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)` onto `versions/<id>/client.txt` — so a killed JVM or a
  dropped connection can never leave a truncated, silently-accepted cache;
- on any mismatch: delete the temp file and yield `DownloadFailed` (safe-mode).

The `IdentityRuntime` (26.x) path never touches the network. Premain reads only an **already-cached**
`client.txt` (no IO on the premain thread); a missing cache this run drops to `NoopNetworkUi` and a
background prefetch warms the next launch. `MappingsIntegrityTest` covers SHA-1 mismatch → safe-mode +
cache deleted, `http://` rejected, redirect followed, size-mismatch-before-hashing, and the identity
bypass.

## 5. Profile composition

Profiles are composed from small per-`FeatureGroup` binding **fragments** + a `supports()` window
rather than one monolithic table. Introduce a narrow window **only where the verifier proves drift**
(do not pre-create from guesses). Current windows reflect real verifier evidence:

- a full-modern window before the texture/blit drift;
- a `GuiGraphics` blit / `RenderType.guiTextured` → `RenderPipelines.GUI_TEXTURE` drift window (and the
  1.21.6 "drawString needs explicit alpha" change), isolated;
- an avatar/operator/input-hook drift window, isolated;
- the calendar-era identity window (verified against the client jar's class metadata).

Keep the text/fill primitives in CORE (so safe-mode triggers if they truly break) but keep
`blit`/textured-icon members in their own group so icon-API churn degrades to pixel icons rather than
disabling the panel.

## 6. Runbook: "add Minecraft version X"

1. Fetch `version_manifest_v2.json`, find X, resolve `client_mappings.url` (or detect identity when
   absent **and** `X ≥ 26.1`).
2. Download + cache `client.txt`; the provider verifies `sha1`+`size`.
3. Run `npm run verify:versions`; regenerate `config/minecraft-versions.json` (and the derived slice).
4. Read the verdict:
   - **CORE + hooks resolve cleanly** → the only change is the matrix row + widening the existing
     `supports()` window. No profile hand-edits.
   - **Drift flagged in group Z** → hand-edit only fragment Z (or add a narrow window), re-run.
5. `gradlew --offline test` must stay green; the CI matrix gate must pass.

## 7. Checklist when touching versions

- [ ] No new obfuscated literal names — everything goes through `MappingTable`/`MemberRef`.
- [ ] No new `CORE` binding unless the overlay genuinely cannot draw without it.
- [ ] No raw `client.txt` committed; only the matrix (+ derived slice after the licensing call).
- [ ] Identity chosen only when proven (`<id>.json` has no `client_mappings` AND `id ≥ 26.1`).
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
