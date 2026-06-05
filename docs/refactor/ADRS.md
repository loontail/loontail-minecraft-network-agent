# Architecture Decision Records — `loontail-minecraft-network-agent` global refactor

Companion to [`ARCHITECTURE-TARGET.md`](./ARCHITECTURE-TARGET.md). Each ADR: **Context → Decision → Rationale → Alternatives considered → Consequences.** Decisions are grounded in the prior audit ([`../audit-2026-06-05-agent.md`](../audit-2026-06-05-agent.md)), the current code, the research recommendations, and the hard constraints. Status of all: **Accepted (for execution by later waves under a green test suite).**

Load-bearing-invariant IDs (A-premain, C-corefail, E-token, G-async-race, H-nonblocking, …) reference the carry table in ARCHITECTURE-TARGET §2.

---

## ADR-0001 — Keep `premain` as the only attach mode; keep it the synchronous installer

**Context.** `LoontailNetworkAgent.premain → start → setupUi` runs on the JVM main (premain) thread before `Minecraft.main`; the daemon init thread is spawned only after `setupUi` returns. The `ScreenTransformer` must be registered before `Screen` loads (`addTransformer(…, false)`, `Can-Retransform=false`). There is intentionally no `agentmain`.

**Decision.** Preserve premain-only verbatim. premain stays a synchronous installer: parse args → register the transformer (cache-only mappings, ADR-0013) → spawn `loontail-agent-init` → return. NO `agentmain`/`Agent-Class` in code or any manifest. Add a `// why` comment on the missing `agentmain` citing JEP 451 (static agents are the platform-preferred, warning-free path).

**Rationale.** `canRetransform=false` means a late dynamic attach would install nothing on already-loaded `Screen` classes — `agentmain` would be a silent no-op trap. Keeping registration synchronous-and-early is the only way to satisfy A-premain/A-renderhooks. The `// why` stops a later wave from "helpfully" adding dynamic attach.

**Alternatives considered.** (a) Add `agentmain` for dynamic attach — rejected: useless with `canRetransform=false`, and dynamic attach now emits a JDK warning. (b) Move transformer registration off the premain thread — rejected: it would race `Screen` class-loading.

**Consequences.** A-premain and H-nonblocking are jointly satisfiable. `ManifestPurityTest` + `PremainNoIoTest` make both executable. The cold-cache UX trade-off is handled by ADR-0013.

---

## ADR-0002 — Runtime stays dependency-free; enforce it with an executable jar-purity gate

**Context.** Hard constraint C1: the shipped jar bundles ONLY vendored gson + asm. JUnit 5 (and any test/build tooling) must never enter it. Today this holds by convention; nothing checks it, and adding JUnit to the classpath makes a leak easy.

**Decision.** Make "dependency-free runtime" a hard, checkable gate: a CI step unzips `build/libs/*.jar` and fails if any entry exists under `org/junit/**`, `org/opentest4j/**`, `org/apiguardian/**`, bare `org/objectweb/asm/**`, or bare `com/google/gson/**`; gson/asm must appear ONLY under the relocated `com.loontail.network.agent.shaded.*` prefixes; top-level packages are exactly `com/loontail` + the two shaded prefixes.

**Rationale.** The invariant only stays true if a red build enforces it. Relocation (ADR-0011) plus the purity gate together guarantee no test-scope or host-classpath collision class can reach the artifact.

**Alternatives considered.** (a) Trust scoping (`testImplementation` only) — rejected: scoping is necessary but not sufficient; a misconfigured fat-jar still leaks. (b) `minimize()` to strip unused — rejected (ADR-0011): strips live JVM-loaded classes.

**Consequences.** `JarPurityGate` + `ManifestPurityTest` run on every PR. JUnit can be added freely as test scope without risking C1.

---

## ADR-0003 — Migrate the 26 home-grown tests to JUnit 5 mechanically, in two passes, under green

**Context.** Tests run via a hand-maintained `TestMain` registry (26 `Case`s), custom `Assert`/`SkipException`/`TestEnv`, first-assertion-stops, no platform/XML/discovery. The maintainer chose JUnit 5 + `useJUnitPlatform()`. F-baseline requires all 26 green at every step.

**Decision.** Migrate per class, keeping each `run()` body: pass 1 adds `@Test`/`@Tag` and translates `SkipException` → `Assumptions.assumeTrue(...)` while KEEPING the custom `Assert` as a thin shim; pass 2 (a separate, later wave) converts `Assert.*` → `org.junit.jupiter.api.Assertions`. `TestMain` stays runnable until the platform run reproduces all 26 green; delete `TestMain`/`Assert`/`SkipException` only after.

**Rationale.** Splitting structural churn (`@Test`/tags) from assertion-library churn keeps each task independently compile+test-green and keeps the green baseline attributable to one change (C4). `Assumptions` (not a failure) is mandatory because a failed assumption in Gradle *setup* reports the build green with zero tests — migrating skip semantics wrong would silently void F-baseline.

