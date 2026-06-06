# Target Architecture — `loontail-minecraft-network-agent` global refactor

**Status:** design (lead architect). Execution by later agent waves, each under a green test suite.
**Companion:** [`ADRS.md`](./ADRS.md) records every decision with context/rationale/alternatives/consequences.
**Grounding:** prior audit [`../audit-2026-06-05-agent.md`](../audit-2026-06-05-agent.md), the current code under `src/main/java/com/loontail/network`, the research recommendations, and the per-area current-state maps.

This document defines the **shape we are refactoring toward**, not a step-by-step task list. It is deliberately conservative: this is a single-maintainer project, so the bar for every new layer/abstraction is "it removes a real coupling, unblocks a real test, or fixes a real bug" — never "it is architecturally tidy." Several places below explicitly say *do not split this further*.

---

## 0. The hard constraints, restated as design law

These hold in every diagram, module, and wave below. They are repeated here so no later reader has to reconstruct them.

- **C1 — Dependency-free runtime.** The shipped agent jar contains ONLY `com/loontail/**` plus relocated vendored gson + asm. JUnit 5, Gradle, Mockito, JMH, `node:test` — all test/build scope, never in the jar. This is enforced by an executable jar-purity gate (§7, ADR-0002, ADR-0011), not by convention.
- **C2 — Refactor everything, including the in-game-verified ASM/reflection core**, but **behavior-equivalent**: each load-bearing invariant (§2) is pinned by a test BEFORE its code is touched, and the diff is reviewed against the pin.
- **C3 — Green baseline at every step.** The 26 existing tests keep passing at every wave. New tests are additive; `TestMain` stays runnable until the JUnit 5 platform run reproduces all 26 green (ADR-0003).
- **C4 — Incremental + independently verifiable.** Every task ends with `gradlew --offline test` green AND `gradlew shadowJar` producing a pure jar. Never combine a behavior-equivalent core refactor with a build/test-framework change in one task (ADR-0012).
- **C5 — Maintainer standards.** All repo content in English. Comments DEFAULT to none — only `// why` for genuine workarounds/hidden invariants; decorative comments are deleted on every pass. Aggressive dead-code removal (prove deadness first). TypeScript: Biome-only (never ESLint), `private` keyword (never `#`), no explicit `any`. TS class encapsulation uses `private`.

---

## 1. Module map (text diagram) + the dependency law

The codebase keeps **package-by-feature** (ADR-0020). We are NOT introducing package-by-layer (`model/`/`service/`/`dao/`). The "modules" below are *logical layers expressed as Java packages within one Gradle source set* — there is no multi-project split (single maintainer; ADR-0020). The layering is enforced by an arrow-direction test (a small reflective/bytecode scan, §7.4), not by build boundaries.

```
                         ┌──────────────────────────────────────────────────────┐
                         │  agent-runtime  (com.loontail.network.agent)          │
                         │  composition root + lifecycle + config/log/i18n       │
                         │  LoontailNetworkAgent (premain), AgentRuntime,         │
                         │  Lifecycle, HostController, JoinController,            │
                         │  AgentEventListener, AgentSettings, AgentLog, Lang,    │
                         │  LaunchSession                                         │
                         └───────────────┬───────────────────────┬──────────────┘
              depends ↓ (constructs/owns) │                       │ depends ↓
        ┌─────────────────────────────────▼──────┐   ┌────────────▼─────────────────────────┐
        │  mc-adapter (…agent.minecraft + .ui)    │   │  net-core (com.loontail.network.core) │
        │  the Minecraft-facing hexagon           │   │  pure-JDK transport + domain          │
        │                                         │   │                                       │
        │  ── ports (the seams) ──                │   │  ── ports ──                          │
        │  McClient (driven port; bridge impl)    │   │  NetworkApi (driven port)             │
        │  NetworkUi (driving port; overlay impl) │   │  ── adapters/impl ──                  │
        │  Surface  (UI→draw seam over McClient)  │   │  NetworkApiClient (HTTP impl)         │
        │  ── instrumentation (isolated) ──       │   │  RelayManager/GuestRelay/HostRelay/   │
        │  ScreenTransformer, HookSpecTable,      │   │    SocketWebSocketPump                │
        │  LoontailHooks (ABI), HookDispatcher    │   │  SignalingClient + SignalEventCodec   │
        │  ── reflection core ──                  │   │  PresenceService / JoinService /      │
        │  MinecraftBridge (McClient impl),       │   │    NetworkSessionManager              │
        │  MemberResolver, MinecraftBindings      │   │  ── value model ──                    │
        │  MappingProvider + MappingTable         │   │  Dtos, NetworkStatus,                 │
        │  ── UI ──                               │   │    MinecraftSessionData, NetworkConfig│
        │  NetworkOverlay, Widgets, modals,       │   │  ── diagnostics port ──               │
        │    Canvas(Surface impl), Theme, …       │   │  Log (core-owned logging interface)   │
        │  ── version (pure leaf) ──              │   │                                       │
        │  VersionProfile(s), McVersion,          │   │                                       │
        │  MemberRef, FeatureGroup, Capability,   │   │                                       │
        │  MemberBinding(sealed), HookKind        │   │                                       │
        └─────────────────────┬───────────────────┘   └───────────────┬───────────────────┘
                              │ depends ↓ (only the version leaf is      │ depends ↓
                              │  cross-read; mc-adapter→net-core via     │
                              │  NetworkApi + value model)               │
                              └───────────────┬──────────────────────────┘
                                              ▼
                              ┌───────────────────────────────────────┐
                              │  vendored libs (relocated in jar)     │
                              │  com.loontail…shaded.gson  (JSON)     │
                              │  com.loontail…shaded.asm   (bytecode) │
                              └───────────────────────────────────────┘

        ┌──────────────────────────────────────────────────────────────────────┐
        │  ts-harness (scripts/)  — a SEPARATE hexagon, Biome-only              │
        │  launch.ts/clean.ts + lib/{args,agent,instance,identities,smoke}.ts   │
        │  contract with the agent = { shadowJar path, JVM args, Premain-Class }│
        │  no dependency on Java packages; only the built jar on disk           │
        └──────────────────────────────────────────────────────────────────────┘
```

### 1.1 The dependency law (acyclic, enforced)

Allowed arrows ONLY (anything else is a build-failing violation, §7.4):

