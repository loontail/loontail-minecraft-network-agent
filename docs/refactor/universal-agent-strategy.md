<!-- Authored by a multi-round agent workflow (26 agents: research -> cross-critique ->
     meta-critique -> design panel -> red-team -> synthesis), web- and source-grounded,
     with the classloader backbone empirically simulated on JDK 25. 2026-06-07. -->

# Loontail Network — One `-javaagent` Jar, All Loaders, All Versions: The Definitive Recommendation

## 0. Verdict

**Yes — a single startup `-javaagent` jar that renders one feature-set across vanilla, Fabric, Quilt, and NeoForge (classic Forge optional) and across all current and future MC versions is achievable and supportable.** It is *not yet built*; the repo today gates the Fabric/Quilt overlay to safe-mode (`LoontailNetworkAgent.java:151-155`) and has no bootstrap bridge. The design below is one packaging change + one mapping-descriptor fix + one render z-order/HUD addition + per-loader live validation away from true. Every load-bearing claim below is either JVM-spec-confirmed, source-confirmed, or explicitly flagged as **live-gated** (must run before it can be called proven).

The recommended design is the **Bootstrap-Bridge One-Jar Agent (BBA)**. The classloader backbone is now empirically confirmed on JDK 25 against the real Fabric `KnotClassDelegate`/`KnotClassLoader`/`KnotCompatibilityClassLoader` and cpw `TransformingClassLoader` sources. The residual risk concentrates entirely in three live-runnable gates (Fabric/Quilt Knot+Mixin, NeoForge **26.1's rewritten** loader, and 1.21.6+/26.x render correctness) — and every failure mode degrades to the existing `NoopNetworkUi` (overlay off, network on), never a crash.

**Caveats that cap the verdict (all corrected per red-team, none fatal):**
- The classloader mechanism is **empirically proven in a JDK-25 simulation**, not yet on a live Knot/FML client with Mixin + remap interaction.
- NeoForge **26.1 ships a newly-rewritten in-house FML classloader** (dropped securejarhandler/`ModuleClassLoader` in 2025) that has **not** been source-read this pass — the NeoForge column is source-grounded only for the legacy ≤1.21.x cpw line and *inferred* for 26.1.
- The "feature once → everywhere" claim holds **strongly for social/UI/network features** but the per-version cost is **relocated into the ops layer**, not eliminated — and the overlay lives in the one MC subsystem (GUI render pipeline) Mojang is actively rewriting, so "structural render change" is this overlay's *modal* per-version event, not a rare one.
- Bootstrap-append disables AppCDS for the run (measurable startup cost; Phase D2).
- The injected `INVOKESTATIC` ABI becomes frozen-forever once call sites are burned in.

---

## 1. The Architecture

### 1.1 Classloader bridge — one jar, two class realms, bound at premain

**Packaging.** Move the two `java.base`-only types out of `…minecraft.hooks` (where they currently sit alongside `HookDispatcher`/`ScreenTransformer`/`Hooks`, which reach `java.net.http` and shaded ASM) into a **new dedicated package `com.loontail.bridge`**:
- `com.loontail.bridge.LoontailHooks` — the `INVOKESTATIC` targets (byte-stable ABI).
- `com.loontail.bridge.HookSink` — the callback interface (only `Object`/primitive signatures).

The jar ships **two class realms**:
1. **Bootstrap realm** — a tiny pre-built `loontail-bridge.jar` containing **exactly** `LoontailHooks.class` + `HookSink.class`, java.base-only, **zero incidental synthetics** (no lambdas/anon-classes/switch-desugaring — a stray `Foo$1` could shadow a boot class). Excluded (`com/loontail/bridge/**`) from the outer shadowJar.
2. **App realm** — everything else (net-core/`java.net.http`, UI, ASM, version profiles, `HookDispatcher`) on the system/app loader where `-javaagent` already puts it.

**Premain order (before `addTransformer`):**
```java
instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(bridgeJar));
```
`loontail-launcher` (which already adds the `-javaagent` arg) **places `loontail-bridge.jar` as a sibling file** beside the agent; premain opens it **read-only** (no extraction, no network). This honors the H-nonblocking invariant — but **amend the invariant text** to "no unbounded network IO + at most one bounded local read of the pre-placed bridge," and re-run `PremainNoIoTest` against the new premain (it is a network/`client.txt` tripwire, so a read-only sibling open does not trip it — confirmed at `PremainNoIoTest.java`).

**Why it resolves under each loader — with the corrected mechanism (red-team fix):**

| Loader | Resolution path (corrected) |
|---|---|
| Vanilla (AppClassLoader) | parent-first: app → platform → bootstrap (trivial) |
| Fabric Knot / Quilt (Knot fork) | For a bootstrap-appended class, **both `sys.getResource` and `platform.getResource` return `null`** (empirically measured on JDK 25). `KnotClassDelegate.loadClass` therefore takes the **`url == null` branch (line ~238)** → `PLATFORM_CLASS_LOADER.loadClass(name)` → delegates parent-first to bootstrap → succeeds. **The "hasn't been exposed to the game" refusal (`isValidParentUrl`, line ~245) is NEVER reached** because `url` is null. Do **not** describe the `PLATFORM_CLASS_LOADER.getResource != null` clause as the escape hatch — it is a red herring, irrelevant here. |
| Quilt `KnotCompatibilityClassLoader` | extends `URLClassLoader`, passes `getParent()` (system) as `parentClassLoader` to the **same** `KnotClassDelegate` → identical bootstrap reachability. |
| NeoForge ≤1.21.x (cpw `TransformingClassLoader`) | production constructor passes **no parent** → `parentLoader == null` → `fallbackClassLoader = getPlatformClassLoader()` directly (there is **no** app/system loader in the chain). An unowned package does `getPlatformClassLoader().loadClass(...)`, which **delegates parent-first to bootstrap**. Conclusion holds via **platform→bootstrap parent delegation**, not via an "app-loader parent." |
| NeoForge 26.1 (rewritten in-house FML loader) | **Inferred, not source-read.** The 2025 rewrite "aligns with how the JDK classloader for modules works" (parent-first → platform → bootstrap), so resolution almost certainly still works — but this **must be source-read and live-tested separately** from the cpw line (Gate 2b). |

**Module access (NeoForge named game module → bootstrap unnamed module).** The Oracle `java.lang.instrument` spec states verbatim: *"the Java virtual machine arranges for the module of transformed classes to read the unnamed module of both class loaders."* `jdk.internal.module.Modules.transformedByAgent` calls `addReads()` to **both** unnamed modules. Because **our live `ClassFileTransformer`** injects the `INVOKESTATIC`, every game class calling the bridge is **transformed-by-construction**, so the read edge is auto-added — no `IllegalAccessError`. (The JaCoCo #545 failure is the *reverse, offline-instrumentation* direction we don't use.) Sound and spec-confirmed; live-gated only.

**Jar-purity — corrected justification (red-team fix).** Leaving the bridge in *both* the outer jar and bootstrap does **NOT** cause a `LinkageError` on vanilla or Fabric: the system/AppClassLoader is parent-first and consults bootstrap before its own URLs, and Knot reaches the bridge only through system→bootstrap delegation — so app-side and game-side collapse to the **same** bootstrap `Class` (empirically `SAME-CLASS = true` even in the co-presence negative control). **Jar-purity is still load-bearing**, but as **hygiene**, not as the thing preventing a `setSink` crash:
- against the documented synthetic-class `IllegalAccessError` (`C$1` shadowing a boot class),
- for AppCDS clarity/diagnostics,
- to prevent a child loader ever defining the bridge **locally** (e.g. if it were ever in a mod set).

**App-side bind.** `HookDispatcher` (app loader) implements `HookSink`; `LoontailHooks.setSink(...)` hands it across. Already wired at `LoontailNetworkAgent.java:174`. Resolves to the single bootstrap `HookSink` by parent-first delegation.

**Degradation contract (single named sink).** Route every append/bind/transform/resolve failure to `ui/NoopNetworkUi` (what `setupUi`'s `disabled()` already returns, `LoontailNetworkAgent.java:185`). `catch(Throwable)` at every transform + hook body (already present) makes a loader update unable to crash the game. Kill-criteria are observable as "overlay off, network on."

### 1.2 Mapping — version-agnostic, all loaders

**Keep the two-axis seam** (`VersionProfile` = version; `LoaderNaming` = loader). One `LoaderNaming` impl bound per loader, all offline:

| Loader / era | LoaderNaming impl | Status in repo |
|---|---|---|
| Vanilla (obf window ~1.20.2..1.21.11) | `MappingTable` from `client.txt` (SHA-1 vs version JSON `client_mappings`) | shipped |
| Fabric / Quilt (obf window) | live `FabricMappingResolver` (intermediary), IO-free | shipped (`IntermediaryNamespace`) |
| NeoForge (all ≥1.20.2) **and every loader 26.1+** | `MappingTable.identity()` | **already shipped** — `MappingProvider` short-circuits NeoForge to identity (`MappingProvider.java:95,162`) |
| Classic Forge (optional) | SRG (MCPConfig) — reserved 4th impl | not built; never on critical path |

**Blocker-1 (`IntermediaryNamespace` client.txt-vs-intermediary divergence) is latent-at-most, gated on Experiment 3.** The "JarMerger doesn't re-obfuscate" reasoning makes it *very likely* that merged-official == client.txt for the client-only CORE surface (`Screen`, `Gui`, `GuiGraphics`, `Minecraft`, `render`/`keyPressed`/`mouseClicked`/`charTyped`), but this is **not source-proven for descriptor-colliding members** — so **run the offline diff harness before claiming it retired.**

**The real defect, confirmed at source: `IntermediaryNamespace.officialMethodDescriptor()` (lines 86-99) + `typeDescriptor()` (102-117).** It hand-parses Mojmap signatures by splitting on `,`/`()`, handling primitives + `[]` only — and **mishandles generics, inner-types (`$`), simple-vs-FQ names, and varargs**. A wrong descriptor → `mapMethodName` misses → returns the input name → line 65 treats that as "unmapped" and **throws** → hook skipped → overlay silently off.

**The mapping fix — corrected (red-team fix, the synthesis's "pass null" was unsafe):**
`FabricMappingResolver.mapMethodName(namespace, owner, name, descriptor)` keys by owner+name+**descriptor** and returns the **input name unchanged on a miss**; null-descriptor paths are not contractually legal and NPE in related remapper code (Fabric issue #397). So you **cannot** pass null/name-only for overloaded CORE members (`Screen.render`/`renderBackground` — the exact colliding members) — that makes them throw → overlay-off. Choose **one** of:
- **(A) preferred — relocate the descriptor to offline data, don't reconstruct it.** Source the correct *official* descriptor from the `net.fabricmc:intermediary:<ver>:v2` tiny file's **own** official namespace (offline, SHA-1 verified, daemon-prefetched per ADR-0013). For overload-unambiguous members, name-only is fine; for ties, use the v2-sourced official descriptor. This **deletes the hand-parser** as code — but honestly **relocates** the correctness dependency to a data source, it does not vaporize it.
- **(B) fallback — harden the parser.** Keep reconstruction but fix generics/`$`/FQ-name/varargs, with a unit test over the exact CORE `MemberRef` set. (The runner-up's position; not as clearly inferior as the synthesis claimed.)

Either way, **keep throw-on-unmapped** (the `LoaderNaming` contract). The ASM transformer and reflective `MemberResolver` read the same `LoaderNaming` object, so burned-in and reflected names cannot drift.

### 1.3 Hook seam — raw ASM, the 26.x render answer, and two required additions

**Keep** raw-ASM `INVOKESTATIC` injection via the global `ClassFileTransformer` (confirmed live: it instruments Fabric's already-remapped intermediary classes per-class at `defineClass`, after remap/Mixin). Seams are declared per `VersionProfile` as `HookSpec`; feature/UI/network only ever call stable `LoontailHooks` ops.

**Already shipped (do not re-do):** render enter/exit exception-pairing — `ScreenTransformer` injects `onRenderEnter` at entry, `onRenderExit` before every `RETURN` + a catch-all handler (`ScreenTransformer.java:181,247,268`). Input covers both eras (descriptor-based event-record vs primitive detection for the 1.21.9 `KeyEvent`/`MouseButtonEvent`/`CharacterEvent` break).

**26.x render-state answer:** `extractRenderState`/`GuiGraphicsExtractor` are **pure name drift** already encoded in `Profile_26_1` (confirmed: 5 name overrides, same param layout, ASM unchanged — the dossier's "26.x leaks as `has()` branches" is **false**). From the caller's view drawing inside the hook still **paints** — *but this is unproven live and threading is the landmine* (see below).

**Two required additions for "appears everywhere, on top":**

1. **Own-layer submit (1.21.6+/26.x correctness — a CURRENT bug, not a future risk).** From 1.21.6 the GUI uses `GuiRenderState` with strata; **within a stratum, z-order is a sort over (scissor, RenderPipeline, TextureSetup), NOT submission order.** A tail submit without opening a new layer **may render the overlay UNDER widgets on every 1.21.6+ version.** The repo has **zero** stratum/layer references (confirmed), so `HookDispatcher`'s "lands on top exactly once" is **currently false from 1.21.6 onward.** **Fix:** in the `onRenderExit` path, before drawing, call a CORE `DrawOps` op that opens the top layer, **gated by a `Capability`** (no-op pre-1.21.6). **Resolve the exact API per `VersionProfile` — do NOT hardcode `nextStratum` as universal:** 1.21.x yarn `GuiRenderState` exposes `createNewRootLayer`/`goUpLayer`; the member name must be version-resolved like any other `MemberRef`.

2. **`Gui.render` HUD peer seam (coverage).** `Screen.render` runs **only with a menu open**; a persistent in-world overlay needs `Gui.render` (the HUD producer, always running). Add a `HookSpec` on `Gui.render(GuiGraphics, DeltaTracker)` [pre-1.21.6: `(GuiGraphics, float)`] as a peer of the Screen render hook; `HookDispatcher` routes both enter/exit pairs into the same overlay draw, **de-duped per frame**, and the HUD seam **also opens its own top layer**. Gated by `Capability` so a HUD-signature drift degrades to a DEGRADED `VersionVerify` row. **On NeoForge, validate against the PATCHED `Gui`/`GuiGraphics` jar** (NeoForge source-patches `GuiGraphics.java` and replicates `AbstractContainerScreen.render` in place of a super call — the Screen.render seam may miss in-world container screens; the HUD seam covers them but must be tested against the patched jar, not vanilla).

**Render threading (red-team upgraded from residual to required pre-ship gate).** The 1.21.6+ split-phase pipeline's *stated goal* is to prepare the next frame while drawing the current one; `extractRenderState` is submission, not immediate draw. `HookDispatcher`'s render-nesting state is **non-volatile and render-thread-confined by assumption**. **Assert `Thread.currentThread()` inside `onRenderEnter`/`onRenderExit` on every version** and fail loud (degrade to safe-mode + log) if extract ever runs off the render thread. Because Mojang has publicly committed to moving GUI extraction toward parallel prepare, this is a **recurring per-build verification**, not a one-time check.

### 1.4 net-core's `java.net.http` constraint

**net-core stays app-side, reached only through the bootstrap-resident `HookSink` — and a socket rewrite is explicitly REJECTED (record as an ADR so no future contributor retries it).** This is forced by the JVM invariant, not chosen: a bootstrap class may link **only** `java.base` (Oracle spec: bootstrap-deployed classes *"must link only to classes defined to the bootstrap class loader"*), and `java.net.http` is a platform-module type. The bridge is inert until `HookDispatcher` is published via `setSink`. net-core never knows which loader it runs under.

---

## 2. Maintainability Model — "feature once → everywhere" with HONEST costs

**Re-scoped per red-team (the synthesis over-claimed).** "Feature once → everywhere" holds **strongly for the top layer only** — `ui/` is verified clean of `has()`/version branches (only two explanatory comments, no code branches), and net-core has no loader imports. But **the per-version cost is relocated into the ops layer, not eliminated.**

**Adding a SOCIAL/UI/NETWORK feature** (friends entry, invite button, presence badge): written **once** against stable `LoontailHooks` ops + `Surface`/`McClient` ports, zero loader/version literals. Appears on **every loader and version at once**. **Cost: write it once.**

**Cost of a new MC version (honest):**

| Case | Cost |
|---|---|
| Identity-era (26.1+), no renames | **Zero code** — `McVersion` "assume newest" (`LoontailNetworkAgent.java:128-131`) + identity table. **But** verification is a tautology there (no `client_mappings` to resolve against — `VersionVerify` stamps these rows `verified:false`), so "it just works" is only knowable via a **manual jar-verify** (`Nextgen26JarVerify` needs a physical client.jar). Support model is currently **reactive on user reports** unless automated (see fix). |
| Identity-era WITH renames (e.g. `GuiGraphicsExtractor`) | **One** `VersionProfile` of pure name overrides + one `VersionProfiles.PROFILES` line + one `VersionVerify` row (`Profile_26_1` is exactly this). |
| **Structural render-pipeline change** (the MODAL case for this overlay) | **Three coordinated edits**: a `VersionProfile` fragment (new/dropped bindings + changed descriptors) + new `MemberRef` key(s) + new ops `has()` branch(es). `Profile_1_21_6` is the proof: it dropped 4 `poseBindings()`, added `textureIconBindings()` with a new blit descriptor + a new `RENDER_PIPELINES_GUI_TEXTURED` MemberRef + matching `IconOps`/`DrawOps` forks. This happened on **essentially every minor since 1.21.4** (prepare/extract split 1.21.6, render-state GUI 1.21.8, `GuiGraphics`→`Extractor` 26.1). |

The current repo has **7 live `has(MemberRef)` era-forks across 5 ops files** (`DrawOps.pushZ/popZ`, `AvatarOps.resolveSkin`, `HostOps` ×2, `IconOps` ×2 — all confirmed) **plus** an **un-keyed reflective ctor fork** in `IconOps.newDynamicTexture` (try/catch on `getDeclaredConstructor`, 1.21.4 vs 1.21.5, no MemberRef). This is the designed cost center — but it is real, recurring per-version cost, **not** "near-zero."

**Cost of a new loader:** a `LoaderDetector` probe + (only if it carries non-Mojmap names) a `LoaderNaming` impl. Post-26.1 every loader is identity, so a new loader on a modern version costs **only the detector probe**. Zero bridge work (the bridge couples to the JVM bootstrap contract, not any loader internal).

**Enforcement gates that keep the boundary honest:**
- **Extend `NoVersionLiteralLeakTest`** (or a sibling) to **forbid `has(MemberRef)`/era branches above the `McClient` port** (`ui/` must not; ops allowed) — the actual structural risk, currently untested. **Budget/track the ops-layer branch count** so every new fork is justified, and **delete the un-keyed `IconOps.newDynamicTexture` ctor fork** in favor of an explicit `MemberRef`/`Capability` so the verifier and matrix can see it.
- **Extend `JarPurityGate`** (currently only checks gson/asm/junit and `topLevelRootsAreExactly_com_loontail_metaInf` — confirmed): assert `com/loontail/bridge/**` is **absent** from the outer jar and **present** in the nested bridge jar, **exactly two classes, zero synthetics**; runtime smoke assert `LoontailHooks.class.getClassLoader() == null`. Note the existing top-level-roots test already permits `com/`+`loontail/`+`META-INF/`, so the bridge package fits the existing root invariant.
- **Wire `Nextgen26JarVerify` into CI** against a cached/downloaded latest 26.x+ client.jar — a renamed `GuiGraphicsExtractor`/`extractRenderState` member should **fail the build**, not silently safe-mode in front of users. This is the automated drift tripwire that makes identity-era "zero cost" *observable* instead of reactive.
- **A `HookAbiTable` (ADR-0014)** single-sources the byte-stable `INVOKESTATIC` owner+descriptors read by `ScreenTransformer`/`Hooks`/`LoontailHooks`. Today the owner is a hard-coded string at `ScreenTransformer.java:44` (`"com/loontail/network/agent/minecraft/hooks/LoontailHooks"`) and will be **duplicated across sites by the package move** — build the table as a **Track-A prerequisite** to prevent burned-in/reflected ABI drift.
- The dependency-law test keeps net-core free of agent/loader imports.

**One-loader-update-proof:** the bridge couples to the JVM bootstrap-delegation contract, **not** any loader internal. Explicitly do **not** bind `FabricLauncher.addToClassPath` (impl-internal). Keep `java.lang.reflect` (no `MethodHandle`): post-JEP-416 reflective `Method.invoke` is MethodHandle-backed and JIT-inlinable, so reflection is simpler across the obf/intermediary/identity axis at no perf cost.

---

## 3. Keep vs Change (vs the current repo)

**KEEP (unchanged):**
- `VersionProfile`/`VersionProfiles`/`MemberRef`/`Capability`/`FeatureGroup` and all `Profile_*` — including `Profile_26_1` (pure name overrides, confirmed).
- `LoaderNaming` SPI, `MappingTable`, `MappingProvider` (incl. the **already-shipped** NeoForge→identity short-circuit), `MappingSource`, vanilla `client.txt` path, `MappingTable.identity()`, `FabricMappingResolver`, `IntermediaryResolver`, `MappingResolverNotReadyException`, `LoaderDetector`.
- `HookSink` interface and `LoontailHooks` **bodies/signatures** (the ABI) — only the **package** changes.
- `ScreenTransformer` ASM (COMPUTE_MAXS, exception-paired render, consume guards) — only the `HOOKS` owner constant (line 44) changes, via `HookAbiTable`.
- The entire `ui/`, controllers, and all of net-core — untouched.
- `NoopNetworkUi` degradation path; premain-only / `canRetransform=false` model.

**CHANGE:**
- **Move** `LoontailHooks` + `HookSink` → `com.loontail.bridge`; update `HookDispatcher implements`, the `INVOKESTATIC` owner (via `HookAbiTable`), imports (incl. `LoontailNetworkAgent.java:10`).
- **Build (`build.gradle`):** emit a nested/sibling `loontail-bridge.jar` (two classes, zero synthetics); **exclude `com/loontail/bridge/**`** from the outer shadowJar (the build currently has no such exclude).
- **Premain:** `appendToBootstrapClassLoaderSearch(siblingBridgeJar)` before `addTransformer`; **un-gate** the Fabric/Quilt branch (`LoontailNetworkAgent.java:151-155`) once Phase A is live-green and Phase B lands.
- **`IntermediaryNamespace`:** relocate the official descriptor to the offline `intermediary:v2` data source (delete `officialMethodDescriptor()` as code) **or** harden it; **never pass null for overloaded CORE members**; keep throw-on-unmapped; update `IntermediaryNamespaceTest` source-of-truth.
- **`DrawOps` + `HookDispatcher`:** add the version-resolved top-layer op (Capability-gated) + the `Gui.render` HUD peer seam (dual-route, per-frame de-dup, own layer); add `Gui.render` owner+signature to `VersionVerify`/`Nextgen26JarVerify`.
- **Thread assertion** in the render hooks; make `HookDispatcher` render state thread-safe if it ever fails.
- **Gates:** extend `JarPurityGate` (bridge realm), add the `has()`-above-the-port test, wire `Nextgen26JarVerify` into CI, delete the un-keyed `IconOps` ctor fork.
- **`loontail-launcher`:** place the sibling bridge jar (new launcher contract); amend the H-nonblocking invariant text.

---

## 4. Migration Plan — decisive experiments FIRST

Run the cheapest thesis-killer first; let it gate spend on render work.

**Phase A — Bootstrap bridge + the must-run experiments. ~2-5 days + live runs.**
- A0 (prereq): build `HookAbiTable` (single-source `INVOKESTATIC` owner+descriptors).
- A1: move `LoontailHooks`+`HookSink` → `com.loontail.bridge`; rewire `implements`/imports/owner.
- A2: Gradle — nested `loontail-bridge.jar` (exactly two classes, java.base-only, zero synthetics); exclude `com/loontail/bridge/**` from outer shadowJar.
- A3: premain — open sibling bridge jar read-only, `appendToBootstrapClassLoaderSearch` before `addTransformer`.
- A4: extend `JarPurityGate` (absent-from-outer / present-in-nested / exactly-two / zero-synthetics; runtime smoke `LoontailHooks.class.getClassLoader()==null`).
- A5: `loontail-launcher` places the sibling jar; amend `PremainNoIoTest` + invariant text.
- **EXPERIMENT 1 — LIVE Fabric 1.21.4 (the architecture gate):** launch via the launcher with the bridge excluded from the outer jar. Confirm (a) injected `INVOKESTATIC` from a Knot-loaded game class resolves; (b) `LoontailHooks.class.getClassLoader()==null` at runtime; (c) `setSink` links with no `LinkageError`/`ClassCastException`; (d) overlay renders. **Also verify the live `FabricMappingResolver` becomes ready and the deferred-targets retry (`LoontailNetworkAgent.java:163-167`) catches the window before `Screen` loads** — this is the one piece the JDK-25 simulation could not exercise. *Kill the architecture if it doesn't resolve.*
- **EXPERIMENT 2a — LIVE NeoForge ≤1.21.x (legacy cpw):** transformed game class in a named module does a real `INVOKESTATIC` into the bootstrap unnamed-module bridge with **no `IllegalAccessError`**. Confirm `getPlatformClassLoader().loadClass(...)` reaches the bootstrap-appended class. (A child-`URLClassLoader` `defineClass` test does NOT exercise this.)
- **EXPERIMENT 2b — LIVE NeoForge 26.1 (rewritten loader):** first **source-read** the post-2025 FancyModLoader `loader` subproject (NOT cpw securejarhandler); confirm (a) the game-class loader's parent/fallback terminates at platform→bootstrap, (b) the game module is reachable-from-bootstrap for an unowned package. Then live-test. **A green 2a does NOT certify 26.1 and vice-versa** — they are now different classloaders.

**Phase B — Mapping minimal fix. ~0.5-2 days.**
- **EXPERIMENT 3 — offline CORE diff harness (no launch):** diff `intermediary:v2` "official" names vs `client.txt` for the exact CORE `MemberRef` set across 1.20.2/1.21.4/1.21.6/1.21.9/1.21.11. Zero divergence **retires Blocker-1**; any divergence names the exact members needing the structural official↔intermediary join.
- B1: relocate the official descriptor to the offline `intermediary:v2` source (or harden the parser); **never null for overloaded CORE members**; keep throw-on-unmapped; update the test. Un-gate Fabric/Quilt in `setupUi`.

**Phase C — Render correctness + HUD seam. ~4-7 days incl. in-game confirm.**
- C1: version-resolved top-layer CORE op + Capability wired into `onRenderExit`.
- C2: `Gui.render` HUD peer seam (per-profile `HookSpec` + dual-route + per-frame de-dup + own layer); add `Gui.render` to `VersionVerify`/`Nextgen26JarVerify`.
- C3: `Thread.currentThread()` assertion in the render hooks.
- **EXPERIMENT 4 — LIVE 1.21.6 (not only 26.x), screen open + a foreign HUD/`Screen.render` mixin:** draw at the render tail **without** opening a layer → confirm overlay renders **under** widgets; open the layer → confirm **on top**. Settles z-order + foreign-mixin coexistence.
- **EXPERIMENT 5 — LIVE 26.1:** submit into `GuiGraphicsExtractor` at the `extractRenderState` tail with the layer open → confirm it paints on top; a throw mid-extract leaves a legal layer; **log `Thread.currentThread()`** to confirm render-thread (else make the dispatcher thread-safe).

**Phase D — Parity + cost. ~1-2 days.**
- D1: re-run Experiment 1 on a **Quilt** client (Knot fork — lower risk than "by analogy" implies, the compat-CL path is bootstrap-reachable); and on NeoForge, run Experiment 4 against the **PATCHED** `Gui`/container-screen jar + a NeoForge `RenderGuiEvent` HUD to confirm transform-ordering with NeoForge's unified `ClassProcessorSet` pipeline.
- D2: **Startup-budget measurement** — with/without the bootstrap append; measure the AppCDS-disable delta (`"Sharing is only supported for boot loader classes"`) vs the launcher budget. Fallback if blown: per-loader Byte Buddy `ClassInjector` at first transform (on NeoForge's module-isolated loader this must inject into the **game-layer** loader — harder than on Knot).

**Critical path:** Experiments 1 + 2b gate the architecture (run before Phase C spend). Phase B is cheap and un-blocks the Fabric overlay. Phase C is the render bulk. **~2-3 focused weeks, dominated by real-client testing, not code volume.**

---

## 5. Ranked Residual Risks + Mitigations

1. **Live classloader resolution is empirically simulated, not proven on real Knot/FML.** The JDK-25 simulation confirms the JVM/Knot-delegation mechanism (Knot takes `url==null`→`PLATFORM_CLASS_LOADER`; SAME-CLASS=true) but NOT live Mixin/remap interaction or `FabricMappingResolver` readiness timing. *Mitigation:* Experiments 1, 2a, 2b, D1 gate the architecture; every failure degrades to NoopNetworkUi.
2. **NeoForge 26.1 ships a newly-rewritten FML loader the proof never read** (cited securejarhandler/`ModuleClassLoader`, which 26.1 dropped). Resolution almost certainly still works ("aligns with JDK module classloader") but is **inferred** for the headline future target. *Mitigation:* source-read FancyModLoader `loader` + Experiment 2b before calling NeoForge proven.
3. **1.21.6+/26.x z-order is a CURRENT bug** — without opening a top layer the overlay renders *under* widgets on every 1.21.6+ version, not just 26.x. *Mitigation:* version-resolved top-layer op (Experiment 4); do not hardcode `nextStratum`.
4. **26.x render threading** — if `extractRenderState` runs on a parallel prepare worker on any shipped build, `HookDispatcher`'s non-volatile confined state is unsound; Mojang has committed to moving this way. *Mitigation:* per-build `Thread.currentThread()` assertion (Experiment 5) as a recurring checklist item; thread-safe the dispatcher if it fails.
5. **Per-version cost is real and recurring, not near-zero** — the overlay lives in the GUI render pipeline Mojang actively rewrites; structural change is the *modal* per-version event (3-part edit each) and identity-era verification is a tautology requiring a manual jar-verify. *Mitigation:* re-scope the write-once claim to the top layer; wire `Nextgen26JarVerify` into CI; budget the ops `has()`-branch count.
6. **Mapping descriptor for overloaded CORE members** — passing null/name-only makes them throw→overlay-off. *Mitigation:* offline `intermediary:v2`-sourced official descriptor (or hardened parser with a CORE-set unit test); Experiment 3 first.
7. **AppCDS disabled** by bootstrap-append (irreversible per-run cost for a launcher product). *Mitigation:* measure vs budget (D2); Byte Buddy game-layer injection fallback.
8. **NeoForge source-patched `Screen`/`Gui` + container-screen render replication** may make the `Screen.render` seam miss in-world screens. *Mitigation:* `Gui.render` HUD peer seam, tested against the PATCHED jar (D1).
9. **Bridge ABI frozen forever** once call sites are burned in. *Mitigation:* `HookAbiTable` single-sources owner+descriptors.
10. **Zero-incidental-classes invariant** — a stray synthetic in `com.loontail.bridge` could shadow a boot class. *Mitigation:* `JarPurityGate` exactly-two-classes assertion; avoid lambdas/anon-classes/switch-desugaring in the bridge.
11. **Foreign-coremod coexistence** (a mod rewriting the same `Screen.render`/`Gui.render`) isn't guaranteed safe by `catch(Throwable)` alone. *Mitigation:* live HUD-mod smoke test (Experiment 4) + NeoForge `ClassProcessorSet` ordering check (D1).

---

## DO THIS NEXT (first 3 steps)

1. **Build `HookAbiTable` (A0) and move `LoontailHooks`+`HookSink` to `com.loontail.bridge` (A1).** Single-source the `INVOKESTATIC` owner now hard-coded at `ScreenTransformer.java:44`; rewire `HookDispatcher implements` and the import at `LoontailNetworkAgent.java:10`. This is the prerequisite that touches all call sites once.
2. **Emit the nested `loontail-bridge.jar` and exclude `com/loontail/bridge/**` from the outer shadowJar (A2), add the premain `appendToBootstrapClassLoaderSearch` before `addTransformer` (A3), and extend `JarPurityGate` (A4).** Two classes, zero synthetics, runtime assert `getClassLoader()==null`.
3. **Run EXPERIMENT 1 (live Fabric 1.21.4).** This single run gates the entire architecture: confirm the Knot-loaded game class's injected `INVOKESTATIC` resolves to the bootstrap-defined bridge, `setSink` links without `LinkageError`, the deferred `FabricMappingResolver` becomes ready before `Screen` loads, and the overlay renders. If it resolves, proceed to Experiment 3 (cheap, offline) to un-gate Fabric mapping; if it doesn't, the thesis fails for Fabric and you have lost only ~3 days, not the render work.

Relevant repo paths (all absolute): `e:\workspace\elixir\loontail-minecraft-network-agent\src\main\java\com\loontail\network\agent\LoontailNetworkAgent.java` (premain + Fabric gate lines 146-155, setSink line 174); `…\minecraft\hooks\LoontailHooks.java` + `HookSink.java` (move to `com.loontail.bridge`); `…\minecraft\hooks\ScreenTransformer.java` (HOOKS owner line 44); `…\minecraft\version\loader\IntermediaryNamespace.java` (officialMethodDescriptor lines 86-99, typeDescriptor 102-117); `…\minecraft\MappingProvider.java` (NeoForge→identity lines 95/162); `…\minecraft\ops\DrawOps.java` / `AvatarOps.java` / `HostOps.java` / `IconOps.java` (the 7 has() forks + IconOps reflective ctor fork lines 75-82); `…\minecraft\version\profiles\Profile_26_1.java` / `Profile_1_21_6.java` (drift cases); `…\minecraft\ui\NoopNetworkUi.java` (degradation sink); `e:\workspace\elixir\loontail-minecraft-network-agent\src\test\java\com\loontail\network\build\JarPurityGate.java` (extend for bridge realm); `…\src\test\java\com\loontail\network\agent\PremainNoIoTest.java` (amend for read-only sibling open); `…\build.gradle` (shadowJar block lines 78-91 — add bridge exclude).