**Alternatives considered.** (a) Big-bang rewrite to Assertions — rejected: mixes two kinds of churn, large unreviewable diff. (b) Keep `TestMain` and only wrap it — rejected: no platform discovery/report, registry keeps drifting (audit tool-testing#78).

**Consequences.** A `MinTestCountGate` (ADR-0005) backstops the count. Mapping/`client.txt`-dependent tests SKIP (not fail) on a fresh checkout with no `.minecraft`. `core` tests stop importing `agent.test.Assert` once Assertions lands (the test-tree boundary leak dissolves).

---

## ADR-0004 — Freeze the ASM injection contract behind defineClass tests BEFORE refactoring it

**Context.** The transformer is the highest-verifier-risk code: COMPUTE_MAXS, entry-capture/tail-draw render injection on Screen+TitleScreen, the `F_SAME` consume-guard, `eventShape()` spanning both input eras. Today only `MOUSE_CLICK` is `defineClass`-verified (audit mc-hooks#48); render-depth/event-guard/other kinds are not. C2 requires the core be refactored behavior-equivalent.

**Decision.** Land a full safety net as an early wave: a `@ParameterizedTest` over all six `HookKind`s × both descriptor shapes (primitive + 1.21.9+ event-record), each `transform()`→assert `INVOKESTATIC`→`CheckClassAdapter.verify`→`defineClass`+instantiate (JVM verifier runs the injected `F_SAME`/`IRETURN`)→drive consume AND fall-through via a child-first stub-`LoontailHooks`. Plus: COMPUTE_MAXS asserted (reject COMPUTE_FRAMES), `transform()` returns null on non-target + corrupt buffer, Screen+TitleScreen targeting, and the ABI-table match (ADR-0014).

**Rationale.** These tests are the net every later wave runs under; the only way to refactor the core safely is to pin every hook kind's emitted bytecode at the verifier level first. Snapshotting canonical disassembly (Textifier) rather than raw bytes avoids asm-version churn while still catching an intentional change.

**Alternatives considered.** (a) Structural-only assertions (no defineClass) — rejected: would not catch an invalid frame/verifier failure, which is the actual risk. (b) Golden raw-`byte[]` — rejected: churns across asm versions.

**Consequences.** A-computemaxs/A-renderhooks/A-consumeguard/A-eventshape/B-isolation become executable. The render-depth fix (ADR landed via §6.3) can then be made as its own task gated by `TransformerRenderDepthTest`.

---

## ADR-0005 — Add a real CI gate (GitHub Actions, Windows + Ubuntu) with a min-test-count backstop

**Context.** No CI exists. Gradle runs zero tests today (only `java` + a `jar` task). The launcher CI is a Windows runner with the 8.3-short-path constraint. The maintainer requires a "real CI gate."

**Decision.** One PR-gated workflow: (1) JVM `./gradlew build test` on windows-latest AND ubuntu-latest (temurin 21); (2) jar-purity + entry-list parity; (3) scripts (`biome check`, `tsc --noEmit`, `node:test`); (4) optional scheduled version-verify. Wire `test` into `check`. Register a `TestListener`/`afterSuite` `MinTestCountGate` that fails the build if executed count < 26 (raise the floor as tests are added).

**Rationale.** The green baseline is only a guarantee if a red build enforces it. The min-count gate turns a discovery/classpath regression that silently runs zero tests RED instead of green — the structural safety net that makes F-baseline real. Windows matches launcher reality; Ubuntu validates reproducible bytes.

**Alternatives considered.** (a) Keep the PS1 runner as the only gate — rejected: no discovery, no machine-readable report, registry drift. (b) Ubuntu-only CI — rejected: misses the Windows 8.3 path reality the agent runs under.

**Consequences.** `run-tests.ps1` becomes a thin `gradlew --offline test` wrapper. Mind `fs.realpathSync.native` / 8.3 short paths when resolving game dirs in tests.

---

## ADR-0006 — Invert the logging dependency: a core-owned `Log` port; inject `AgentLog`

**Context.** The only structural inversion in the codebase: `core.relay` and `core.signaling` import `agent.AgentLog` (`SignalingClient`, `GuestRelay`, `SocketWebSocketPump`). `core.api` proves core can be log-clean (zero agent imports). This blocks extracting/testing core without the agent package on the classpath and violates the dependency law (ARCHITECTURE-TARGET §1.1).

**Decision.** Define a tiny `core.diag.Log` interface (or use `java.lang.System.Logger`); have `AgentLog` adapt/implement it; inject the `Log` into relay/signaling at the composition root. Remove all three `import com.loontail.network.agent.AgentLog` lines from core.

**Rationale.** This single change makes `net-core` truly loader-agnostic and unit-testable in isolation, and makes the acyclic dependency law enforceable. Behavior-equivalent (same log lines).

**Alternatives considered.** (a) Move `AgentLog` into core — rejected: `AgentLog`'s category/format/`debug`-gate are agent concerns; core should depend on an interface, not a concrete logger. (b) Leave it — rejected: it's the one thing blocking core's extraction/testability.

**Consequences.** The dependency-law gate (ARCHITECTURE-TARGET §7.4) can assert `net-core` imports nothing from `agent`. `AgentLog` keeps its 8 static categories as the production adapter (88 call sites untouched).

---

## ADR-0007 — Extract a `NetworkApi` port over `NetworkApiClient`

**Context.** `NetworkApiClient` is a ~30-method concrete god-facade with no interface; its constructor eagerly builds a live `HttpClient`. The ONLY test seam is `extends NetworkApiClient` + override (`PresenceServiceStateTest`), which still runs `super("http://localhost", () -> null)` and can't intercept the `request()/handleResponse()/parseError()` trust-boundary pipeline. Consumers (presence, join, 5 UI files) bind the concrete type.

**Decision.** Extract a `NetworkApi` interface with exactly the methods the domain + UI use; `NetworkApiClient` is the sole `HttpClient`-backed impl. Reseat `PresenceService`/`JoinService` on `NetworkApi`; the test fake implements the interface (no real `HttpClient`). Land this BEFORE the REST trust-boundary hardening so the new logic (null-DTO→`ApiException`, capped/control-stripped error message, byte-capped body) sits behind the port with the first-ever `HttpServer` contract test.

**Rationale.** Removes the "subclass-concrete-class + run `super()`" fragility that pins `NetworkApiClient`'s overridability + ctor as accidental invariants, and unblocks `JoinService`/controller tests. Mechanical extraction; pure-JDK; no runtime cost.

**Alternatives considered.** (a) Split into role interfaces (`FriendsApi`/`PresenceApi`/…) — viable, deferred: one `NetworkApi` is simpler for a single maintainer and sufficient for the seam; can split later if a consumer needs only a slice. (b) Mock the concrete class with Mockito — rejected: still constructs a live client via `super`, and a real interface is cleaner.

**Consequences.** The green-baseline seam invariant ("keep `NetworkApiClient` subclassable") disappears once the test fake moves to the interface. `NetworkApiContractTest` becomes possible.

---

## ADR-0008 — One shared `HttpClient` + centrally-owned executors, injected; two-phase graceful shutdown

**Context.** `NetworkApiClient`, `RelayManager`, `SignalingClient` each build their own `HttpClient` (three NIO selectors + default executors). `PresenceService` and `SignalingClient` each `Executors.newSingleThreadScheduledExecutor(...)` internally. The `loontail-core` background pool is leaked (never shut down). Shutdowns use bare `shutdownNow()`.

**Decision.** Build ONE shared `HttpClient` (connectTimeout 10s), ONE `loontail-core` background `ExecutorService`, and ONE shared `loontail-scheduler` `ScheduledExecutorService` at the composition root and inject them. `PresenceService`/`SignalingClient` schedule on the injected scheduler and do NOT own its lifecycle. Every owned executor gets a two-phase graceful shutdown helper (`shutdown → awaitTermination(5s) → shutdownNow → awaitTermination`, restoring interrupt status), invoked once by the single shutdown hook in the documented order.

**Rationale.** Removes three redundant NIO stacks, makes timing injectable for tests, fixes the leaked pool, and gives a clean teardown. Single-owner-per-executor is the rule that makes lifecycle reasoning local.

**Alternatives considered.** (a) Leave separate clients/executors — rejected: wasteful and untestable (no injectable scheduler/time). (b) A DI container to manage lifecycles — rejected (ADR-0010): a single root with explicit constructor wiring is simpler for one maintainer.

**Consequences.** Heartbeat/reconnect timing becomes deterministically testable (inject a controllable scheduler/`Clock`). The shutdown order is pinned by a lifecycle test. Daemon-thread naming preserved by defaulting the factories.

---

## ADR-0009 — Immutable-state-record + `AtomicReference` + generation guard for async-callback races; `AtomicBoolean` lifecycle gates

**Context.** The recurring concurrency bug shape (audit core-relay#5, core-session#12, `enteredJoinedWorld` #20): a `CompletableFuture`/handshake completion on an IO thread writes state a game-thread path also touches, with per-field `volatile` visibility but no atomicity/generation guard, so a stale callback resurrects state a concurrent clear already wiped (orphaned world session, pinned `isHostingWorld`, stuck join). `started`/`running`/`bootstrapped` are `volatile boolean`s gated by `synchronized`.

**Decision.** Collapse each multi-field state machine into ONE immutable record published via a single `AtomicReference`, mutated only via `updateAndGet`, stamped with a monotonic `epoch`: every async op captures the epoch at issue-time and applies its result only if the live epoch still matches (else drops it); any "clear" bumps the epoch. Apply to `PresenceService.HostWorld` and `JoinController.JoinState`. Replace the lifecycle booleans with `AtomicBoolean.compareAndSet` (single-shot start, idempotent shutdown).

**Rationale.** One uniform idiom fixes all three audit themes (ARCHITECTURE-TARGET §5.3): lock-free reads on the tick thread, ABA-safe writes, and a resurrection guard that no-ops stale callbacks. `compareAndSet` formalizes the existing `synchronized`+flag intent as a testable single-shot.

**Alternatives considered.** (a) A lock around open/close callbacks — rejected: risks holding a lock across an async boundary and still needs a generation check; the `AtomicReference`+epoch is lock-free and simpler. (b) Make the few fields `volatile` only — rejected: fixes visibility but not the compound resurrection race.

**Consequences.** `PresenceServiceStateTest` (synchronous happy path unchanged) still guards the refactor; new `PresenceEpochRaceTest`/`JoinStateEpochTest` drive the open-callback-after-close ordering (enabled by the injectable executor/`Clock`, ADR-0008/0015). Closes core-relay#5, core-session#12, #20.

---

## ADR-0010 — Composition root + constructor injection; NO DI framework; exactly one sanctioned singleton

**Context.** Today `LoontailNetwork` and `AgentClient` are mutable statics (`init()`/`get()`); `AgentClient`'s ctor does `LoontailNetwork.init(...)`, `new AgentEventListener(...)`, `new SignalingClient(...)` and publishes `instance`, so constructing it mutates global state and can't be isolated. The UI/hooks reach the orchestrator via `AgentClient.get()` (an upward dependency that inverts layering).

**Decision.** Make `LoontailNetworkAgent` the single composition root that builds the entire object graph and passes it down by constructor; constructors only validate+store. Demote `LoontailNetwork`/`AgentClient` statics to an immutable `AgentRuntime` record handed to the call-sites that need it. Forbid `new` of a cross-layer collaborator anywhere below the root (grep-gated). Keep `AgentClient.get()` ONLY as the injected `LoontailHooks` tick/overlay callback surface — the one place bytecode can't be handed a reference — and document it as the only sanctioned singleton. No DI framework, annotation processor, or reflection-based wiring.

**Rationale.** A single explicit root is the simplest thing that makes the whole graph testable (inject fakes) and removes the global-state isolation blocker for `AgentClient`/controllers, without the weight of a container in a single-maintainer project. Bytecode genuinely cannot receive a constructor-injected reference, so exactly one static must remain — but scoped to the callback surface, not the orchestrator's own dependencies.

**Alternatives considered.** (a) A lightweight DI container (Dagger/Guice) — rejected: needless layer/abstraction and (Dagger) an annotation processor that complicates the offline build; C5/"don't over-engineer." (b) Keep the statics — rejected: the root cause of zero `AgentClient` coverage. (c) Service-locator everywhere — rejected: it's exactly today's wide-coupling smell.

**Consequences.** A static check confirms no framework/processor was added. The `AgentClient.get()` static is narrowed to the hook ABI (ADR-0016). The UI/hooks receive their needed surface by injection instead of reaching up.

---

## ADR-0011 — Replace the dual build with the Gradle Shadow plugin (relocated gson+asm) as the single source of truth

**Context.** Two build paths produce materially different jars with no gate: `build-agent.ps1` strips foreign META-INF + `module-info`, the Gradle `jar` task does not; the README falsely claims parity (audit tool-build#85/#86). A host JVM/mod may carry its own gson/asm.

**Decision.** Adopt `id 'com.gradleup.shadow'` as the one shipped-artifact path: `archiveClassifier=''`; bundle only vendored gson+asm; relocate `com.google.gson`→`…shaded.gson` and `org.objectweb.asm`→`…shaded.asm`; carry the exact agent manifest; exclude `META-INF/maven/**`, `module-info.class`, `META-INF/versions/**/module-info.class`, `META-INF/*.SF`; `duplicatesStrategy=EXCLUDE`. Do NOT `minimize()` or `mergeServiceFiles()`. Demote `build-agent.ps1` to a labelled offline fallback; a CI parity gate diffs the Gradle jar's sorted entry list against a committed golden that the PS1 build must also reproduce.

**Rationale.** Relocation prevents a host's gson/asm from colliding with the agent's on Minecraft's classpath; ASM is safely relocatable because the injected `INVOKESTATIC` targets `LoontailHooks` (our code), never an asm type (A-abi). One source of truth + a parity gate removes the silent build-drift. `minimize()` would strip JVM/instrumentation-loaded classes (no Gradle-visible call graph); `mergeServiceFiles()` is unnecessary (no consumed services).

**Alternatives considered.** (a) Fix the Gradle `jar` task by hand to match the PS1 — rejected: re-implements what Shadow does correctly, still two divergent paths. (b) Keep the PS1 as sole truth, delete the Gradle jar — rejected: the maintainer wants a Gradle-driven CI gate; the PS1 stays only as offline fallback. (c) `johnrengelman.shadow` 8.1.1 — rejected: frozen coordinates; use the maintained `com.gradleup.shadow`.

**Consequences.** `build/libs/<agent>.jar` is reproducible (ADR with §7.2 settings) and purity-gated (ADR-0002). The false README claim is fixed; drift between the two builders fails the PR.

---

## ADR-0012 — Sequence waves so each is independently compile+test-verifiable; never mix a core refactor with a build/test-framework change

**Context.** C4 requires incremental, independently-verifiable tasks under green. The two riskiest kinds of change are the in-game-verified ASM/reflection core and the build/test-framework swap; combining them would make a regression unattributable.

**Decision.** Every task ends with `gradlew --offline test` green AND `gradlew shadowJar` producing a pure jar. Never combine a behavior-equivalent ASM/reflection-core refactor with a build or test-framework change in the same task. Follow the wave order in ARCHITECTURE-TARGET §9 (Shadow/CI → JUnit5 → ASM contract tests → net-core decoupling → composition root/lifecycle → orchestrator/bridge split → UI/premain → assertions → dead-code/docs).

**Rationale.** Keeping the green baseline attributable to one change is the whole point of an incremental refactor under tests; the build/test infra must be proven green before it's used to gate a core refactor.

**Alternatives considered.** (a) Land everything on a long-lived branch and test at the end — rejected: an unattributable regression in the verifier-sensitive core would be near-impossible to bisect. (b) Parallelize core + build changes — rejected: same attribution problem.

**Consequences.** Slower but safe. The `MinTestCountGate` + jar-purity gate run at every task boundary.

---

## ADR-0013 — Premain mappings are cache-only; background-prefetch the next launch

**Context.** `premain → setupUi → Mappings.load` blocks the game window up to ~75s on first launch of a version on a synchronous Mojang `client.txt` download (60s timeout + connect), and feels indefinite on a slow/unreachable network (audit agent-runtime#19 HIGH). The transformer must still register before `Screen` loads.

**Decision.** On the premain thread, register the transformer using ONLY an already-cached `client.txt`; if absent, register nothing this run (→ `NoopNetworkUi`) and kick a BACKGROUND prefetch for the next launch. Requires `MappingProvider` to expose a cache-only load + async prefetch seam (ADR-0024).

**Rationale.** Never do an unbounded network download on the premain thread (H-nonblocking). The warm-cache path is behavior-equivalent; the cold path trades "no overlay this run" for "the game window never hangs on the network" — the right trade for UX and the one mandated by the audit's P0.

**Alternatives considered.** (a) Move all of `setupUi` off the premain thread — rejected: would race `Screen` class-loading (can't register the transformer late with `canRetransform=false`). (b) Shorten the timeout — rejected: still blocks the window and still fails on first launch.

**Consequences.** First launch of a new version has no overlay but a fast window; the second launch (warm cache) has the overlay. `PremainNoIoTest` enforces zero IO on the premain path. Pairs with the mappings integrity controls (ADR-0024).

---

## ADR-0014 — Centralize the injected-method ABI into one descriptor table (single source of truth)

**Context.** The per-HookKind injected descriptors are duplicated across three files with no compile check: `ScreenTransformer` (the emitted `INVOKESTATIC` descriptors), `Hooks.returnDescriptor` (boolean-vs-void re-encode), and `LoontailHooks` (the actual static signatures). A rename in one silently breaks the JVM-verified ABI; doc drift already exists (a non-existent `onRenderOverlay`).

**Decision.** Introduce ONE `HookAbiTable` mapping each `HookKind` (and event-shape variant) to its hook method name + descriptor; `ScreenTransformer`, `Hooks`, and `LoontailHooks` all read from it. A reflective `HookAbiTableTest` asserts every `LoontailHooks` static's name+descriptor matches the table. Fix the `onRenderOverlay`/`renderBackground` doc/log drift to the real `onRenderEnter`/`onRenderExit`/`render` shape.

**Rationale.** The injected ABI is byte-exact and JVM-verified only at class-load — a centralized table + a reflective match test converts a silent runtime break into a compile/test failure (A-abi).

**Alternatives considered.** (a) Leave the duplication, rely on the smoke test — rejected: the smoke test covers emission, not the cross-file name/descriptor agreement. (b) Annotations on the hook methods — rejected: heavier than a small table; the table is also read by the emitter.

**Consequences.** Land after per-HookKind smoke coverage (ADR-0004) since it's verifier-bound. Any future hook rename updates exactly one table and is test-checked.

---

## ADR-0015 — Split `AgentClient` into a `Lifecycle` + injectable `HostController` + `JoinController`

**Context.** `AgentClient` (385 LOC) fuses thread lifecycle (bootstrap loop + shutdown hook), a 7-flag tick state machine, reflective-bridge driving, config policy, and direct UI/i18n calls, with no seam and zero behavioral tests (audit tool-testing#80). Host-advertise, guest-join, and join-grace are three separable state machines.

**Decision.** Decompose into: a `Lifecycle` (bootstrap loop + shutdown hook + thread provisioning), a `HostController` (auto-LAN + advertise from `autoOpenToLan`/`syncWorldAdvertisement`/`applyHostOnlineMode`), and a `JoinController` (deferred connect + grace timeout from `autoConnectIfPending`/`updateJoinedWorldState`/`requestConnect`). Inject `McClient`, the `net-core` ports, `NetworkUi`, a `Clock`, and the background `Executor` by constructor. Keep `onClientTick` as the single tick entry to preserve tick-thread confinement.

**Rationale.** Each state machine becomes unit-testable without statics or live IO (close audit tool-testing#80); the `Clock` makes the grace-tick countdown deterministic; the single tick entry preserves the render-thread-confinement contract. This is the highest-value structural seam in agent-runtime.

**Alternatives considered.** (a) Leave `AgentClient` whole, add tests around the static — rejected: the `instance` static + live collaborators make isolation impossible. (b) Event-bus between controllers — rejected: needless indirection for a single maintainer; direct constructor wiring is clearer.

**Consequences.** `JoinStateEpochTest`/`HostControllerAdvertiseTest`/grace-timeout tests become possible. The 7 fields collapse into the epoch-guarded `JoinState` (ADR-0009). `AgentClient.get()` is reduced to the hook callback surface (ADR-0016).

---

## ADR-0016 — `LoontailHooks` stays the static ABI but delegates to an instance `HookDispatcher`

**Context.** `LoontailHooks` is 11 process-global statics with package-static render-nesting state; the injected `INVOKESTATIC` hard-binds by name+descriptor (the ABI). Tests can only isolate via `setOverlay(null)` or a child-first classloader; render-nesting state is unresettable; the tick path reaches `AgentClient.get()`.

**Decision.** Keep the static `INVOKESTATIC` ABI (it's load-bearing — bytecode references it) but make each static a thin shim delegating to a swappable instance `HookDispatcher` that holds the overlay + render-nesting state, set via `setOverlay`/install. Tests get a real seam (a fresh dispatcher per test); nesting becomes unit-testable.

**Rationale.** The ABI must stay static (ADR-0014/A-abi), but the *behavior* behind it should be an injectable instance so render-depth and dispatch are testable and resettable. Zero per-frame allocation/megamorphism on the hot render path (one stable dispatcher reference).

**Alternatives considered.** (a) Make `LoontailHooks` fully static forever — rejected: render-nesting state is untestable and the render-depth fix is hard to verify. (b) Inject the dispatcher via bytecode — rejected: impossible; bytecode can only call a static.

**Consequences.** `AgentClient.get()` and the overlay handle are the only sanctioned singletons (ADR-0010), surfaced through the dispatcher. The render-depth exception-pairing fix lands behind this seam, gated by `TransformerRenderDepthTest`.

---

## ADR-0017 — Introduce an `McClient` driven port; move bridge init out of the render hook; one published bridge state

**Context.** The UI/`AgentClient` depend on the concrete `MinecraftBridge`; the bridge is only buildable via the package-private `MemberResolver`, so the 639-LOC facade has zero behavioral coverage. `tryInit` is a side effect of `NetworkOverlay.onRender`'s first frame (`screen.getClass().getClassLoader()`), coupling readiness to the UI thread and silently blocking host/join until a frame draws. Readiness is three `volatile`s (`ready`/`failed`/`bindings`) where "bindings non-null iff ready" is ordering-enforced, not typed.

**Decision.** Extract an `McClient` interface (the typed reflective facade); `MinecraftBridge` is the sole impl; UI + controllers depend on `McClient`. Move `tryInit` ownership into the agent lifecycle, capturing Minecraft's own loader at the FIRST Screen-transform hook callback (the earliest moment MC classes exist); the overlay/controllers consume an already-or-pending-ready bridge. Collapse `ready`/`failed`/`bindings` into one published sealed state `Unbound | Ready(MinecraftBindings) | Failed`, set once under the existing `synchronized tryInit`.

**Rationale.** The port lets tests inject an in-memory fake instead of obfuscated classes; lifecycle-owned init fixes the wrong dependency direction (readiness no longer waits on a render frame) while PRESERVING bind-once, via-MC's-own-loader, and never-before-Screen-loads. The single published state makes "bindings non-null iff ready" type-enforced, removing the latent NPE where accessors dereference `bindings` without the null-check `supports()` has.

**Alternatives considered.** (a) Keep init in `onRender`, add a flag — rejected: the UI-thread coupling and the silent host/join block remain. (b) Bind eagerly at premain — rejected: MC classes don't exist yet; must use MC's loader captured at first transform. This is higher-risk (touches in-game-verified init ordering), so it lands gated by `ScreenTransformerSmokeTest` + a manual render-confirm.

**Consequences.** `C-resolveonce`/`C-corefail` preserved and now testable with fakes. The UI's only Minecraft edge is `McClient`/`Surface` (ADR-0018). Higher-risk wave; behavior-equivalent for the warm path.

---

## ADR-0018 — UI draws against a `Surface` port; split `NetworkOverlay`; modals get a view-model

**Context.** `NetworkOverlay` (478 LOC) fuses controller + widget toolkit + data/network facade and is the `NetworkUi` impl; it constructs `new Canvas(...)` inline and reaches `AgentClient.get()`/`LoontailNetwork.get()`. Modals reach UP into the controller for network, data, host-player set AND widget drawing. There is zero behavioral test of any rendering/layout/hit-testing.

**Decision.** Define a narrow `Surface` interface (`rect/text/ellipsize/textWidth/clip/layer/avatar/icon` + screen metrics) that `Canvas` implements over `McClient`; the overlay/modals/`RowList`/`Widgets` draw against `Surface`. Split `NetworkOverlay` into Controller (frame state + dispatch) + a stateless `Widgets` (taking `Surface`+pointer+hotspot-sink) + a small injected UI port for data/actions. Change `OverlayModal.render` to accept an immutable per-modal view-model + a `Widgets` surface instead of the whole controller. Keep the public `on*`/`NetworkUi` signatures byte-stable for the ASM hooks.

**Rationale.** A fake `Surface` is THE enabling seam to run layout/hit-test/draw-order offline under the green suite; the view-model inverts the modal→controller dependency and makes `buildRows`/`members` pure functions of `(Dtos + state)`. It also fixes the per-frame `worldPlayerNames()` walk inside `searchRow` (compute once, pass in) and the modals' direct `AgentClient.get()` reach.

**Alternatives considered.** (a) Mock `MinecraftBridge` directly — rejected: it's a concrete reflective class needing a live MC loader; a `Surface` interface is the clean seam. (b) Leave the overlay whole — rejected: the three fused responsibilities make every render path untestable.

**Consequences.** Per-frame try/catch + throws-on-failure stay on the real `Canvas` impl. The hooks' byte-compatible signatures are preserved. UI no longer imports the concrete bridge (dependency-law gate, §7.4).

---

## ADR-0019 — Decompose `MinecraftBridge` into capability adapters behind the same facade; add a bindings test factory; marshal server writes

**Context.** `MinecraftBridge` (639 LOC, over the 500-line guideline, grown since the prior audit) mixes 8 concerns over one binding map with 89 `bindings.*()` call-sites. The capability groups (CORE/AVATARS/TEXTURE_ICONS/INTEGRATED_SERVER/DIRECT_CONNECT/SOUND/INPUT) already form natural seams. `setPlayerOp`/`kickPlayer`/`setCheatsAllowed`/`worldPlayers` touch live server state from the render thread (audit mc-bridge#39).

**Decision.** Extract per-`FeatureGroup` capability adapters — `DrawOps`(CORE), `AvatarOps`, `IconOps`, `HostOps`, `JoinOps`, `SoundOps`, `InputOps` — each holding the same immutable `MinecraftBindings`; `MinecraftBridge` becomes a thin aggregator (<200 LOC) delegating to them, public signatures unchanged. Add a package-private/test-only `MinecraftBindings.of(Map<MemberRef,Object>, EnumSet<FeatureGroup>)` and a package-private bridge seam accepting prebuilt bindings. Make `resolveField` symmetric with `resolveMethod` (honor `binding.mapped()`; add `unmappedField`). Marshal op/kick/cheats writes onto the integrated-server thread inside `HostOps`; document `worldPlayers` as a best-effort cached snapshot. Do this AFTER the bindings test seam exists.

**Rationale.** Each adapter keeps its exact `catch(Throwable)` isolation and `has()`-branching but gains an independent test surface (the `has()`-branch paths — blit era, NameAndId vs GameProfile, async skin, pushZ no-op — testable with fakes returning canned objects, asserting which `MemberRef` is invoked, WITHOUT the game). Getting under the guideline is a side benefit; testability is the goal. The server-thread marshalling removes a masked cross-thread mutation.

**Alternatives considered.** (a) Waive the 500-line rule, leave the monolith — rejected: zero coverage of the trust-root facade is the real problem, not line count. (b) MethodHandle hot-path migration first — deferred: do it after `DrawOps` exists so it's localized/testable (optional perf, ARCHITECTURE-TARGET §6.3 micro-benchmark gate). (c) Make `MinecraftBindings` publicly constructible — rejected: keep it package-private/test-scoped so production still binds only via `tryInit`.

**Consequences.** `C-corefail`/`C-resolveonce` preserved; `BridgeSoftDegradeTest`/`BridgeCoreFailDisablesUiTest` + per-adapter tests become possible. The mock framework (if used) is test-scope only (C1). Higher-risk path verified by the smoke tests + a manual host-world op/kick render-confirm.

---

## ADR-0020 — Keep package-by-feature; no package-by-layer; no multi-project split; lower visibility instead

**Context.** The code is organized package-by-feature (`version`, `relay`, `signaling`, `presence`, `ui`, `hooks`, …). The temptation in a "global refactor" is to impose package-by-layer or split into Gradle subprojects.

**Decision.** Keep package-by-feature. Do NOT introduce `model/`/`service/`/`dao/` layering or a multi-project Gradle split. Instead, lower visibility within each feature package (make helper classes `final` + package-private, like `MemberResolver` already is) so the feature package is the only public surface. The logical layers (ARCHITECTURE-TARGET §1) are expressed as packages within one source set and enforced by the dependency-law test (§7.4), not by build boundaries.

**Rationale.** Single-maintainer codebase: a module/subproject split adds build ceremony and cross-project plumbing for no readability gain (C5/"don't over-engineer"). Package-by-feature already gives locality; tightening visibility gives encapsulation without new layers. The acyclic direction is achievable with a test rather than a build wall (and the one inversion is fixed by ADR-0006).

**Alternatives considered.** (a) Multi-project (`:core`, `:agent`, `:version`) — rejected: heavyweight; the only thing it would buy (compile-time enforcement of the arrow law) is delivered by the dependency-law test at far lower cost. (b) Package-by-layer — rejected: scatters a feature's code and obscures the version/feature seams the whole design rests on.

**Consequences.** ARCHITECTURE-TARGET's "modules" are packages, not artifacts. The dependency law is executable via a scan. Helper classes get tighter visibility on each pass.

---

## ADR-0021 — `VersionProfile` stays a NON-sealed open interface

**Context.** D-addprofile requires that supporting a new Minecraft version = "write one `VersionProfile` + register in `VersionProfiles.PROFILES`." A "global refactor" might "tidy" `VersionProfile` into a sealed type for exhaustiveness.

**Decision.** `VersionProfile` remains a non-sealed interface with the explicit hand-ordered `VersionProfiles.PROFILES` registry (narrow→broad). A `// why` on the interface records "intentionally open — sealing would force a `permits` edit per Minecraft version, breaking add-a-profile-only." A `NoVersionLiteralLeakTest` fails if any concrete MC version string / era branch leaks outside the `version` package.

**Rationale.** Sealing would force editing a `permits` clause for every new version — exactly the additive-extensibility the package exists to provide. The open interface + ordered registry is the correct shape; the guard test prevents the era knowledge from scattering.

**Alternatives considered.** (a) Seal `VersionProfile` for compiler-enforced exhaustiveness — rejected: there is no exhaustive `switch` over profiles; selection is registry-ordered, and sealing breaks D-addprofile. (b) Annotation-scanned auto-registration — rejected: needless reflection/processor; the hand-ordered registry is explicit and ordering is load-bearing.

**Consequences.** Adding a hypothetical profile touches only a new class + one registry line; existing files are unchanged (asserted by an additive-extensibility test). Sealed types are reserved for genuinely-closed *outcome* hierarchies (ADR-0022).

---

## ADR-0022 — Make `MemberBinding` a sealed kind hierarchy (`ClassRef | MethodRef | FieldRef | CtorRef`)

**Context.** `MemberBinding` is one flat record for four structurally different member kinds: `clazz(...)` passes a dummy `signature=""`/`mapped=true`; `unmappedMethod` exists but there's no `unmappedField` and `resolveField` always maps; validity is enforced by scattered runtime asserts in tests, not the type. The `mapped` flag leaks the downstream Mappings/obfuscation concern into the declarative table.

**Decision.** Replace `MemberBinding` with a `sealed interface MemberBinding permits ClassRef, MethodRef, FieldRef, CtorRef` (Java 21). Classes carry no signature; only methods/fields carry an owner-for-mapping; the `mapped`/`unmappedField` asymmetry becomes unrepresentable by construction. Migrate the `MemberResolver.resolveOne` `switch` (default-less, compiler-checked exhaustive) and `Hooks` in the same compile-checked task. Behavior-equivalent (same resolved handles).

**Rationale.** Making invalid states unrepresentable deletes the dummy-signature/`mapped`-on-class leaks (audit mc-resolver#44) and removes the scattered kind-branching in `mappedClasses()` + the consistency tests. This is the highest-value version cleanup; sealed + default-less `switch` means adding a variant fails compilation (the correct use of sealing, unlike ADR-0021).

**Alternatives considered.** (a) Keep the flat record, document the dummy fields — rejected: the trap (no `unmappedField`) and the leak persist. (b) Separate non-sealed records — rejected: loses the exhaustive-`switch` guarantee in `resolveOne`.

**Consequences.** Higher-risk (touches the in-game-verified resolution path) — lands as one step under the full green suite, after the ASM contract net. `mappedClasses()` and the consistency tests stop branching on `kind`. Pairs with making `resolveField` honor `mapped()`.

---

## ADR-0023 — Add an orderable calendar accessor and a pre-release tie-break to `McVersion`

**Context.** Calendar (26.x+) profiles can only select via the blunt boolean `isDeobfuscatedRuntime()`; there is no ordered predicate symmetric to `isAtLeast`, so D-addprofile ("write one profile") holds for the 1.x era but not the calendar era (audit mc-version#58). `McVersion`'s numeric reduction collapses `26.1-pre-1`/`-pre-9`/`-snapshot-3` to the same tuple, so `compareTo`/`equals` are lossy (#59).

**Decision.** Add `McVersion.isCalendarAtLeast(int year, int drop)` (true for CALENDAR by year/drop, true for UNKNOWN to keep "assume newest"), backed by already-parsed fields. Carry the pre-release/snapshot ordinal (regex group 4) as a `compareTo` tie-break ordering a pre-release just below its target patch. `parse` stays TOTAL (never throws/null; unparseable → UNKNOWN=newest).

**Rationale.** A second calendar profile can't carve a window without an ordered accessor; adding it makes the calendar era genuinely additive. The tie-break fixes the unstable support-matrix sort across pre-releases. Keeping `parse` total preserves the downstream contract (`LoontailNetworkAgent`/`Mappings` rely on it; the path-traversal hardening lives in the caller, not by making `parse` reject).

**Alternatives considered.** (a) Reject pre-releases in `parse` — rejected: would break totality and surprise callers; a tie-break sub-field is non-breaking. (b) Leave the calendar era boolean-only — rejected: silently breaks the headline extensibility claim for 27.x+.

**Consequences.** `equals`/`hashCode` change is guarded by new `McVersionTest` cases first (the only map-key use is sorting). Low-risk, additive; closes mc-version#58/#59.

---

## ADR-0024 — Split `Mappings` into `MappingProvider` (acquisition/IO) + `MappingTable` (pure lookup) and add integrity controls

**Context.** `Mappings` conflates HTTP download, filesystem cache, ProGuard parsing, and runtime name translation. The download is the trust root and the weakest link: no SHA-1 despite the manifest carrying it (audit mc-mappings#32 HIGH), non-atomic write straight into the final cache path (poisons the cache on a killed JVM, #33), HTTPS not enforced (#67), `Redirect.NEVER` aborts on a CDN 3xx (#34). Both `MemberResolver` (reflective binds) and `Hooks.targets` (ASM target map) depend on its exact `obfClass/obfMethod` outputs.

**Decision.** Split into `MappingProvider` (acquisition: cache-only load + async prefetch + integrity) and `MappingTable` (pure `identity()` + `obfClass/obfMethod/obfField`). The provider: verifies SHA-1(+size) against the manifest, writes to a sibling temp file then `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`, enforces HTTPS-only, adds `followRedirects(NORMAL)`, deletes + drops to safe-mode on mismatch. Both consumers depend ONLY on the pure `MappingTable`, so the obf outputs they share are byte-stable.

**Rationale.** Separating the untestable network/cache concern from the pure table makes the table unit-testable without IO and gives the integrity controls one verifiable home (fixing one HIGH + two MEDIUMs + three LOWs in one file, as the audit notes). Keeping both consumers on the pure table guarantees instrumentation injection points don't silently change.

**Alternatives considered.** (a) Add the checks inline in the current `Mappings` — rejected: the IO/parse/translate tangle stays untestable and the table can't be exercised offline. (b) Verify in the caller — rejected: the integrity boundary belongs at acquisition, in one place.

**Consequences.** `MappingTable` parse tests run with no IO; a provider test with `HttpServer` on `127.0.0.1:0` asserts SHA-1 mismatch → safe-mode. Enables the cache-only-premain flow (ADR-0013). `MappingsLoadStatesTest`/`MappingsParseTest`/`MappingsResolutionTest` stay green.

---

## ADR-0025 — Consolidate configuration into one immutable `AgentSettings` from an injectable `PropertySource`

**Context.** Config is read from JVM globals in four unrelated places with an inconsistent key set: `AgentArgs` promotes serviceUrl/headless/debug/autoAdvertise but NOT devMode (so `devMode` is settable only via `-D`, a silent asymmetry); `AgentConfig` reads serviceUrl/autoAdvertise/headless/devMode/agentVersion; `AgentLog` reads `loontail.network.debug` at class-load; `Lang` reads `loontail.network.lang` at static-init. No type-safe config object; booleans coerced via `Boolean.parseBoolean`. Static-init side effects make language/debug unconfigurable in tests.

**Decision.** Introduce an immutable `AgentSettings` built once from an injectable `PropertySource` (default = `System`), carrying serviceUrl/headless/devMode/debug/autoAdvertise/lang/version; the logger/`Lang`/config/controllers read from it. Preserve the property>env>default resolution order and the http→ws derivation. Fix the `devMode` promotion gap. Make `AgentLog`'s sink and `Lang`'s locale instance-injectable (keep the 8 static categories as production defaults and en/ru parity).

**Rationale.** One typed config object built from an injectable source makes config parameterizable in tests, fixes the four-place split-brain and the `devMode` asymmetry, and removes the static-init coupling to JVM-default locale/debug. Low blast radius (the 88 log call-sites and `[LoontailNetwork] …[category]` format are untouched).

**Alternatives considered.** (a) Leave the four readers, just add `devMode` to `AgentArgs` — rejected: fixes one symptom, not the split-brain or the untestable static-init. (b) A config framework — rejected: needless for ~7 keys (C5).

**Consequences.** `AgentSettings` is built at the composition root and injected (ADR-0010); the dev-gated online-mode (E-token) reads `settings.devMode()`. Language and debug become parameterizable; `LangParityTest`/`LangDuplicateKeyTest` stay green. The `MainThreadExecutor`→`BackgroundExecutor` rename + dead-accessor deletion ride along.