| Module | May depend on |
| --- | --- |
| `version` (pure leaf) | nothing in the project (JDK `java.util`/`regex` only) |
| `net-core` | `version`? **No.** Only JDK + vendored gson. `net-core` is loader-agnostic and version-agnostic. |
| `mc-adapter` | `version`, `net-core` (its `NetworkApi` port + value model), vendored asm/gson |
| `agent-runtime` | `mc-adapter` (its ports `McClient`/`NetworkUi` + lifecycle), `net-core`, `version` |
| `ts-harness` | the built jar on disk (path + manifest) — no Java source coupling |

Key direction facts that this law fixes versus today:

- **`net-core` MUST NOT import `agent.AgentLog`** (today's only structural inversion: `SignalingClient`, `GuestRelay`, `SocketWebSocketPump` reach up into the agent layer). `net-core` logs through a **core-owned `Log` port**; `AgentLog` adapts it in `agent-runtime` and is injected at the composition root (ADR-0006). This is the single change that makes `net-core` truly leaf and testable without the agent package on the classpath.
- **UI depends on a *port*, not on the bridge.** `NetworkOverlay`/modals draw against a `Surface` interface (and reach data through a small injected port), not against the concrete `MinecraftBridge`; the bridge is the `McClient` impl behind both (ADR-0017, ADR-0018).
- **Instrumentation is isolated.** `ScreenTransformer` + `HookSpecTable` depend only on vendored asm + the `version` enums/records. `LoontailHooks` is the one sanctioned static ABI surface (bytecode can't pass a reference); it delegates to an instance `HookDispatcher` so it is a thin shim (ADR-0014, ADR-0016).
- **The composition root is the ONLY place that constructs cross-layer collaborators.** `new` of a cross-module collaborator anywhere else is forbidden and grep-gated (ADR-0010). The two sanctioned static singletons that remain are `AgentClient.get()`/the overlay handle — and ONLY because injected bytecode cannot be handed a reference (ADR-0010, ADR-0016).

---

## 2. Load-bearing invariants — the carry table

Every invariant from the task constraints, mapped to **exactly one owning module** plus the test that pins it. "Carried by" means: that module's code is the only place that can break the invariant, and the named test fails if it does. This table is the contract execution waves must not violate.

| ID | Invariant (behavior-equivalent through refactor) | Owning module | Pinned by (test, §6) |
| --- | --- | --- | --- |
| **A-premain** | `premain`-only attach; NO `agentmain`/`Agent-Class`; `addTransformer(…, false)`; `Can-Redefine/Retransform=false` in manifest | agent-runtime (manifest) + mc-adapter (registration) | `ManifestPurityTest`, `PremainNoIoTest`, `JarManifestGate` (§7) |
| **A-computemaxs** | `ClassWriter(reader, COMPUTE_MAXS)` — never `COMPUTE_FRAMES`; no obfuscated class load mid-transform | mc-adapter / instrumentation | `TransformerContractTest` (asserts COMPUTE_MAXS, rejects COMPUTE_FRAMES) |
| **A-renderhooks** | render hooks: capture `(this,gfx,mouseX,mouseY)` at ENTRY, draw at OUTERMOST tail loading only `this+gfx`; `render`/`extractRenderState` instrumented on BOTH `Screen` and `TitleScreen`; draw-once via depth | mc-adapter / instrumentation + hooks | `TransformerHookKindTest` (every HookKind defineClass-verified), `HookTargetsTest` |
| **A-renderdepth** | enter/exit exception-paired so a mid-render throw can't permanently disable the overlay (the one *fix* allowed inside the behavior-equivalent core — see §6.3) | mc-adapter / instrumentation | `TransformerRenderDepthTest` (exit-on-throw path defineClass+invoke) |
| **A-consumeguard** | input guard: `if (hook(args)) return true;` else fall through; explicit `F_SAME` frame; true-consumes / false-or-throw-falls-through | mc-adapter / instrumentation | `TransformerHookKindTest` (per kind + both descriptor shapes) |
| **A-eventshape** | one HookKind spans both eras (primitive args and 1.21.9+ `(Ljava/lang/Object;…)` event record) via `eventShape()` | mc-adapter / instrumentation + version | `TransformerHookKindTest` (event-record-shaped target) |
| **A-abi** | injected `INVOKESTATIC` target name+descriptor is a byte-exact ABI; the descriptor table is the single source of truth | mc-adapter / hooks | `HookAbiTableTest` (reflective: each `LoontailHooks` static matches the table) |
| **B-isolation** | every `transform()` and every injected hook isolated in `catch(Throwable)` → no-op/return-not-consumed; never escapes into class loading | mc-adapter / instrumentation + hooks | `TransformerContractTest` (null on non-target + corrupt buffer) |
| **C-resolveonce** | reflective members resolved EXACTLY once into an immutable `EnumMap` via Minecraft's own loader with `Class.forName(initialize=false)` | mc-adapter / reflection core | `BindingsImmutableOnceTest`, `MappingsResolutionTest` |
| **C-corefail** | CORE bind failure → `NoopNetworkUi` (UI disabled, no window, game continues); each non-CORE `FeatureGroup` soft-degrades independently; `supports(cap)` == its group fully resolved | mc-adapter / reflection core | `BridgeCoreFailDisablesUiTest`, `BridgeSoftDegradeTest` |
| **D-addprofile** | version-extensibility = add a `VersionProfile` + register in `VersionProfiles` ONLY; no version literal / era branch leaks outside `version` package (era branching keyed on `has(MemberRef)`) | version (+ guarded by a scan) | `AllProfilesConsistencyTest`, `EveryBindingReachableTest`, `NoVersionLiteralLeakTest` |
| **E-token** | token/xuid/clientId NEVER read/logged/sent; `LaunchSession` populates only `username/uuid/version/userType/gameDir`; offline online-mode dev-gated (`online = !devMode`, default false) | agent-runtime (LaunchSession, config) + net-core (api/relay/signaling header-only auth) | `LaunchSessionSecurityTest`, `SecuritySourceScanTest`, `SignalingHandshakeAuthTest` |
| **F-baseline** | the 26 existing tests stay green at every step | tooling | the migrated suite + `MinTestCountGate` (§7) |
| **G-async-race** | each async callback that mutates shared state captures a generation/epoch at issue-time and applies via `updateAndGet` only if the live epoch still matches | net-core (PresenceService) + agent-runtime (JoinController) | `PresenceServiceStateTest` + new `PresenceEpochRaceTest`, `JoinStateEpochTest` |
| **H-nonblocking** | premain synchronous path does NO socket/file/Minecraft access; all network/relay/bootstrap on the `loontail-agent-init`/`loontail-core` daemons | agent-runtime (premain) + mc-adapter (mappings cache-only at premain) | `PremainNoIoTest` (call-graph scan) |
| **I-relay** | relay is an opaque byte tunnel (no protocol parse/reorder); `request(1)` inbound + serialized `sendBinary().join()` outbound; idempotent `close()`; host vs guest tunnels tear down independently | net-core / relay | `RelayManagerCleanupTest`, new `SocketWebSocketPumpRoundTripTest` |

---

## 3. Per-module responsibilities + carried invariants

### 3.1 `version` — the pure extensibility leaf (`…agent.minecraft.version`)

**Responsibility.** Map a launch-version string → `VersionProfile`; supply a declarative binding table (`MemberRef` → Mojmap owner+signature, tagged `FeatureGroup`) + a hook list (`HookSpec` → `HookKind`). Pure data + selection. Touches no `Class`/`Method`/`ClassLoader`/mappings/asm/gson — all dependency arrows point INTO it.

**Carries:** **D-addprofile** (the whole reason it exists), part of **A-eventshape** (`HookKind` spans both eras), part of **A-renderhooks** (Screen+TitleScreen pairing expressed as HookSpecs), part of **A-consumeguard** (boolean return descriptor per input kind).

**Target changes (small, additive-first):**
- `VersionProfile` **stays a non-sealed interface** with the hand-ordered `VersionProfiles.PROFILES` registry, narrow→broad. Sealing it would force a `permits` edit per Minecraft version and break D-addprofile. A one-line `// why` on the interface records "intentionally open" (ADR-0021).
- `MemberBinding` becomes a **sealed `interface … permits ClassRef, MethodRef, FieldRef, CtorRef`** so the dummy `signature=""`/`mapped=true` on class bindings and the `unmappedMethod`/missing-`unmappedField` asymmetry become unrepresentable (ADR-0022). This is the one higher-risk version change; it migrates with `MemberResolver.resolveOne` in the same compile-checked task, behavior-equivalent (same resolved handles).
- Add `McVersion.isCalendarAtLeast(int year, int drop)` (true for CALENDAR/UNKNOWN) so the calendar era is genuinely "add one profile," symmetric to `isAtLeast` (ADR-0023, closes audit mc-version#58). Carry the pre-release ordinal as a `compareTo` tie-break (mc-version#59).
- A `// why` note on `Profile_1_20_2` names the protected-fragment override points so the inheritance-as-extension contract is discoverable.

**Do NOT:** introduce a sealed `VersionProfile`; add a DI/registry framework; let any concrete MC version string appear outside this package.

### 3.2 `net-core` — pure-JDK transport + domain (`com.loontail.network.core`)

**Responsibility.** Speak the service REST + WebSocket contract; bridge vanilla LAN TCP onto a relay WebSocket; hold the in-memory session, presence host-world state machine, join facade, and the wire value model. JDK `java.net.http` + vendored gson only. Zero Minecraft/asm/reflection. After the refactor, zero `agent` imports.

**Sub-packages and their carried invariants:**

- **`core.api`** (`NetworkApi` port + `NetworkApiClient` impl + `Dtos` + `ApiException`).
  Carries **E-token** (header-only `Authorization: Bearer`, never in URL/body/log), the non-blocking-CompletableFuture contract, and the REST trust boundary.
  Target: extract a `NetworkApi` interface (the port) with exactly the methods the domain + UI use; `NetworkApiClient` is the sole `HttpClient`-backed impl (ADR-0007). This kills the "subclass-the-concrete-class + run `super(...)`" test seam and lets the trust-boundary hardening (null-DTO → `ApiException`, capped/control-stripped error message, byte-capped body) land behind the port with a first-ever `HttpServer` contract test.
- **`core.relay`** (`RelayManager` / `GuestRelay` / `HostRelay` / `SocketWebSocketPump`).
  Carries **I-relay** and the relay half of **G-async-race**: add `volatile boolean closed` to each relay; set it first in `close()`; in the `.thenAccept` do `this.pump = started; if (closed) started.close();` and close the accepted socket on the closed path (closes audit core-relay#5 HIGH).
- **`core.signaling`** (`SignalingClient` + `SignalEventCodec` + `ServerEventListener`).
  Carries the fail-soft inbound dispatch (drop malformed/unknown events without throwing), the single-in-flight capped-backoff reconnect, and the 1 MiB frame cap. Split the 13-way gson switch into a `SignalEventCodec` (parsed `JsonObject` → typed `ServerEventListener` call) so the codec is unit-testable without poking `onText`; `SignalingClient` keeps only transport+backoff+buffer.
- **`core.presence` / `core.join` / `core.session` / `core.model`.**
  `PresenceService` carries the presence half of **G-async-race**: collapse the four `volatile`s into one immutable `record HostWorld(UUID id, WorldSessionDto world, int lanPort, boolean joinable)` in a single `AtomicReference`, stamped with an epoch; `openWorld`'s success callback compare-and-sets only if the epoch is still current; `closeWorld` bumps the epoch + clears (ADR-0009, closes audit core-session#12 HIGH). `JoinService` returns a typed `DirectConnectTarget` (host+port) instead of a bare `Integer`, owning the `127.0.0.1:` contract in one place.
  Carries **E-token** (bootstrap sends only uuid/username/accountType; the session holds the token in memory, never persisted/logged) and the dev-gated online-mode semantics (decided by the caller; presence only advertises).
- **`core.diag`** (NEW): a tiny `Log` interface (or reuse `java.lang.System.Logger`) so relay/signaling stop importing `agent.AgentLog` (ADR-0006). Injected at the root; `AgentLog` adapts it.

**Do NOT:** import anything from `agent`/`mc-adapter`/`version`; add a second `HttpClient` (one shared instance is injected from the root — ADR-0008); own executor lifecycles inside `PresenceService`/`SignalingClient` (they schedule on the injected scheduler — ADR-0008).

### 3.3 `mc-adapter` — the Minecraft-facing hexagon (`…agent.minecraft` + `…agent.minecraft.ui`)

This is the agent's trust root and the only place that knows obfuscated Minecraft. It is internally split into four concerns with a hard rule: **the UI and the instrumentation never touch reflection directly; everything goes through a port.**

**3.3.1 ports**
- `McClient` (driven port): the typed reflective facade the UI/controllers call (fill/drawString/toast/openToLan/connectToServer/worldPlayers/…). `MinecraftBridge` is the sole impl (ADR-0017). UI + `AgentClient` depend on `McClient`, so a test injects an in-memory fake instead of touching obfuscated classes.
- `NetworkUi` (driving port): the network→UI surface (`onConnected`/`refresh`/`toast`/…). `NetworkOverlay` is the graphical impl, `NoopNetworkUi` the headless impl. This is the ONLY type `agent-runtime` should depend on for UI.
- `Surface` (UI internal port): a narrow draw interface (`rect/text/ellipsize/textWidth/clip/layer/avatar/icon` + screen metrics). `Canvas` implements it over `McClient`. This is THE test seam that lets layout/hit-test/draw-order run offline (ADR-0018).

**3.3.2 reflection core**
- `MinecraftBridge` (today 639 LOC) **decomposed into capability adapters behind the same `McClient` facade**, partitioned by `FeatureGroup`: `DrawOps`(CORE), `AvatarOps`, `IconOps`, `HostOps`, `JoinOps`, `SoundOps`, `InputOps` — each holding the same immutable `MinecraftBindings` (ADR-0019). `MinecraftBridge` becomes a thin aggregator (<200 LOC) delegating to them, public method signatures unchanged so the UI compiles untouched. Each adapter keeps its exact `catch(Throwable)` isolation and `has(MemberRef)` era-branching.
- `MemberResolver` + `MinecraftBindings` unchanged in contract; gain a **package-private/test factory** `MinecraftBindings.of(Map, EnumSet)` and a package-private bridge seam accepting prebuilt bindings, so the `has()`-branch paths are unit-testable with fakes (ADR-0019). `resolveField` made symmetric with `resolveMethod` (`binding.mapped()` honored; `unmappedField` factory) so it stops being a latent trap.
- Bridge readiness state collapsed from three `volatile`s (`ready`/`failed`/`bindings`) into one published sealed state `Unbound | Ready(MinecraftBindings) | Failed`, set once under the existing `synchronized tryInit`, so "bindings non-null iff ready" is type-enforced (ADR-0017).
- **Bridge init moves OUT of the render hook** into explicit lifecycle ownership. Today `tryInit` is a side effect of `NetworkOverlay.onRender`'s first frame (`screen.getClass().getClassLoader()`), which couples readiness to the UI thread and silently blocks host/join until a frame draws. Target: capture Minecraft's loader at the **first Screen-transform hook callback** (the earliest moment MC classes exist) and have the lifecycle own `tryInit`; the overlay/controllers consume an already-or-pending-ready bridge (ADR-0017). Must preserve: bind-once, via MC's own loader, never before Screen loads.

**3.3.3 mappings (trust root)**
- Split `Mappings` into `MappingProvider` (acquisition/IO) + `MappingTable` (pure Mojmap→obf lookup; `identity()` + `obfClass/obfMethod/obfField`), so the table is unit-testable without IO and the integrity controls live in one place (ADR-0024). The provider gains: SHA-1(+size) verification against the manifest (closes audit mc-mappings#32 HIGH), atomic temp-file→rename write (no poisoned cache), HTTPS-only + `followRedirects(NORMAL)`. Both `MemberResolver` and `Hooks.targets` depend ONLY on the pure `MappingTable`, so the exact `obfClass/obfMethod` outputs both consumers need are byte-stable (shared trust root).
- **Premain mappings are cache-only**; a background prefetch warms the next launch; missing cache this run → `NoopNetworkUi` (ADR-0013, closes audit agent-runtime#19 HIGH). Carries **H-nonblocking**.

**3.3.4 instrumentation (isolated)**
- `ScreenTransformer` keeps COMPUTE_MAXS, the entry/tail render injection, the `F_SAME` consume-guard, and `eventShape()` — all pinned BEFORE any edit. The per-HookKind descriptors, today duplicated across `ScreenTransformer`/`Hooks.returnDescriptor`/`LoontailHooks`, are centralized into ONE `HookAbiTable` (single source of truth) with a reflective test asserting each `LoontailHooks` static matches it (ADR-0014, closes the silent-rename hazard).
- `LoontailHooks` stays the static `INVOKESTATIC` ABI surface but becomes a **thin shim** delegating to a swappable instance `HookDispatcher` holding `overlay` + render-nesting state, giving tests a real seam (ADR-0016). The render enter/exit becomes exception-paired (A-renderdepth fix, §6.3).

**3.3.5 UI**
- `NetworkOverlay` (today 478 LOC, three responsibilities fused) split into **Controller + Widgets + a small injected UI port** (ADR-0017): widget kit (`button/iconButton/toggleSwitch/searchField/scrollbar`) → a stateless `Widgets` taking `(Surface, pointer, hotspot-sink)`; data/network accessors → a narrow injected port so modals + the overlay stop reaching `AgentClient.get()` / `LoontailNetwork.get()`. The controller keeps only frame state + dispatch and the public `on*`/`NetworkUi` method signatures stay byte-stable for the ASM hooks. Modals receive a prepared view-model + a `Widgets` surface instead of the whole controller, inverting the dependency (ADR-0018).
- `NetworkData` becomes single-owner (all writes through it; delete the vestigial no-op `onChange`).

**mc-adapter carries:** **A-\*** (all ASM invariants), **B-isolation**, **C-resolveonce**, **C-corefail**, the mappings-integrity + cache-only-premain pieces of **H-nonblocking**, the version-shape reads of **D-addprofile** (via `has`), and the UI half of **E-token** (never reads/logs identity; error text funnelled through `UiText.errorMessage`).

**Do NOT:** let UI/instrumentation import the concrete bridge; re-resolve members per call/frame; add a window code path; touch the bridge off the render thread except via the marshalled server-thread writes (ADR-0019 host ops).

### 3.4 `agent-runtime` — composition root + lifecycle (`com.loontail.network.agent`)

**Responsibility.** The `premain` entry, the composition root that builds the whole object graph, the explicit idempotent lifecycle, the decomposed host/join controllers, the signaling-event adapter, the typed config, logging, i18n, and the security-critical launch parser.

**Carries:** **A-premain** (manifest + synchronous transformer registration), **E-token** (`LaunchSession` whitelist + dev-gated online-mode + nothing logs secrets), **H-nonblocking** (premain does no IO), the join half of **G-async-race**, and **F-baseline** indirectly (it's the lifecycle every test boots).

**Target shape:**
- `LoontailNetworkAgent.premain` stays the synchronous installer it is: parse args → register transformer (cache-only mappings) → spawn the `loontail-agent-init` daemon → return on the premain thread (ADR-0001). A `// why` comment cites JEP 451 on the missing `agentmain` so no wave "helpfully" adds dynamic attach.
- A new **`AgentRuntime`** (immutable record) replaces the mutable statics `LoontailNetwork.get()` / `AgentClient.get()` as the *internal* wiring vehicle: the root builds config, ONE shared `HttpClient`, ONE owned `loontail-core` background executor + ONE shared `loontail-scheduler`, session, api, presence, relay, signaling, the controllers, and hands them down by constructor (ADR-0008, ADR-0010). `AgentClient.get()` survives ONLY as the injected `LoontailHooks` callback surface — the one place bytecode can't pass a reference (ADR-0010, ADR-0016).
- `AgentClient` (today 385 LOC god-orchestrator) split into a **`Lifecycle`** (bootstrap loop + shutdown hook + thread provisioning), a **`HostController`** (auto-LAN + advertise), and a **`JoinController`** (deferred connect + grace timeout) — each injected with `McClient`, the `net-core` ports, `NetworkUi`, a `Clock`, and the background `Executor`, so the state machines are unit-testable without statics or live IO (ADR-0015). `onClientTick` stays the single tick entry to preserve tick-thread confinement.
- The 7 join/host fields collapse into ONE immutable `record JoinState(long epoch, Phase phase, UUID worldSessionId, …)` in an `AtomicReference`, mutated only via `updateAndGet`; every async `whenComplete` captures the epoch at issue-time and applies only if it still matches (ADR-0009).
- `started`/`running` `volatile boolean`s become `AtomicBoolean` (`compareAndSet` gates single-shot premain init and idempotent shutdown) (ADR-0009).
- ONE shutdown hook registered by the root runs the documented order (closeWorld → relay.closeAll → presence/scheduler graceful-shutdown → signaling.disconnect), never `System.exit`; every owned executor gets two-phase graceful shutdown (`shutdown → awaitTermination(5s) → shutdownNow → awaitTermination`), fixing the leaked `loontail-core` pool (ADR-0008).
- Config consolidated into one immutable **`AgentSettings`** built once from an injectable `PropertySource` (default = `System`), carrying serviceUrl/headless/devMode/debug/autoAdvertise/lang/version, read by logger/`Lang`/config/controllers — fixing the four-place split-brain and the `devMode` promotion gap (ADR-0025). `MainThreadExecutor` is renamed **`BackgroundExecutor`** with a `// why` "never touch Minecraft objects" and the dead `LoontailNetwork.mainThread()` accessor deleted.
- `AgentLog` gains an injectable sink (the 8 static categories stay as production defaults) so log output is assertable; `Lang` becomes an instance built from `AgentSettings.lang` so language is parameterizable in tests (both low-risk; keep `[LoontailNetwork] …[category]` format + en/ru parity).
- `LaunchSession` read ONCE into an immutable `LaunchContext` threaded through setup→bootstrap (no re-tokenising `sun.java.command` per backoff); harden `--uuid` (malformed → null so `hasIdentity()` stays false) and the value-flag-captures-next-flag case.

**Do NOT:** introduce a DI framework / annotation processor / reflection-based wiring (composition is pure constructor calls in one root — ADR-0010); add a second mutable static; do IO on the premain thread; let a controller reach `AgentClient.get()` for its own collaborators.

### 3.5 `ts-harness` — separate launch hexagon (`scripts/`)

**Responsibility.** Launch N vanilla clients with `-javaagent:<shadowJar>` via `@loontail/minecraft-kit`, isolating each client's game dir (Windows junctions). Its single contract with the agent is the jar path + JVM args + the `Premain-Class` manifest attribute.

**Carries:** the harness side of the launch flow (§9) and the maintainer TS standards (Biome-only, `private`, no `any`).

**Target shape:**
- `lib/args.ts` (NEW): `node:util.parseArgs` + a `parsePositiveInt(flag, raw, {min})` helper rejecting NaN/non-integer/out-of-range for `--mem`(≥512)/`--clients`(≥1)/`--timeout`(≥0); `--help`/`-h`; keep `--mc` as a manual alias for `--version`.
- `lib/agent.ts`: select the jar by newest mtime (tie-break: numeric semver), not lexical sort; a script test asserts `…-0.10.0.jar` wins over `…-0.9.0.jar`.
- `lib/smoke.ts` (NEW): the `--dry-run` assembly check + a readiness scan for the agent's `[LoontailNetwork] … ready` line and absence of `error|exception|crash`.
- One top-level `AbortController`; SIGINT/`--timeout` via `AbortSignal.any([controller.signal, AbortSignal.timeout(...)])`; each client's abort surface tracked before the first `await` so an interrupt during the multi-GB base install actually stops.
- Gate = `biome check ./scripts` + `tsc --noEmit` + a `node:test` unit suite for `args.ts`/the mtime-semver picker; a pre-launch check asserts the freshly built jar exists and carries `Premain-Class`.

**Do NOT:** add ESLint, pino/winston, `#`-private fields, or explicit `any`; couple to Java source.

---

## 4. Composition root + wiring (no DI framework)

One class — `LoontailNetworkAgent` — owns construction; everything else receives its collaborators by constructor and only validates+stores (ADR-0010). Wiring sketch (illustrative, not final code):

```
premain(args, instr):                                  // premain thread, synchronous, NO IO
  settings  = AgentSettings.from(System)               // one typed config object
  log       = AgentLog.using(settings, System.out/err) // Log port impl
  launch    = LaunchContext.readOnce()                 // sun.java.command parsed once
  ui, bridge = setupUi(instr, settings, launch, log)   // cache-only mappings; register transformer
  init-daemon: bootstrap(settings, log, ui, bridge)    // ALL IO here, off the premain thread

bootstrap(...):                                         // loontail-agent-init daemon
  http      = HttpClient(connectTimeout 10s)           // ONE shared client
  sched     = ScheduledExecutorService("loontail-scheduler")
  bg        = ExecutorService("loontail-core")
  api       = NetworkApiClient(settings.serviceUrl, session::token, http, log)   // : NetworkApi
  session   = NetworkSessionManager()
  presence  = PresenceService(api, session, sched, log)        // schedules on injected sched
  relay     = RelayManager(settings.wsBaseUrl, session::token, presence::lanPort, http, log)
  join      = JoinService(api, relay)
  signaling = SignalingClient(settings.wsBaseUrl, session::token, codec, log)
  net       = AgentRuntime(settings, session, api, presence, relay, join)        // immutable record
  host      = HostController(bridge, net, ui, settings, bg, Clock.systemUTC())
  joinCtl   = JoinController(bridge, net, ui, bg, Clock.systemUTC())
  listener  = AgentEventListener(net, ui, joinCtl)             // event adapter
  lifecycle = Lifecycle(net, signaling, listener, host, joinCtl, bg, sched, log)
  AgentClient.install(host, joinCtl)                   // publishes the ONE sanctioned tick/overlay singleton
  lifecycle.start()                                    // AtomicBoolean single-shot; registers ONE shutdown hook
```

- **Constructors validate+store only.** No `new` of a cross-layer collaborator inside any constructor below the root (grep-gated, ADR-0010).
- **Sanctioned singleton.** `AgentClient.get()` exposes only the tick/overlay callback surface that injected bytecode reaches; controllers never call it for their own dependencies.
- **No framework.** Pure constructor calls; a review/static check confirms no annotation processor or reflection-based wiring.

---

## 5. Lifecycle, state & threading model

### 5.1 Lifecycle (explicit, idempotent)

```
[CREATED] --start()/CAS started--> [BOOTSTRAPPING] --bootstrap ok--> [READY]
   |                                     |                              |
   |                                     | (service unreachable)        |
   |                                     v                              |
   |                              backoff 5s→40s retry                  |
   +-------------------- shutdown hook (CAS stopped, idempotent) -------+
                                         |
                                         v
                          closeWorld → relay.closeAll →
                          presence/scheduler graceful-shutdown →
                          signaling.disconnect   (never System.exit)
```

`AtomicBoolean.compareAndSet` gates single-shot start and idempotent shutdown; a `start()/stop()` called twice does nothing the second time and throws nothing (pinned by a lifecycle test).

### 5.2 Threads (named daemons) and what may touch what

| Thread | Owns | May touch |
| --- | --- | --- |
| **premain (JVM main)** | arg parse, transformer registration, cache-only mappings | NO socket/file/Minecraft access (**H-nonblocking**) |
| **`loontail-agent-init`** | the whole object graph build + first bootstrap | network/relay/socket construction |
| **`loontail-bootstrap`** | the backoff bootstrap loop | api/signaling |
| **`loontail-core` (background)** | fire-and-forget teardown (`closeWorld`/`closeHost`/`closeGuest`), the deferred save-and-leave | sockets — NEVER Minecraft objects (renamed `BackgroundExecutor`) |
| **`loontail-scheduler`** | presence heartbeat, signaling reconnect | api |
| **render/tick (Minecraft)** | `onClientTick`, all reflective `McClient` calls, the overlay draw | Minecraft objects ONLY here; no socket/`Future.get`/contended lock |
| **HttpClient pool** | REST/WS completions | mutate published state via epoch-guarded `updateAndGet` ONLY |

Render-thread-confinement of the tick-only counters keeps its `// why` note. Server-state writes (op/kick/cheats) are marshalled onto the integrated-server thread inside `HostOps` (ADR-0019), not the render-thread click handler.

### 5.3 The async-race idiom (immutable record + AtomicReference + generation guard)

The recurring bug shape — a `CompletableFuture`/handshake completion on an IO thread writing state a game-thread path also touches — is fixed uniformly:

```java
// immutable snapshot; mutate only via updateAndGet
record JoinState(long epoch, Phase phase, UUID worldSessionId, boolean allowsFoF, String pendingAddr) { … }
final AtomicReference<JoinState> state = new AtomicReference<>(JoinState.idle());

// issue an async op: capture the epoch NOW
long issued = state.get().epoch();
join.connectWithTicket(ticket).whenComplete((target, err) -> {
    state.updateAndGet(cur -> cur.epoch() != issued ? cur          // resurrection guard: drop stale write
        : cur.withConnected(target, ticket));                      // ABA-safe apply
});

// any "clear" bumps the epoch so in-flight callbacks no-op
state.updateAndGet(JoinState::clearedAndBumped);
```

Applied to `PresenceService.HostWorld` (ADR-0009) and `JoinController.JoinState` (ADR-0009/0015). This is the single design answer to audit themes core-relay#5, core-session#12, and the `enteredJoinedWorld` data race.

---

## 6. Testing architecture

### 6.1 Layout, runner, tags

JUnit 5 on a Gradle `test` source set with `useJUnitPlatform()`, scoped strictly test/build (ADR-0003, ADR-0005). Tags drive lanes:

```
src/test/java/com/loontail/network/…
  (unit)        no tag — pure, offline, no MC, no IO, no mappings; the default fast lane
  @Tag("integration")  socket loopback / bytecode defineClass / real cached client.txt
  @Tag("contract")     needs a real client.txt/client.jar → Assumptions.assumeTrue(...) skips when absent
```

- `test` runs everything; a `unitTest` task uses `excludeTags 'integration','contract'` for the fast offline lane.
- **Skips, not failures:** every external-resource dependency calls `Assumptions.assumeTrue(TestEnv.gameDir()!=null, …)` INSIDE the `@Test` body (never in `@BeforeAll`/`@BeforeEach`, because a failed assumption in Gradle setup reports the build green with zero tests — the silent-void hazard). `SkipException` → `Assumptions`.
- Migration keeps the `Assert` shim for one wave (mechanical `@Test` + `@Tag`), then a separate wave converts to `org.junit.jupiter.api.Assertions`; the assertion-library churn never mixes with the structural `@Test` churn (ADR-0003).
- `@ParameterizedTest` + `@MethodSource` over `VersionProfiles.all()` / parsed JSON rows for `AllProfilesConsistencyTest`/`VersionMatrixTest`, so each version is a named, independently-reported case (first-assert-stops bundling is removed).

### 6.2 Seams that make the hard parts testable

| Production unit | Seam introduced | Test it unblocks |
| --- | --- | --- |
| `NetworkApiClient` | `NetworkApi` interface (ADR-0007) + `HttpServer` on `127.0.0.1:0` | `NetworkApiContractTest`: 2xx decode, empty-body→`ApiException`, capped error message, byte-cap; header-only auth (no token in URI) |
| `SocketWebSocketPump` | drive over two loopback sockets + a fake `WebSocket` | `SocketWebSocketPumpRoundTripTest`: byte-exact both directions, `Authorization: Bearer` header present, idempotent `close()`, `assertTimeout(5s)` |
| `RelayManager`/relays | the `closed`-flag closed-path + existing `register`/`openRelayCount` | `RelayManagerCleanupTest` + the teardown-vs-pump race |
| `MinecraftBridge`/adapters | `MinecraftBindings.of(Map,EnumSet)` + prebuilt-bindings bridge seam (ADR-0019) | `BridgeSoftDegradeTest`, `BridgeCoreFailDisablesUiTest`, per-adapter `has()`-branch tests — WITHOUT the game |
| `AgentClient`→controllers | inject `McClient`/ports/`Clock`/`Executor` (ADR-0015) | `JoinStateEpochTest`, `HostControllerAdvertiseTest`, grace-timeout via a fake `Clock` |
| `NetworkOverlay`/modals | `Surface` interface (ADR-0018) + injected UI port | layout/hit-test/draw-order assertions against a fake `Surface` |
| `MappingTable`/provider | split (ADR-0024) | `MappingTable` parse tests with no IO; provider test with `HttpServer` asserting SHA-1 mismatch → safe-mode |
| `LaunchSession` | already a static over `sun.java.command` | `LaunchSessionSecurityTest`, `…ParseTest` (save/restore the global) |

### 6.3 How the ASM transformer is bytecode-verified for every hook kind

This is the highest-verifier-risk code; it gets the strongest net BEFORE any refactor (ADR-0004):

- `TransformerHookKindTest` is a `@ParameterizedTest` over **all six `HookKind`s × both descriptor shapes** (primitive args and the 1.21.9+ `(Ljava/lang/Object;…)` event-record). Each case: synth target → `transform()` → assert `INVOKESTATIC LoontailHooks.*` present → `CheckClassAdapter.verify` (data-flow pass) → `defineClass` + instantiate (the JVM verifier actually runs on the injected `F_SAME`/`IRETURN` guard) → drive both the consume branch and the fall-through branch via a child-first stub-`LoontailHooks` loader.
- `TransformerContractTest`: `ClassWriter` constructed with `COMPUTE_MAXS` (asserted; an executable invariant test fails if changed to `COMPUTE_FRAMES`); `transform()` returns `null` (not throw) for a non-target class AND a corrupt buffer (B-isolation).
- `TransformerRenderDepthTest`: the enter/exit pairing is exception-paired — a synth target whose render body throws still runs `onRenderExit` (the A-renderdepth fix, the one *behavior change* allowed inside the otherwise behavior-equivalent core, justified by audit mc-hooks#47 permanently-disables-overlay; landed as its own task with this defineClass test as the gate).
- `HookTargetsTest`: render hooks on BOTH `Screen` and `TitleScreen`; the 26.x `extractRenderState` rename still pairs; tail injection preserved.
- `HookAbiTableTest`: reflective check that every `LoontailHooks` static's name+descriptor matches the single `HookAbiTable` (A-abi; removes the silent-rename hazard).

Optional, behind a property (never in the jar): one nanoTime micro-benchmark `Method.invoke` vs `invokeExact` for `GUI_FILL`/`FONT_WIDTH` to justify/lock the MethodHandle hot-path migration; `gradle test` skips it.

### 6.4 Structural / invariant gates (executable, not prose)

- `JarPurityGate` (jar contains zero `org/junit/**`/`org/opentest4j/**`/`org/apiguardian/**`; gson/asm ONLY under the relocated `…shaded.*` prefixes).
- `ManifestPurityTest` (Premain-Class set; `Can-Redefine/Retransform=false`; no `Agent-Class`/`agentmain` anywhere).
- `PremainNoIoTest` (premain's transitive call graph references no `java.net`/relay/`AgentClient`/Minecraft type — H-nonblocking).
- `SecuritySourceScanTest` (no `accessToken`/`xuid`/`clientId` read/log/send; `LaunchSession` populates only the five whitelisted fields; `devMode=false` ⇒ online=true).
- `NoVersionLiteralLeakTest` (no concrete MC version string / era branch outside the `version` package; era branching is a `has(MemberRef)` check).
- `MinTestCountGate` (a `TestListener`/`afterSuite` fails the build if executed count < 26; bump the floor as tests are added — the structural backstop for F-baseline against a discovery/classpath regression that silently runs zero tests).

---

## 7. Build / CI / release

### 7.1 Single source-of-truth build (Gradle Shadow)

`build-agent.ps1` + the hand-rolled `jar` task are replaced by the **Gradle Shadow plugin** (`id 'com.gradleup.shadow'`) as the one shipped-artifact path (ADR-0011). Config:

- `archiveClassifier = ''`; bundle ONLY the vendored gson+asm; **relocate** `com.google.gson` → `com.loontail.network.agent.shaded.gson` and `org.objectweb.asm` → `…shaded.asm` (ASM is relocatable precisely because the injected `INVOKESTATIC` targets `LoontailHooks`, never an asm type — A-abi).
- carry `Premain-Class` / `Can-Redefine-Classes=false` / `Can-Retransform-Classes=false` verbatim in `shadowJar { manifest { … } }`; NO `agentmain`/`Agent-Class`.
- `exclude 'META-INF/maven/**'`, `'META-INF/versions/**/module-info.class'`, `'module-info.class'`, `'META-INF/*.SF'`; `duplicatesStrategy = EXCLUDE`. Do NOT `minimize()` (agent classes are JVM/instrumentation-loaded, no Gradle-visible call graph; minimize would strip live classes) and do NOT `mergeServiceFiles()` (the vendored libs carry no services the runtime consumes).
- vendored `libs/*.jar` stay as relocation inputs so the build is fully offline.

`build-agent.ps1` is demoted to a clearly-labelled OFFLINE FALLBACK; a CI parity gate diffs the Gradle jar's sorted entry list against a committed golden, and the PS1 build must reproduce the same golden — drift fails the job (the false "mirrors this" README claim is fixed).

### 7.2 Reproducible, verified jar

- Pin the Gradle wrapper (committed `gradlew`/`gradlew.bat`/`gradle/wrapper/*` with `distributionSha256Sum`); toolchain pins compile+test to JDK 21; `org.gradle.java.installations.auto-download=false`; no `foojay-resolver` (needs network).
- `tasks.withType(AbstractArchiveTask) { preserveFileTimestamps=false; reproducibleFileOrder=true; …0644/0755 }` + pinned `SOURCE_DATE_EPOCH` so two clean builds are byte-identical (the parity gate needs this).
- `gradle/libs.versions.toml` is the single source of asm/gson/junit versions; `gradle/verification-metadata.xml` (sha256-only) pins the vendored jar hashes and fails closed on a poisoned/altered hash.

### 7.3 CI gates (GitHub Actions)

No CI exists today; this is net-new (ADR-0005). One workflow, PR-gated:

1. **JVM** — `setup-java` temurin 21 + `setup-gradle`, run `./gradlew build test` on **windows-latest** (matches the launcher CI 8.3-short-path reality; use `fs.realpathSync.native` equivalents) AND **ubuntu-latest** (validates reproducible bytes). Required.
2. **Jar-purity / parity** — unzip `build/libs/*.jar`, assert §6.4 purity, diff the entry list against the golden. Required.
3. **Scripts** — Node 20 LTS, `npm ci`, `biome check ./scripts`, `tsc --noEmit`, `node:test`. Required.
4. **Optional non-blocking** — `Nextgen26JarVerify`/`VersionVerify` against a cached `client.jar`/`client.txt` when present; scheduled, opens a PR on matrix drift, fails on a missing CORE member.

### 7.4 The dependency-law gate

A small `@Test` (reflective package scan or a tiny ArchUnit-free bytecode walk) asserts the arrow table in §1.1: `net-core` imports nothing from `agent`/`mc-adapter`/`version`; `version` imports nothing from the project; UI does not import the concrete `MinecraftBridge` (only `McClient`/`Surface`). This makes the layering executable, not aspirational.

---

## 8. Launch-flow redesign

### 8.1 Non-blocking premain (cache-only + background prefetch/hand-off)

Today: `premain → setupUi → Mappings.load` blocks the game window up to ~75s on first launch on a synchronous Mojang download. Target (ADR-0001, ADR-0013):

```
premain (synchronous, premain thread):
  1. parse args → settings/system-properties
  2. if a CACHED client.txt exists for this version:
        register ScreenTransformer(addTransformer(...,false))   // before Screen loads — A-premain, A-renderhooks
        construct McClient/bridge (not yet bound)
     else:
        register NOTHING this run → NoopNetworkUi
        kick a BACKGROUND prefetch of client.txt for NEXT launch
  3. spawn loontail-agent-init daemon and RETURN          // H-nonblocking: zero IO on the premain thread
```

The warm-cache path is behavior-equivalent; the cold path trades "this run has no overlay" for "the game window never hangs on the network." Bridge binding still happens via Minecraft's own loader, captured at the first transform-hook callback (ADR-0017), never before Screen loads.

### 8.2 Hardened TS launcher

`util.parseArgs` + validated numeric flags + `--help`; jar selection by mtime/semver; a single `AbortController` combined with `AbortSignal.timeout` so SIGINT during the base install actually aborts; a `smoke` gate that dry-runs the command assembly and scans for the `ready` line. A pre-launch assertion confirms the freshly built shadowJar exists and carries `Premain-Class` before launching (§3.5).

---

## 9. Migration philosophy

- **Pin before you touch.** For every load-bearing invariant in §2, the pinning test (§6) lands BEFORE the code that could break it. The ASM/reflection core specifically gets its full per-HookKind defineClass net (§6.3) as wave 3, before any of its bytecode is refactored.
- **One change at a time, attributable to one diff.** Never combine a behavior-equivalent core refactor with a build/test-framework change (ADR-0012). The green baseline must always be explainable by a single change.
- **Behavior-equivalent unless an invariant *is* a bug.** The only sanctioned behavior change inside the "behavior-equivalent" core is the render-depth exception-pairing (A-renderdepth, audit mc-hooks#47), and it lands as its own task gated by `TransformerRenderDepthTest`.
- **Simplest design that achieves the goals.** Do not over-engineer: `VersionProfile` stays open; no multi-project split; no DI framework; `MinecraftBridge` is decomposed only because 639 LOC over one binding map is genuinely untestable, and only behind the existing facade.
- **Suggested wave order** (each ends `gradlew --offline test` green + a pure `shadowJar`):
  1. Shadow build + wrapper + jar-purity/parity CI (no production change).
  2. JUnit 5 migration keeping the `Assert` shim; `useJUnitPlatform()`; `MinTestCountGate`; the 26 stay green via the platform run while `TestMain` is retired last.
  3. ASM contract tests (§6.3) — the safety net every later wave runs under; THEN the render-depth fix as its own task.
  4. `net-core` decoupling: `Log` port + inject `AgentLog` (kills the wrong-direction import); `NetworkApi` port; one shared `HttpClient`/executors; `MappingTable`/`MappingProvider` split + integrity controls.
  5. Composition-root + `AgentRuntime` + constructor injection; `AtomicBoolean` lifecycle + two-phase shutdown; `JoinState`/`HostWorld` epoch records.
  6. `AgentClient`→`Lifecycle`/`HostController`/`JoinController` split; bridge init out of the render hook; `MinecraftBridge`→capability adapters; `MemberBinding` sealed.
  7. UI: `Surface` seam, Controller/Widgets split, modal view-models; non-blocking premain (cache-only + prefetch).
  8. Security/version-additivity assertion tests; config consolidation (`AgentSettings`); TS harness hardening.
  9. Dead-code removal sweep (build-agent.ps1 once Shadow proven, `Assert` shim once converted, `LoontailNetwork` triad, `NetworkData.onChange`, `WorldModal` stop-hosting doc, the `20.11` junk file) and docs archive.
- **Assertion-library and dead-code waves are last**, so structural churn and library churn never overlap, and deletion happens only after deadness is proven and the replacement is green.
