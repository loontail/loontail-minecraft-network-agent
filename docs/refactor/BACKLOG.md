# Refactor Backlog — `loontail-minecraft-network-agent`

**Status:** delivery backlog (lead). Executed by later agent waves, each UNDER a green JUnit 5 suite.
**Companions:** [`ARCHITECTURE-TARGET.md`](./ARCHITECTURE-TARGET.md), [`ADRS.md`](./ADRS.md), prior audit [`../audit-2026-06-05-agent.md`](../audit-2026-06-05-agent.md).

This is a **dependency-ordered, atomic** task list. Each task is one coherent change (ideally one compile+test cycle) with a concrete `verify`. Tasks within a wave whose `files` are disjoint may run in parallel; cross-task file conflicts are expressed via `dependsOn`.

## How to read a task

`id` · `title` · `area` · `files` · `type` · **summary** (what) · **rationale** (why / which audit-finding or ADR) · `dependsOn` · `risk` · **verify** (the exact check).

## Global standing rules (apply to EVERY task)

- **C1 (jar purity):** JUnit 5 / Mockito / Gradle / `node:test` are TEST/BUILD scope only — never in `build/libs/*.jar`. The shipped jar is `com/loontail/**` + relocated `…shaded.{gson,asm}` only.
- **C3/F-baseline:** the 26 registered `TestMain` cases stay green at every step; new tests are additive. `TestMain` stays runnable until the platform run reproduces all 26 green (W2-T11), then it is deleted.
- **C4:** every task ends with `gradlew --offline test` green AND `gradlew shadowJar` producing a pure jar (from W1 onward). Never combine a behavior-equivalent ASM/reflection-core refactor with a build/test-framework change in one task (ADR-0012).
- **C5:** English only; comments default to none (`// why` only for genuine workarounds/invariants); aggressive dead-code removal (prove deadness first); TS Biome-only, `private` keyword (never `#`), no explicit `any`.
- **Pin before you touch:** the test that pins a load-bearing invariant lands BEFORE the code that could break it.

## Grounding corrections folded in from the adversarial critiques (so no wave chases a ghost)

1. **Render target is `render`/`extractRenderState`, NOT `renderBackground`.** `Profile_1_20_2.renderHooks()` (lines 333–337) instruments `Screen.render` + `TitleScreen.render` (RENDER_OVERLAY); `Profile_26_1` uses `extractRenderState`. `renderBackground` appears only in doc prose (`Profile_1_20_2` L21, `HookSpec` L9). There is **no** `setInitialFocus`/`onScreenInit` hook in source. A-renderhooks pins the ACTUAL target; the task-constraint phrasing (`renderBackground`, `setInitialFocus`) is the stale text and is corrected in W0/W3.
2. **HookKind matrix is 10 cases, not "6×2".** Only the 4 INPUT kinds (MOUSE_CLICK/MOUSE_SCROLL/KEY_PRESS/CHAR_TYPED) have an event-shape variant (`ScreenTransformer.eventShape` gates only those). CLIENT_TICK and RENDER_OVERLAY have one shape each → `{CLIENT_TICK, RENDER_OVERLAY}` (1 each) + `{4 input kinds} × {primitive, event-record}` = **10 named parameterized cases**.
3. **`LoontailNetwork.get()` has ZERO call sites** — it (plus `isReady()`/`config()`/`mainThread()`) is dead (audit core-root#15). The UI reaches the orchestrator via `AgentClient.get()` only: **5 call sites** — `LoontailHooks.onClientTick` (the one bytecode-reachable), `FriendsModal:86`, `FriendsModal:206`, `NetworkOverlay:352`, `NetworkOverlay:411`. So "stop the overlay reaching `LoontailNetwork.get()`" = **delete the dead accessor**, not re-route a coupling.
4. **Only 3 files invert the log dependency** (`SignalingClient`, `GuestRelay`, `SocketWebSocketPump` import `agent.AgentLog`). `PresenceService` already uses `java.lang.System.Logger`. ADR-0006 standardises core on the new `core.diag.Log` and **migrates PresenceService onto it too** so core has ONE diagnostics seam (NOT `System.Logger`, which would route through the JDK default logger and break the `[LoontailNetwork]…[category]` format + en/ru parity).
5. **No Gradle wrapper exists; the Shadow plugin is not vendored.** `--offline` is the steady-state invariant for W2+; W1 has a documented one-time ONLINE bootstrap (generate+commit the wrapper, resolve+cache the Shadow plugin, write verification-metadata).
6. **`MinTestCountGate` counts DISCOVERED tests (started + assumption-skipped), asserts zero FAILED separately**, and binds to the Gradle `Test` task's platform `afterSuite` ONLY (never `TestMain`'s exit code). A legitimate `assumeTrue` contract-skip on a clean CI checkout must NOT drop the build red.
7. **`AgentClient` is split in two senses; name them apart.** The orchestrator `AgentClient` is **deleted** (logic → `Lifecycle`/`HostController`/`JoinController`). The surviving static `INVOKESTATIC` callback surface is a **NEW** thin type `HookBridge` (`HookBridge.get()`/`HookBridge.install(...)`) so the byte-sensitive `LoontailHooks.onClientTick()` path is not thrashed by an in-place mutation of a class that is also being demoted.
8. **The UI→orchestrator edge is inverted BEFORE/WITH the `get()` narrowing**, not a wave later: the injected UI data/action port lands in the same wave that retargets the 5 `AgentClient.get()` call sites (W6), so acyclicity is never transiently violated.
9. **Two sanctioned behavior changes inside the otherwise behavior-equivalent core**, each its own gated task: (a) the render-depth exception-pairing fix (A-renderdepth, audit mc-hooks#47); (b) the `JoinState`/`HostWorld` epoch-record migration (audit #12/#20/#60) — it changes the concurrency model from thread-confinement to lock-free CAS and is the *fix*, so it is NOT bundled into the structural controller split.
10. **`MappingSource` (existing sealed type) is the load-outcome model.** ADR-0024's `MappingProvider.load(...)` returns a `MappingSource`; `Obfuscated`/`IdentityRuntime` carry/build the pure `MappingTable`; the 3 failure variants stay the safe-mode triggers (`usable()` contract preserved). `IdentityRuntime` (26.x) bypasses download untouched.
11. **`MemberBinding` sealed migration (ADR-0022) is de-scoped to OPTIONAL/last.** The only real defects (no `unmappedField`; `resolveField` ignores `mapped()`) are fixed in ~5 lines in W4 (ADR-0019's cheap fix). The 87-site sealed rewrite is deferred behind a YAGNI gate (W10), not a prerequisite.
12. **Structural gates are the simplest ROBUST form**, stated as best-effort tripwires: `PremainNoIoTest` = a RUNTIME socket/file probe (stub `Instrumentation`), not a transitive call-graph engine; `SecuritySourceScanTest` = a byte/source grep for the 3 forbidden identifiers + the `LaunchSession` whitelist behavioral test (already shipped); the core→agent import check = a CI grep; `NoVersionLiteralLeakTest` = a regex over the main source set excluding `version/`. All scoped to `sourceSets.main` on a clean build (exclude `bin/`).

---

# Wave 0 — Test/build/CI safety net FIRST (no production behavior change)

**Theme:** stand up the Gradle Shadow build + wrapper + jar-purity/parity + CI, migrate the 26 tests to JUnit 5 (Assert-shim pass) under green, and land the highest-risk **characterization/golden** tests BEFORE any code they protect is touched: ASM all-hook-kinds defineClass net, relay loopback, AgentClient/JoinState (read-only pin), NetworkApi contract, signaling codec, mappings parse/integrity, version model. This is the net every later wave runs under.

> Wave 0 is large; it is split into sub-bands W1 (build/CI), W2 (JUnit migration), W3 (characterization pins). They are numbered to read as a spine but all belong to "safety net first".

## W1 — Build / wrapper / Shadow / CI (no production change)

### W1-T01 — Commit a pinned Gradle wrapper (one-time online bootstrap)
- **area:** build-ci
- **files:** `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`
- **type:** build-ci
- **summary:** Generate the Gradle wrapper (current stable Gradle), commit `gradlew`/`gradlew.bat`/`gradle/wrapper/*`, pin `distributionSha256Sum` in `gradle-wrapper.properties`. This is an explicitly ONLINE step (needs the distribution once); document in the PR that `--offline` is the steady-state from W2 onward.
- **rationale:** No wrapper exists (verified). C4's per-task `gradlew --offline test`/`shadowJar` gate cannot run on a clean checkout without a pinned wrapper (critique: C4/offline bootstrap gap). §7.2.
- **dependsOn:** —
- **risk:** low
- **verify:** `./gradlew --version` runs; `gradle-wrapper.properties` contains `distributionSha256Sum`; wrapper files committed.

### W1-T02 — Adopt the Gradle Shadow plugin as the single shipped-artifact path
- **area:** build-ci
- **files:** `build.gradle`, `gradle/libs.versions.toml`, `settings.gradle`
- **type:** build-ci
- **summary:** Add `id 'com.gradleup.shadow'`; configure `shadowJar { archiveClassifier=''; }` bundling ONLY vendored gson+asm; relocate `com.google.gson`→`com.loontail.network.agent.shaded.gson` and `org.objectweb.asm`→`…shaded.asm`; carry the exact manifest (`Premain-Class`, `Can-Redefine/Retransform-Classes=false`, NO `agentmain`/`Agent-Class`); `exclude 'META-INF/maven/**','module-info.class','META-INF/versions/**/module-info.class','META-INF/*.SF'`; `duplicatesStrategy=EXCLUDE`; NO `minimize()`/`mergeServiceFiles()`. Move asm/gson versions into `libs.versions.toml`. Online bootstrap: resolve+cache the Shadow plugin and write `gradle/verification-metadata.xml` (sha256) for the plugin + vendored jars.
- **rationale:** Dual build produces divergent jars with no gate (audit tool-build#85/#86). ADR-0011: relocation prevents a host's gson/asm colliding on Minecraft's classpath; one source of truth. `minimize()` strips JVM-loaded classes; `mergeServiceFiles()` unneeded.
- **dependsOn:** W1-T01
- **risk:** medium
- **verify:** `./gradlew shadowJar` produces `build/libs/loontail-minecraft-network-agent-<ver>.jar`; `unzip -l` shows top-level `com/loontail` + `com/loontail/network/agent/shaded/{gson,asm}` only.

### W1-T03 — Reproducible-archive settings + toolchain pin + offline guards
- **area:** build-ci
- **files:** `build.gradle`, `gradle.properties`
- **type:** build-ci
- **summary:** `tasks.withType(AbstractArchiveTask) { preserveFileTimestamps=false; reproducibleFileOrder=true }`, fixed file modes, honour a pinned `SOURCE_DATE_EPOCH`; toolchain pins compile+test to JDK 21; `org.gradle.java.installations.auto-download=false`; no `foojay-resolver`.
- **rationale:** Two clean builds must be byte-identical for the parity gate (audit tool-build#90). §7.2.
- **dependsOn:** W1-T02
- **risk:** low
- **verify:** two clean `./gradlew shadowJar` runs produce byte-identical jars (`sha256sum` matches).

### W1-T04 — Executable jar-purity + manifest-purity gate (as a JUnit test + a CI step)
- **area:** test-infra
- **files:** `src/test/java/com/loontail/network/build/JarPurityGate.java`, `src/test/java/com/loontail/network/build/ManifestPurityTest.java`
- **type:** test-infra
- **summary:** A `@Tag("integration")` test that locates `build/libs/*.jar`, fails on any `org/junit/**`/`org/opentest4j/**`/`org/apiguardian/**`/bare `org/objectweb/asm/**`/bare `com/google/gson/**` entry; asserts gson/asm appear ONLY under `…shaded.*`; asserts top-level packages are exactly `com/loontail` + the two shaded prefixes. `ManifestPurityTest` asserts `Premain-Class` set, `Can-Redefine/Retransform-Classes=false`, and NO `Agent-Class`/`agentmain` token. (These run after `shadowJar`; CI re-asserts via `unzip` too.)
- **rationale:** C1 stays true only if a red build enforces it (ADR-0002). Pins A-premain manifest half.
- **dependsOn:** W1-T02, W2-T01 (needs the JUnit source set)
- **risk:** low
- **verify:** `./gradlew shadowJar test` runs the gate green on the pure jar; manually adding a junit entry makes it red.

### W1-T05 — CI workflow (GitHub Actions, Windows + Ubuntu, PR-gated) with min-test-count + parity
- **area:** build-ci
- **files:** `.github/workflows/ci.yml`
- **type:** build-ci
- **summary:** One PR-gated workflow: a first ONLINE job resolves the Shadow plugin / writes verification-metadata / warms the wrapper cache; then JVM `./gradlew build test` on `windows-latest` AND `ubuntu-latest` (temurin 21); a jar-purity + entry-list parity job (`unzip` the Gradle jar, diff sorted entries vs a committed golden the PS1 build must also reproduce); a scripts job (Node 20, `npm ci`, `biome check ./scripts`, `tsc --noEmit`, `node --test`); optional scheduled version-verify. CI's required test check is `./gradlew test`, never `run-tests.ps1`/`TestMain`.
- **rationale:** No CI exists (audit tool-testing). ADR-0005: a red build is what makes F-baseline real; Windows matches launcher 8.3-path reality, Ubuntu validates reproducible bytes. Critique: CI required check must be the platform run, not the PS1 path.
- **dependsOn:** W1-T03, W1-T04, W2-T01
- **risk:** medium
- **verify:** the workflow runs on a PR; the JVM job is green; flipping a test red fails the required check.

### W1-T06 — Commit the jar entry-list golden + demote build-agent.ps1 to offline fallback
- **area:** build-ci
- **files:** `docs/build/jar-entries.golden.txt`, `build-agent.ps1`, `README.md`
- **type:** build-ci
- **summary:** Generate the sorted entry list of the reproducible `shadowJar` into `jar-entries.golden.txt`; make `build-agent.ps1` reproduce the same list (add the same excludes/manifest), labelled clearly as the OFFLINE FALLBACK; fix the false "mirrors this" claim at `README.md:187`.
- **rationale:** audit tool-build#86 (false parity claim); ADR-0011 (PS1 demoted, parity-gated).
- **dependsOn:** W1-T03, W1-T05
- **risk:** low
- **verify:** CI parity job: `diff <(unzip -Z1 build/libs/*.jar | sort) docs/build/jar-entries.golden.txt` is empty for BOTH builders.

### W1-T07 — Record vendored-jar checksums (dependency verification)
- **area:** build-ci
- **files:** `gradle/verification-metadata.xml`
- **type:** build-ci
- **summary:** Add sha256 entries for `libs/asm-9.10.1.jar` and `libs/gson-2.11.0.jar` (and the Shadow plugin) to `verification-metadata.xml`; fail closed on a poisoned/altered hash.
- **rationale:** audit tool-build#87 (no vendored checksums); §7.2.
- **dependsOn:** W1-T02
- **risk:** low
- **verify:** `./gradlew --offline shadowJar` succeeds; corrupting a libs jar byte makes the build fail with a verification error.

### W1-T08 — Delete the `20.11` junk artifact if present; add a 0-byte-tracked-file CI tripwire
- **area:** dead-code
- **files:** repo root (`20.11` if present), `.github/workflows/ci.yml`
- **type:** dead-code
- **summary:** Verify-and-delete the stray 0-byte `20.11` (already absent in the current tree — confirm with a Glob and remove if it returns); add a CI step rejecting any tracked 0-byte file.
- **rationale:** audit tool-build#89 + maintainer "no junk files" standard.
- **dependsOn:** W1-T05
- **risk:** low
- **verify:** `ls 20.11` → not found; CI tripwire green on a clean tree, red if a 0-byte file is committed.

## W2 — JUnit 5 migration (Assert-shim pass) under green

### W2-T01 — Add a Gradle `test` source set with `useJUnitPlatform()`, JUnit 5 test-scope, isolated from the jar
- **area:** test-infra
- **files:** `build.gradle`, `gradle/libs.versions.toml`
- **type:** test-infra
- **summary:** Declare `testImplementation` JUnit 5 (Jupiter + platform-launcher) via `libs.versions.toml`; configure `test { useJUnitPlatform() }`; add a `unitTest` task with `excludeTags 'integration','contract'`; wire `test` into `check`. The `shadowJar` runtime classpath stays gson+asm only (JUnit never enters it). Keep `TestMain`/`Assert`/`SkipException`/`TestEnv` compiling so the PS1 runner still works during cutover.
- **rationale:** Gradle runs zero tests today (audit tool-testing#77). ADR-0003/0005: the enabling step; scoping keeps C1.
- **dependsOn:** W1-T02
- **risk:** medium
- **verify:** `./gradlew test` discovers 0+ JUnit tests and is green; `./gradlew shadowJar` jar still purity-passes (W1-T04).

### W2-T02 — `MinTestCountGate` (afterSuite, discovered-count, zero-failed) wired to the platform `Test` task
- **area:** test-infra
- **files:** `build.gradle`, `src/test/java/com/loontail/network/build/MinTestCountGate.java` (or a `TestListener` in `build.gradle`)
- **type:** test-infra
- **summary:** Register a `Test`-task `afterSuite`/`TestListener` that, on the root suite, fails the build if **discovered** count (`getTestsFoundCount` / started + assumption-skipped) < a floor (start at the number of migrated classes; bump as tests are added), AND asserts FAILED count == 0 separately. Bind ONLY to the platform task — never to `TestMain`'s exit code. Document which JUnit counter is used and that an in-body `assumeTrue` increments started-then-aborted (counts), while a `@BeforeAll` assumption does not (forbidden — W2-T03).
- **rationale:** Turns a discovery/classpath regression that silently runs zero tests RED (ADR-0005). Critique: must count discovered (not passed/executed) so a legit contract-skip on a clean checkout doesn't false-red F-baseline.
- **dependsOn:** W2-T01
- **risk:** medium
- **verify:** deleting a `@Test` annotation (so discovery drops below the floor) fails the build; an `assumeTrue`-skipped contract test keeps it green.

### W2-T03 — Migrate the pure `version` tests to JUnit 5 (Assert shim kept) — pass 1
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/version/{McVersionTest,VersionProfilesTest,ProfileConsistencyTest,AllProfilesConsistencyTest,CoreBindingsAreOnlyOverlayEssentialsTest,NoOrphanFeatureGroupTest,EveryBindingReachableTest,VersionMatrixTest}.java`
- **type:** tests
- **summary:** Per class, keep the `run()` body but add `@Test` (+ `@Tag` where appropriate); for the multi-profile consistency/matrix tests use `@ParameterizedTest`+`@MethodSource` over `VersionProfiles.all()` so each version/profile is a named, independently-reported case (removes first-assert-stops bundling). KEEP the custom `Assert` shim this pass. No `SkipException` here (pure, never skips). Leave the corresponding `TestMain` entries in place.
- **rationale:** Start cheapest (pure, no MC/IO/mappings — audit mc-version testabilityBlocker). ADR-0003 pass 1 (structural churn only). Per-case isolation stops a fragment defect in profile N hiding N+1.
- **dependsOn:** W2-T01, W2-T02
- **risk:** low
- **verify:** `./gradlew test` runs all 8 as JUnit cases green; counts ≥ 8 new; `TestMain` still green.

### W2-T04 — Migrate the `core` + i18n/launch pure tests to JUnit 5 — pass 1
- **area:** tests
- **files:** `src/test/java/com/loontail/network/core/{NetworkConfigTest,model/NetworkStatusWireTest}.java`, `src/test/java/com/loontail/network/agent/{LangParityTest,LangDuplicateKeyTest,LaunchSessionParseTest,LaunchSessionSecurityTest}.java`, `src/test/java/com/loontail/network/agent/minecraft/ui/{UiTextTest,ThemeTest}.java`
- **type:** tests
- **summary:** Add `@Test`/`@Tag`; keep each `run()` body and the `Assert` shim. `LaunchSession*Test` save/restore `sun.java.command` inside the test body; mark them `@Tag("integration")` or add a SystemProperty isolation note so reordering can't leak the global.
- **rationale:** ADR-0003 pass 1; neutralise the `sun.java.command` temporal-coupling landmine (audit testabilityBlocker).
- **dependsOn:** W2-T01, W2-T02
- **risk:** low
- **verify:** `./gradlew test` green; `LaunchSessionSecurityTest` still pins the token whitelist; counts rise.

### W2-T05 — Migrate the `core` networking tests to JUnit 5 — pass 1
- **area:** tests
- **files:** `src/test/java/com/loontail/network/core/{presence/PresenceServiceStateTest,relay/RelayManagerCleanupTest,signaling/SignalingClientTest,signaling/SignalingHandshakeAuthTest}.java`
- **type:** tests
- **summary:** Add `@Test`/`@Tag` (e.g. `@Tag("integration")` for the loopback `SignalingHandshakeAuthTest`); keep `run()` bodies + `Assert` shim. Keep these green as the pins for the W4 core decoupling.
- **rationale:** ADR-0003 pass 1; these are the green baseline guarding the relay/signaling/presence refactors.
- **dependsOn:** W2-T01, W2-T02
- **risk:** low
- **verify:** `./gradlew test` green; counts rise.

### W2-T06 — Migrate the `minecraft` mappings/hooks tests to JUnit 5 (Assumptions for skips) — pass 1
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/{MappingsTest,MappingsLoadStatesTest,MappingsParseTest,MappingsResolutionTest}.java`, `src/test/java/com/loontail/network/agent/minecraft/hooks/{HookTargetsTest,ScreenTransformerSmokeTest}.java`
- **type:** tests
- **summary:** Add `@Test`/`@Tag`; convert the `SkipException` (cached `client.txt` absent) in `MappingsResolutionTest`/`HookTargetsTest` to `Assumptions.assumeTrue(...)` **inside the `@Test` body** (NEVER `@BeforeAll`/`@BeforeEach`); tag those `@Tag("contract")`. Keep the `Assert` shim. Keep `ScreenTransformerSmokeTest` as-is (it is replaced/expanded by W3).
- **rationale:** ADR-0003: a failed assumption in setup reports green with zero tests (the silent-void hazard) — assumptions MUST be in-body. audit tool-testing#79/#83.
- **dependsOn:** W2-T01, W2-T02
- **risk:** low
- **verify:** `./gradlew test` green WITH a cached `client.txt`; on a clean checkout the two `contract` tests report *skipped* (not failed) and `MinTestCountGate` stays green.

### W2-T07 — Move the shared test harness out of the `agent.test` namespace
- **area:** test-infra
- **files:** `src/test/java/com/loontail/network/testkit/{Assert,SkipException,TestEnv}.java` (from `…/agent/test/`), all migrated test imports
- **type:** refactor
- **summary:** Relocate `Assert`/`SkipException`/`TestEnv` to a neutral `com.loontail.network.testkit` package and update imports, so `core` tests stop importing an `agent.*` test namespace (the test-tree boundary leak). Keep `TestMain`, `VersionVerify`, `Nextgen26JarVerify` where they are for now (retired later).
- **rationale:** ADR-0003 consequence: core tests should not depend on the agent test package; supports the dependency-law narrative.
- **dependsOn:** W2-T03, W2-T04, W2-T05, W2-T06
- **risk:** low
- **verify:** `./gradlew test` green; Grep: no `import com.loontail.network.agent.test.` under `src/test/java/com/loontail/network/core/`.

### W2-T08 — Add the registry-drift / out-of-band-verifier reconciliation note + keep `TestMain` parity
- **area:** test-infra
- **files:** `src/test/java/com/loontail/network/agent/test/TestMain.java`
- **type:** test-infra
- **summary:** While `TestMain` survives, add a one-time assertion path (a `@Test` `TestRegistryParityTest`) that the JUnit platform run reproduces all 26 registered case names (so retirement is count-AND-name verified, not prose). `VersionVerify`/`Nextgen26JarVerify` stay `main()` tools (network-bound; CI runs them on a schedule, W1-T05) — note that explicitly.
- **rationale:** audit tool-testing#78 (registry drift); ADR-0003 (retire `TestMain` only after the platform run reproduces all 26). Critique: make the count-parity an explicit gate, not prose.
- **dependsOn:** W2-T03, W2-T04, W2-T05, W2-T06
- **risk:** low
- **verify:** `TestRegistryParityTest` green; it lists 26 names matching the `TestMain` registry.

## W3 — Characterization / golden pins for the highest-risk code (BEFORE any of it is touched)

### W3-T01 — ASM contract net: COMPUTE_MAXS + isolation (`TransformerContractTest`)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/hooks/TransformerContractTest.java`
- **type:** tests
- **summary:** An executable-invariant test: assert `ScreenTransformer` constructs its `ClassWriter` with `COMPUTE_MAXS` and FAILS if changed to `COMPUTE_FRAMES` (reflective/byte assertion on the writer flag or a Textifier marker); assert `transform()` returns `null` (not throw) for a non-target class AND a corrupt buffer (B-isolation). Hardcode descriptors as the pin (HookAbiTable arrives later — W7 — and will re-point this test).
- **rationale:** ADR-0004: the verifier-sensitive core gets its strongest net first. Pins A-computemaxs, B-isolation. Critique: wave-3 net intentionally hardcodes descriptors.
- **dependsOn:** W2-T06
- **risk:** low
- **verify:** `./gradlew test` green; flipping the writer to COMPUTE_FRAMES (locally) makes it red.

### W3-T02 — ASM contract net: all 10 HookKind×shape cases defineClass-verified (`TransformerHookKindTest`)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/hooks/TransformerHookKindTest.java`
- **type:** tests
- **summary:** A `@ParameterizedTest` over the **10** named cases: `CLIENT_TICK` (`()V`), `RENDER_OVERLAY` (`(Ljava/lang/Object;II)V` synth target), and `{MOUSE_CLICK,MOUSE_SCROLL,KEY_PRESS,CHAR_TYPED} × {primitive, event-record}` (the event-record shape = first param `L…;`). Each case: synth target → `transform()` → assert the expected `INVOKESTATIC LoontailHooks.*` present → `CheckClassAdapter.verify` → `defineClass`+instantiate (JVM verifier runs the `F_SAME`/`IRETURN` guard) → drive BOTH the consume branch (child-first stub-`LoontailHooks` returning true) and the fall-through branch. Reuse the existing `ConsumeLoader`/`BytesLoader` pattern from `ScreenTransformerSmokeTest`.
- **rationale:** ADR-0004: only MOUSE_CLICK is currently defineClass-verified (audit mc-hooks#48). Pins A-consumeguard, A-eventshape. Critique: the matrix is 10, not 12 — synthesizing event-shaped CLIENT_TICK/RENDER_OVERLAY is impossible.
- **dependsOn:** W3-T01
- **risk:** low
- **verify:** `./gradlew test` reports 10 named `TransformerHookKindTest` cases green.

### W3-T03 — ASM contract net: render target + Screen/TitleScreen pairing pin (`HookTargetsTest` expansion)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/hooks/HookTargetsTest.java`
- **type:** tests
- **summary:** Expand `HookTargetsTest` (still `@Tag("contract")`, `assumeTrue` cached `client.txt`) to assert the RENDER_OVERLAY target method is **`render`** (and `extractRenderState` on the 26.x profile), instrumented on BOTH `Screen` and `TitleScreen`, tail injection preserved. Add a one-line note in the test that the instrumented method is `render`/`extractRenderState`, NOT `renderBackground`.
- **rationale:** Pins A-renderhooks at the ACTUAL target so a wave never "adds the missing renderBackground hook" (critique grounding #1). audit mc-hooks#49 doc-drift.
- **dependsOn:** W3-T02
- **risk:** low
- **verify:** with a cached 1.21.4 `client.txt`, `HookTargetsTest` green and asserts `render` on Screen+TitleScreen; skips cleanly without it.

### W3-T04 — Relay loopback round-trip pin (`SocketWebSocketPumpRoundTripTest`)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/core/relay/SocketWebSocketPumpRoundTripTest.java`
- **type:** tests
- **summary:** `@Tag("integration")` test driving `SocketWebSocketPump` over two loopback sockets + a fake `WebSocket`: assert bytes-on-the-wire both directions, `Authorization: Bearer` header present, idempotent `close()`, all under `assertTimeout(5s)`. Add the minimal test seam needed (a package-private start/fake-WebSocket entry) WITHOUT changing production behavior.
- **rationale:** audit tool-testing#80 (the untested byte-mover, the highest-risk concurrency code). I-relay pin BEFORE the closed-flag fix (W4).
- **dependsOn:** W2-T05
- **risk:** medium
- **verify:** `./gradlew test` (integration lane) green; the round-trip + idempotent-close assertions pass.

### W3-T05 — NetworkApi contract pin against a loopback `HttpServer` (`NetworkApiContractTest`)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/core/api/NetworkApiContractTest.java`
- **type:** tests
- **summary:** `@Tag("integration")` test driving `NetworkApiClient` against `com.sun.net.httpserver.HttpServer` on `127.0.0.1:0` (the `SignalingHandshakeAuthTest` pattern): assert 2xx decode of a sample DTO, that an empty/204 body currently yields a null DTO (characterize today's behavior so W4's `ApiException` fix is attributable), error-message rendering, and that the token rides the `Authorization` header only (never the URI/body). Drive via the concrete client now; reseat onto `NetworkApi` in W4-T04.
- **rationale:** audit tool-testing#80, core-api#0/#1/#2 — pins the REST trust boundary before hardening. §6.2.
- **dependsOn:** W2-T05
- **risk:** low
- **verify:** `./gradlew test` (integration) green; the empty-body case documents current null-DTO behavior.

### W3-T06 — Signaling event-codec / partial-frame pin (`SignalingClientTest` expansion)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/core/signaling/SignalingClientTest.java`
- **type:** tests
- **summary:** Extend `SignalingClientTest` to feed multi-frame messages under and over `MAX_MESSAGE_CHARS` (assert single-dispatch under the cap, drop+no-corruption over it) and a partial-frame-then-reconnect sequence — pinning the gson 13-way dispatch + buffer behavior before the codec is extracted in W4.
- **rationale:** audit tool-testing#81, core-signaling#9 — pins the implicit shape contract before `SignalEventCodec` is split out.
- **dependsOn:** W2-T05
- **risk:** low
- **verify:** `./gradlew test` green; the cap/partial-frame cases pass.

### W3-T07 — Bindings resolve-once + group-atomic soft-degrade pin via a test factory (`MinecraftBindings.of` + bridge seam)
- **area:** test-infra
- **files:** `src/main/java/com/loontail/network/agent/minecraft/MinecraftBindings.java`, `src/main/java/com/loontail/network/agent/minecraft/MinecraftBridge.java`, `src/test/java/com/loontail/network/agent/minecraft/{BridgeSoftDegradeTest,BridgeCoreFailDisablesUiTest,BindingsImmutableOnceTest}.java`
- **type:** test-infra
- **summary:** Add a package-private/test-only `MinecraftBindings.of(Map<MemberRef,Object>, EnumSet<FeatureGroup>)` factory and a package-private `MinecraftBridge` seam accepting prebuilt bindings (production still binds only via `tryInit`). Land `BridgeSoftDegradeTest`/`BridgeCoreFailDisablesUiTest` driving fakes that resolve SOME groups and not others, asserting `supports(cap)` == that group fully resolved and that a half-degraded group is gated; `BindingsImmutableOnceTest` asserts the `EnumMap`/`EnumSet` are copied (immutable once built). This is a test-only seam — NO behavior change.
- **rationale:** ADR-0019 / critique (C-corefail): pin the group-atomic boundary BEFORE the 7-adapter split (W6) so the split is verified, not just manual-confirmed. `MinecraftBindings` ctor is already package-private (L28), so the factory is the only addition.
- **dependsOn:** W2-T06
- **risk:** low
- **verify:** `./gradlew test` green; the soft-degrade/core-fail tests pass against the unmodified `MinecraftBridge` via the seam.

### W3-T08 — Capability-adapter subset invariant pin (each adapter touches only its own group's refs)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/BridgeGroupSubsetTest.java`
- **type:** tests
- **summary:** A test (data/reflection over the binding table + the eventual adapter→`MemberRef` reachability) asserting that the set of `MemberRef`s each future capability adapter is allowed to touch is a SUBSET of its own `FeatureGroup`'s refs, and that every public adapter method short-circuits on `supports(cap)`/`has(ref)` before any `bindings.method/field/constructor(...)`. Written now against the monolith's group partition (it will bind to the adapters once they exist in W6).
- **rationale:** Critique (C-corefail, major): no executable guard prevents a future `DrawOps(CORE)` dereferencing an INTEGRATED_SERVER ref or caching a stale `supports()`; this is the home (§7.4) for that rule.
- **dependsOn:** W3-T07
- **risk:** low
- **verify:** `./gradlew test` green; the subset assertion holds for the current group partition.

### W3-T09 — Mappings integrity + provider-path pin (`MappingsIntegrityTest`)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/MappingsIntegrityTest.java`
- **type:** tests
- **summary:** `@Tag("integration")` test serving a `client.txt` from `HttpServer` on `127.0.0.1:0`: characterize today's download (no SHA-1, non-atomic `ofFile`) so the W4 integrity fix is attributable, and add the target assertions the fix must satisfy (SHA-1 mismatch → safe-mode/`DownloadFailed`/delete; HTTPS-only rejected for `http://`; redirect followed). Keep `MappingSource.usable()` + `IdentityRuntime` (26.x) bypass assertions so the calendar path stays behavior-equivalent.
- **rationale:** audit mc-mappings#32/#33/#34/#67 — pins the trust root before the `MappingProvider`/`MappingTable` split (ADR-0024). Critique: reconcile with the existing `MappingSource`.
- **dependsOn:** W2-T06
- **risk:** medium
- **verify:** `./gradlew test` (integration) green; the characterization documents current behavior, the target assertions are marked pending until W4.

### W3-T10 — Correct the stale ASM/hook doc-drift (superseded-invariant note)
- **area:** docs
- **files:** `src/main/java/com/loontail/network/agent/minecraft/version/HookKind.java`, `src/main/java/com/loontail/network/agent/minecraft/version/HookSpec.java`, `src/main/java/com/loontail/network/agent/minecraft/hooks/LoontailHooks.java`
- **type:** docs
- **summary:** Fix `HookKind.RENDER_OVERLAY` Javadoc + the `LoontailHooks:83` `onRenderOverlay` error-log string + the `HookSpec` `renderBackground` example to the real `onRenderEnter`/`onRenderExit` + `render()` shape; add a `// why` noting `setInitialFocus`/`onScreenInit`/`renderBackground` are PRE-refactor names so no wave restores a deleted hook. Doc/log only — no code path change.
- **rationale:** audit mc-hooks#49; critique grounding #1. Prevents a wave re-introducing `renderBackground`.
- **dependsOn:** W3-T03
- **risk:** low
- **verify:** Grep: no `onRenderOverlay`/`renderBackground` in `LoontailHooks.java`/`HookKind.java` outside the `// why`; `./gradlew test` green.

---

# Wave 1 — `net-core` decoupling (Log port, NetworkApi port, shared HttpClient/executors, mappings split)

**Theme:** make `net-core` truly leaf and testable; land the REST/relay/signaling correctness+security fixes that the W3 pins now cover. (= ARCHITECTURE-TARGET §9 wave 4.)

### W4-T01 — Introduce `core.diag.Log` port; migrate the 3 inverting files + PresenceService onto it; inject `AgentLog`
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/core/diag/Log.java` (new), `src/main/java/com/loontail/network/core/relay/{GuestRelay,SocketWebSocketPump}.java`, `src/main/java/com/loontail/network/core/signaling/SignalingClient.java`, `src/main/java/com/loontail/network/core/presence/PresenceService.java`, `src/main/java/com/loontail/network/agent/AgentLog.java`, `src/main/java/com/loontail/network/core/LoontailNetwork.java`
- **type:** refactor
- **summary:** Define a tiny `core.diag.Log` interface (category + info/warn/debug/error). Make `AgentLog`'s categories adapt/implement it. Remove the 3 `import com.loontail.network.agent.AgentLog` lines from `GuestRelay`/`SocketWebSocketPump`/`SignalingClient` and inject a `Log` into them. Also migrate `PresenceService` off `java.lang.System.Logger` onto the injected `Log` so core has ONE diagnostics seam. Thread the `Log` through `LoontailNetwork`/constructors. Behavior-equivalent (same log lines/format).
- **rationale:** ADR-0006; the only structural inversion (audit core-root#14 area). Critique: standardise on `core.diag.Log` (not `System.Logger`) and include PresenceService so core has a single seam; preserve the `[LoontailNetwork]…[category]` format + en/ru parity.
- **dependsOn:** W2-T05
- **risk:** low
- **verify:** Grep: zero `import com.loontail.network.agent` under `src/main/java/com/loontail/network/core`; `./gradlew --offline test` green.

### W4-T02 — Dependency-law CI grep (core imports nothing from agent) + the simple package-scope checks
- **area:** test-infra
- **files:** `.github/workflows/ci.yml`, `src/test/java/com/loontail/network/build/DependencyLawTest.java`
- **type:** test-infra
- **summary:** Add a robust CI grep: fail if any `import com.loontail.network.agent` appears under `core/`. Add a lightweight `DependencyLawTest` scoped to `sourceSets.main` output that asserts the same plus "UI does not import the concrete `MinecraftBridge`" once the `McClient` port exists (assertion added in W6). Keep it grep-simple — NOT a general transitive bytecode scanner. Exclude `bin/`/non-source-set build dirs; run on a clean build.
- **rationale:** ADR-0006 consequence + ADR-0020. Critiques (both reviewers): drop the bespoke arrow-scanner; a CI grep + a minimal scoped test is the robust enforcement and can't itself break F-baseline.
- **dependsOn:** W4-T01
- **risk:** low
- **verify:** CI grep green; adding a core→agent import (locally) fails it.

### W4-T03 — Relay teardown-vs-pump race fix (`closed` flag + closed-path pump/socket close)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/core/relay/GuestRelay.java`, `src/main/java/com/loontail/network/core/relay/HostRelay.java`
- **type:** fix
- **summary:** Add `volatile boolean closed` to each relay; set it FIRST in `close()`; in the `.thenAccept` do `this.pump = started; if (closed) started.close();` and close the accepted Minecraft socket on the closed path. Add a read timeout (`setSoTimeout`) on the relay sockets treating `SocketTimeoutException` as a teardown trigger.
- **rationale:** audit core-relay#5 (HIGH) + xcut-security#69 — earliest wave its pin (W3-T04) covers. I-relay/G-async-race (relay half). ADR-0009.
- **dependsOn:** W3-T04, W4-T01
- **risk:** medium
- **verify:** `./gradlew test` (integration) green incl. a teardown-during-handshake case in `RelayManagerCleanupTest`/`SocketWebSocketPumpRoundTripTest`; no orphaned socket.

### W4-T04 — Extract the `NetworkApi` port; reseat presence/join + the test fake onto it
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/core/api/NetworkApi.java` (new), `src/main/java/com/loontail/network/core/api/NetworkApiClient.java`, `src/main/java/com/loontail/network/core/presence/PresenceService.java`, `src/main/java/com/loontail/network/core/join/JoinService.java`, `src/test/java/com/loontail/network/core/presence/PresenceServiceStateTest.java`, `src/test/java/com/loontail/network/core/api/NetworkApiContractTest.java`
- **type:** refactor
- **summary:** Extract a `NetworkApi` interface with exactly the methods presence/join/UI use (`createWorldSession/setStatus/updateWorldSession/closeWorldSession/heartbeat`; `createJoinTicket/createJoinRequest`); `NetworkApiClient implements NetworkApi` (sole HttpClient impl). Reseat `PresenceService(NetworkApi,…)`/`JoinService(NetworkApi,…)`. In the SAME task, reseat `PresenceServiceStateTest`'s `RecordingApi` to `implements NetworkApi` (no `super()` → no live `HttpClient`/selector) and `NetworkApiContractTest` onto the interface.
- **rationale:** ADR-0007: kills the "subclass-concrete + run super()" seam (audit testabilityBlocker) and the eager-HttpClient-in-ctor allocation (critique minor on ADR-0007/0008 ordering — interface MUST precede shared-client injection). Must land before the REST hardening.
- **dependsOn:** W3-T05, W2-T05
- **risk:** low
- **verify:** `./gradlew test` green; Grep: `RecordingApi` no longer `extends NetworkApiClient`; no test allocates a selector.

### W4-T05 — Harden the REST trust boundary (null-DTO → ApiException, capped/stripped error, byte-capped body)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/core/api/NetworkApiClient.java`, `src/test/java/com/loontail/network/core/api/NetworkApiContractTest.java`
- **type:** fix
- **summary:** In `handleResponse`: if `responseType != Void.class` and result == null, throw `ApiException(status, "empty response from service")`. In `parseError`: cap message length (~200) and strip control chars/newlines. Wrap the body subscriber with a byte cap instead of unbounded `ofString`. Update `NetworkApiContractTest` to assert each.
- **rationale:** audit core-api#0/#1/#2 — lands behind the new `NetworkApi` port with the HttpServer contract test (ADR-0007). E-token (UI error text stays bounded).
- **dependsOn:** W4-T04
- **risk:** low
- **verify:** `./gradlew test` green; the empty-body case now asserts `ApiException` (was null-DTO in W3-T05).

### W4-T06 — One shared `HttpClient` + centrally-owned executors, injected (no second client; no internal scheduler ownership)
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/core/api/NetworkApiClient.java`, `src/main/java/com/loontail/network/core/relay/RelayManager.java`, `src/main/java/com/loontail/network/core/signaling/SignalingClient.java`, `src/main/java/com/loontail/network/core/presence/PresenceService.java`, `src/main/java/com/loontail/network/core/LoontailNetwork.java`
- **type:** refactor
- **summary:** Accept ONE shared `HttpClient` (connectTimeout 10s), ONE `loontail-scheduler` `ScheduledExecutorService`, and the background executor by constructor; `PresenceService`/`SignalingClient` schedule on the injected scheduler and do NOT construct/own it (default the daemon factory to preserve thread naming). Remove the three redundant `HttpClient`s. (Lifecycle/shutdown ordering is finalized in W5.)
- **rationale:** ADR-0008: removes three NIO stacks, makes timing injectable (unblocks the W5 epoch race tests + deterministic heartbeat), fixes the leaked pool. Critique (ADR-0007/0008 ordering): land strictly AFTER the `NetworkApi` extraction so the injected single client and a subclass-allocated client never coexist.
- **dependsOn:** W4-T04
- **risk:** medium
- **verify:** `./gradlew test` green; Grep: exactly one `HttpClient.newBuilder`/`newHttpClient` constructed in core (at the root); presence/signaling take a `ScheduledExecutorService` param.

### W4-T07 — Inject PresenceService's scheduler/clock; idempotent single-shot `presence.start()`
- **area:** fix
- **files:** `src/main/java/com/loontail/network/core/presence/PresenceService.java`, `src/test/java/com/loontail/network/core/presence/PresenceServiceStateTest.java`
- **type:** fix
- **summary:** Guard `presence.start()` with `AtomicBoolean.compareAndSet` (no duplicate heartbeats); keep the daemon-factory default so timing is injectable for tests. Dedupe the `joinable?JOINABLE:IN_WORLD` mapping into a `statusFor(boolean)` helper; keep `MAX_PLAYERS_PER_WORLD` as the documented cap.
- **rationale:** audit core-root#16 (non-idempotent bootstrap), core-domain DRY. Sets up the epoch race fix (W5-T03).
- **dependsOn:** W4-T06
- **risk:** low
- **verify:** `./gradlew test` green; a double `start()` schedules one heartbeat (asserted).

### W4-T08 — Split `SignalingClient` into transport+backoff vs `SignalEventCodec`; reset buffer on reconnect
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/core/signaling/SignalEventCodec.java` (new), `src/main/java/com/loontail/network/core/signaling/SignalingClient.java`, `src/test/java/com/loontail/network/core/signaling/SignalingClientTest.java`
- **type:** refactor
- **summary:** Extract the 13-way gson switch into `SignalEventCodec` (parsed `JsonObject` → typed `ServerEventListener` call), leaving `SignalingClient` to own only WebSocket + capped backoff + buffer. Reset `messageBuffer.setLength(0)` in `onOpen`. Keep the drop-on-malformed invariant verbatim. Make the codec unit-testable without poking `onText`.
- **rationale:** audit core-signaling#9 + testabilityBlocker; ADR §3.2. Pinned by W3-T06.
- **dependsOn:** W3-T06, W4-T01
- **risk:** medium
- **verify:** `./gradlew test` green; new `SignalEventCodecTest` drives the codec directly (no `onText`).

### W4-T09 — Split `Mappings` → `MappingProvider` (IO/integrity) + `MappingTable` (pure), reconciled with `MappingSource`
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/MappingProvider.java` (new), `src/main/java/com/loontail/network/agent/minecraft/MappingTable.java` (new), `src/main/java/com/loontail/network/agent/minecraft/Mappings.java` (becomes thin/removed), `src/main/java/com/loontail/network/agent/minecraft/MemberResolver.java`, `src/main/java/com/loontail/network/agent/minecraft/hooks/Hooks.java`, `src/main/java/com/loontail/network/agent/LoontailNetworkAgent.java`, `src/test/java/com/loontail/network/agent/minecraft/{MappingsParseTest,MappingsLoadStatesTest,MappingsResolutionTest}.java`
- **type:** refactor
- **summary:** Introduce `MappingTable` (pure `identity()` + `obfClass/obfMethod/obfField`) and `MappingProvider` whose `load(...)` returns the existing `MappingSource`: `Obfuscated`/`IdentityRuntime` carry/build the `MappingTable`; the 3 failure variants stay safe-mode triggers (preserve `usable()`). Both `MemberResolver` and `Hooks.targets` depend ONLY on the pure `MappingTable` so the shared obf outputs are byte-stable. `IdentityRuntime` (26.x) bypasses download untouched.
- **rationale:** ADR-0024 + critique (major): the split MUST reconcile with `MappingSource`; keep one load-outcome model; keep instrumentation injection points stable.
- **dependsOn:** W3-T09, W2-T06
- **risk:** medium
- **verify:** `./gradlew test` green; `MappingsParseTest` runs against `MappingTable` with no IO; `MappingsResolution`/`HookTargets` (contract) still green with a cached `client.txt`.

### W4-T10 — Mappings integrity controls in `MappingProvider` (SHA-1+size, atomic write, HTTPS-only, followRedirects)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/MappingProvider.java`, `src/test/java/com/loontail/network/agent/minecraft/MappingsIntegrityTest.java`
- **type:** fix
- **summary:** In the `Obfuscated`-yielding download path: read `downloads.client_mappings.sha1`+`size`; download to a sibling temp file, verify status+SHA-1+byte count, then `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`; enforce HTTPS-only (reject non-`https`); add `followRedirects(NORMAL)`; delete+`DownloadFailed` (safe-mode) on mismatch. `IdentityRuntime` path untouched.
- **rationale:** audit mc-mappings#32 (HIGH)/#33/#34/#67 — one verifiable home (ADR-0024). Closes one HIGH + two MEDIUMs + three LOWs.
- **dependsOn:** W4-T09
- **risk:** medium
- **verify:** `./gradlew test` (integration) green; `MappingsIntegrityTest`: SHA-1 mismatch → safe-mode + cache deleted; `http://` rejected; redirect followed.

### W4-T11 — `MemberResolver.resolveField` symmetry + `MemberBinding.unmappedField` factory
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/MemberResolver.java`, `src/main/java/com/loontail/network/agent/minecraft/version/MemberBinding.java`, `src/test/java/com/loontail/network/agent/minecraft/MemberResolverFieldTest.java` (new)
- **type:** fix
- **summary:** Make `resolveField` honor `binding.mapped()` (`binding.mapped() ? obfField(...) : memberName(...)`), mirroring `resolveMethod` (L103 vs L122); add a `MemberBinding.unmappedField(...)` factory mirroring `unmappedMethod`. Add a resolver test with an unmapped field. No current binding changes behavior (all fields are mapped today).
- **rationale:** audit mc-resolver#44 — the cheap ~5-line fix that closes the real trap WITHOUT the 87-site sealed migration (critique major on ADR-0022; ADR-0019 already proposes this).
- **dependsOn:** W2-T06
- **risk:** low
- **verify:** `./gradlew test` green; `MemberResolverFieldTest` resolves an `unmappedField` literally and a mapped field through the table.

---

# Wave 2 — Composition root + lifecycle + epoch state (agent-runtime spine)

**Theme:** the single composition root with constructor injection, the immutable `AgentRuntime` (REPLACING `LoontailNetwork`), `AtomicBoolean` lifecycle + two-phase shutdown, and the epoch-record async-race fix as its OWN gated task. (= ARCHITECTURE-TARGET §9 wave 5.)

### W5-T01 — Introduce `AgentSettings` from an injectable `PropertySource`; fix devMode gap; rename `MainThreadExecutor`→`BackgroundExecutor`
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/AgentSettings.java` (new), `src/main/java/com/loontail/network/agent/PropertySource.java` (new), `src/main/java/com/loontail/network/agent/{AgentArgs,AgentConfig,AgentLog,Lang}.java`, `src/main/java/com/loontail/network/core/BackgroundExecutor.java` (from `MainThreadExecutor`), `src/main/java/com/loontail/network/core/LoontailNetwork.java`, `src/main/java/com/loontail/network/agent/AgentClient.java`
- **type:** refactor
- **summary:** Build an immutable `AgentSettings` once from an injectable `PropertySource` (default = `System`) carrying serviceUrl/headless/devMode/debug/autoAdvertise/lang/version; preserve property>env>default order + http→ws derivation; fix the `devMode` promotion gap (audit). Make `AgentLog`'s sink and `Lang`'s locale instance-injectable (keep the 8 categories + en/ru parity). Rename `MainThreadExecutor`→`BackgroundExecutor` with a `// why` "never touch Minecraft objects".
- **rationale:** ADR-0025 (four-place config split-brain + devMode asymmetry + static-init coupling); audit core-root#14/#15. Low blast radius (88 log call-sites/format untouched).
- **dependsOn:** W2-T04, W4-T01
- **risk:** medium
- **verify:** `./gradlew test` green; new `AgentSettingsTest` parameterizes via a fake `PropertySource`; `LangParityTest`/`LangDuplicateKeyTest` green; Grep: no `MainThreadExecutor` remains.

### W5-T02 — Composition root + immutable `AgentRuntime` (REPLACES `LoontailNetwork`); constructor injection; no DI framework
- **area:** restructure
- **files:** `src/main/java/com/loontail/network/agent/AgentRuntime.java` (new), `src/main/java/com/loontail/network/agent/LoontailNetworkAgent.java`, `src/main/java/com/loontail/network/core/LoontailNetwork.java` (DELETED), `src/main/java/com/loontail/network/agent/AgentClient.java`, `src/main/java/com/loontail/network/agent/AgentEventListener.java`
- **type:** restructure
- **summary:** Make `LoontailNetworkAgent.bootstrapNetwork` the single composition root building the graph by constructor (settings, shared HttpClient, scheduler, background executor, session, api, presence, relay, join, signaling). Introduce the immutable `AgentRuntime` record (settings/session/api/presence/relay/join) and **DELETE `LoontailNetwork`** (including its dead `get()/isReady()/config()/mainThread()` — audit core-root#15) in the same step. Constructors validate+store only; no `new` of a cross-layer collaborator below the root. No DI framework.
- **rationale:** ADR-0010; critique (minor): `AgentRuntime` REPLACES `LoontailNetwork` (delete it) rather than sitting beside it; `LoontailNetwork.get()` is dead so this is deletion, not re-route (grounding #3).
- **dependsOn:** W5-T01, W4-T06
- **risk:** high
- **verify:** `./gradlew --offline test` green; Grep: `LoontailNetwork` gone; no `static …get()` singletons remain except the (not-yet-introduced) hook callback; the graph builds by constructor.

### W5-T03 — `PresenceService.HostWorld` epoch-record async-race fix (SANCTIONED behavior change, own gated task)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/core/presence/PresenceService.java`, `src/test/java/com/loontail/network/core/presence/PresenceServiceStateTest.java`, `src/test/java/com/loontail/network/core/presence/PresenceEpochRaceTest.java` (new)
- **type:** fix
- **summary:** Collapse the four `volatile`s into one immutable `record HostWorld(UUID id, WorldSessionDto world, int lanPort, boolean joinable)` in a single `AtomicReference`, stamped with a monotonic epoch; `openWorld` captures the epoch before the async create and its success callback `updateAndGet`s only if the epoch still matches; `closeWorld` bumps the epoch + clears. Write `PresenceEpochRaceTest` (enabled by the now-injectable executor, W4-T06) driving open-callback-after-close. This is a FIX (audit core-session#12 HIGH), landed as its OWN task — never bundled with structural churn.
- **rationale:** ADR-0009; critique (major): the epoch migration changes the concurrency model (a fix, not equivalence) so it lands like A-renderdepth, separately gated.
- **dependsOn:** W4-T06, W4-T07
- **risk:** medium
- **verify:** `./gradlew test` green; `PresenceServiceStateTest` (happy path) unchanged; `PresenceEpochRaceTest` proves a stale open callback no-ops after close.

### W5-T04 — `AtomicBoolean` lifecycle gates + one two-phase graceful shutdown hook
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/Lifecycle.java` (new), `src/main/java/com/loontail/network/agent/AgentClient.java`, `src/main/java/com/loontail/network/core/presence/PresenceService.java`, `src/main/java/com/loontail/network/core/signaling/SignalingClient.java`, `src/test/java/com/loontail/network/agent/LifecycleTest.java` (new)
- **type:** refactor
- **summary:** Extract a `Lifecycle` owning the bootstrap loop + thread provisioning + ONE shutdown hook. Replace `started`/`running`/`bootstrapped` `volatile boolean`s with `AtomicBoolean.compareAndSet` (single-shot start, idempotent shutdown). The shutdown hook runs the documented order (closeWorld → relay.closeAll → presence/scheduler graceful-shutdown → signaling.disconnect), never `System.exit`; every owned executor gets `shutdown → awaitTermination(5s) → shutdownNow → awaitTermination` (restoring interrupt status). Fixes the leaked `loontail-core` pool.
- **rationale:** ADR-0008/0009; audit core-root#17, xcut-concurrency#62/#74. (`Lifecycle` is carved out of `AgentClient` here; host/join controllers follow in W6.)
- **dependsOn:** W5-T02, W5-T03
- **risk:** medium
- **verify:** `./gradlew test` green; `LifecycleTest`: `start()`/`stop()` twice is a no-op the second time and throws nothing; shutdown order asserted via a fake.

### W5-T05 — Read `LaunchSession` once into an immutable `LaunchContext`; harden `--uuid`/value-flag
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/LaunchSession.java`, `src/main/java/com/loontail/network/agent/LaunchContext.java` (new), `src/main/java/com/loontail/network/agent/LoontailNetworkAgent.java`, `src/main/java/com/loontail/network/agent/AgentClient.java`, `src/test/java/com/loontail/network/agent/LaunchSessionParseTest.java`
- **type:** fix
- **summary:** Read `LaunchSession.read()` ONCE into an immutable `LaunchContext` threaded setup→bootstrap (no re-tokenising `sun.java.command` per backoff). Harden `normalizeUuid` to return `null` on `UUID.fromString` failure (so `hasIdentity()` stays false — audit agent-config#23) and skip a value-flag assignment when the next token starts with `--` (audit agent-config#25). Preserve the whitelist (E-token).
- **rationale:** audit agent-config#23/#25; ADR §3.4. Keeps secrets out; pinned by `LaunchSessionSecurityTest`/`…ParseTest`.
- **dependsOn:** W2-T04, W5-T02
- **risk:** low
- **verify:** `./gradlew test` green; `LaunchSessionParseTest` adds a malformed-`--uuid`→`hasIdentity()==false` case and a `--username --uuid …` case.

---

# Wave 3 — Orchestrator/bridge split, hook seam, bridge-init relocation, capability adapters

**Theme:** decompose `AgentClient` into controllers behind the `McClient` port; introduce the `HookBridge` callback + `HookDispatcher` seam; relocate bridge-init ownership; split `MinecraftBridge` into capability adapters; the `JoinState` epoch fix; the render-depth fix. (= ARCHITECTURE-TARGET §9 wave 6, plus the render-depth task from wave 3 and the UI-port inversion that the critique pulled into this wave.)

### W6-T01 — `HookDispatcher` instance seam behind the static `LoontailHooks` ABI (ABI byte-stable)
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/hooks/HookDispatcher.java` (new), `src/main/java/com/loontail/network/agent/minecraft/hooks/LoontailHooks.java`, `src/test/java/com/loontail/network/agent/minecraft/hooks/HookDispatcherTest.java` (new)
- **type:** refactor
- **summary:** Keep every `LoontailHooks` static (the `INVOKESTATIC` ABI) byte-stable but make each a thin shim delegating to a swappable instance `HookDispatcher` holding `overlay` + render-nesting state (`renderDepth`/`renderScreen`/…), set via `setOverlay`/install. The dispatcher reference is published once at install (the existing single `volatile overlay` semantics); nesting state stays render-thread-confined — NO added synchronization/volatile. Tests get a fresh dispatcher per test.
- **rationale:** ADR-0016; critique (major): `HookAbiTableTest` keeps asserting the STATIC name+descriptors (what bytecode binds), the dispatcher is a private delegate only; do NOT widen the field memory model.
- **dependsOn:** W3-T02
- **risk:** medium
- **verify:** `./gradlew test` green; `HookDispatcherTest` resets nesting per test; `TransformerHookKindTest` still green (ABI unchanged).

### W6-T02 — Render-depth exception-pairing fix (the ONE sanctioned core behavior change; own gated task)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/hooks/ScreenTransformer.java`, `src/main/java/com/loontail/network/agent/minecraft/hooks/HookDispatcher.java`, `src/test/java/com/loontail/network/agent/minecraft/hooks/TransformerRenderDepthTest.java` (new)
- **type:** fix
- **summary:** Make enter/exit exception-paired so a mid-render throw still runs `onRenderExit` (wrap the instrumented render body in try/finally in the transformer, under COMPUTE_MAXS with a correct exception-handler table + verified frame, OR reset depth=0 at the top-level frame start). Land it BEHIND the `HookDispatcher` seam. Gate with `TransformerRenderDepthTest`: a synth target whose render body throws still drives `onRenderExit` (defineClass+invoke). Land as its OWN task, never bundled.
- **rationale:** audit mc-hooks#47 (permanently-disables-overlay) — the single sanctioned behavior change inside the behavior-equivalent core (ADR-0004 §6.3). Highest verifier-failure risk (try/finally frame), so isolated + gated.
- **dependsOn:** W6-T01, W3-T01
- **risk:** high
- **verify:** `./gradlew test` green; `TransformerRenderDepthTest`: an exception in the synth render body still triggers `onRenderExit`; `CheckClassAdapter.verify` + `defineClass` pass.

### W6-T03 — Introduce the `McClient` driven port; UI/controllers depend on it (bridge is sole impl)
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/McClient.java` (new), `src/main/java/com/loontail/network/agent/minecraft/MinecraftBridge.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/{NetworkOverlay,Canvas,Toasts,Icons,WorldControls}.java`, `src/main/java/com/loontail/network/agent/AgentClient.java`
- **type:** refactor
- **summary:** Extract an `McClient` interface (the typed reflective facade the UI/controllers call); `MinecraftBridge implements McClient` (sole impl). Retarget UI + the orchestrator to depend on `McClient` (signatures unchanged). Collapse `MinecraftBridge`'s `ready`/`failed`/`bindings` `volatile`s into one published sealed state `Unbound | Ready(MinecraftBindings) | Failed`, set once under the existing `synchronized tryInit`, so "bindings non-null iff ready" is type-enforced.
- **rationale:** ADR-0017: the port lets tests inject an in-memory fake; the published state removes the latent NPE. Enables the W4 dependency-law UI assertion.
- **dependsOn:** W3-T07, W5-T02
- **risk:** medium
- **verify:** `./gradlew test` green; `DependencyLawTest` now asserts UI imports `McClient`, not the concrete `MinecraftBridge`; bindings-state is one sealed type.

### W6-T04 — Move bridge-init OWNERSHIP into lifecycle; capture loader at the first transform-hook callback that carries an MC object
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/MinecraftBridge.java`, `src/main/java/com/loontail/network/agent/minecraft/hooks/HookDispatcher.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/NetworkOverlay.java`, `src/main/java/com/loontail/network/agent/Lifecycle.java`, `src/test/java/com/loontail/network/agent/minecraft/BridgeInitCaptureTest.java` (new)
- **type:** refactor
- **summary:** Move `tryInit` ownership out of `NetworkOverlay.onRender` (today `bridge.tryInit(screen.getClass().getClassLoader())` at `NetworkOverlay:73`) into lifecycle/dispatcher: capture Minecraft's own loader at the FIRST transform-hook callback that carries an MC object — i.e. the first `onRenderEnter(screen, …)` (the input guards also carry `screen`; `onClientTick()` is `()V` and carries NO loader). Controllers/overlay consume an already-or-pending-ready `McClient` and no longer re-check `tryInit` per frame. **PRESERVE** bind-once, via-MC's-own-loader, never-before-Screen-loads. Do NOT claim this "fixes frame-coupling" — restate the invariant as "init occurs at the first hook callback carrying an MC object; readiness is consumed by a pending-ready handle, not re-checked per frame." `BridgeInitCaptureTest` proves the loader source is the transform callback (not a re-entrant render-frame re-check) and that bind-once holds.
- **rationale:** ADR-0017 + critique (BLOCKER): there is no callback that fires before a frame yet carries an MC object; `onClientTick` has no `this`. Resolve via the simpler path (capture at `onRenderEnter`, move only ownership), and pin the loader source so a wave can't wire it to `onClientTick` (NPE/no-bind) or silently re-introduce per-frame coupling.
- **dependsOn:** W6-T01, W6-T03
- **risk:** high
- **verify:** `./gradlew test` green; `BridgeInitCaptureTest` asserts `tryInit` is driven from the first transform/render-enter callback and binds once; **manual in-game render-confirm** (overlay draws once on top; host/join no longer wait on a re-checked frame).

### W6-T05 — Decompose `MinecraftBridge` into per-FeatureGroup capability adapters behind the facade
- **area:** restructure
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ops/{DrawOps,AvatarOps,IconOps,HostOps,JoinOps,SoundOps,InputOps}.java` (new), `src/main/java/com/loontail/network/agent/minecraft/MinecraftBridge.java`, `src/test/java/com/loontail/network/agent/minecraft/{BridgeSoftDegradeTest,BridgeCoreFailDisablesUiTest,BridgeGroupSubsetTest}.java`
- **type:** restructure
- **summary:** Extract `DrawOps`(CORE), `AvatarOps`, `IconOps`, `HostOps`, `JoinOps`, `SoundOps`, `InputOps`, each holding the SAME immutable `MinecraftBindings`; `MinecraftBridge` becomes a thin aggregator (<200 LOC) delegating to them, `McClient` signatures unchanged. Each adapter keeps its exact `catch(Throwable)` isolation and `has(MemberRef)` era-branching, and (enforced by `BridgeGroupSubsetTest`, W3-T08) touches ONLY its own group's refs and short-circuits on `supports()`/`has()` before any `bindings.*`. The per-adapter caches move off the monolith.
- **rationale:** ADR-0019 (testability is the goal; <500 LOC a side benefit; audit mc-bridge#42). Critiques (major, both reviewers): land the `MinecraftBindings.of` seam + soft-degrade/subset tests FIRST (W3-T07/T08) so this split is verified, not just manual-confirmed; keep it its own separately-revertable task across the ~89 reflective call sites.
- **dependsOn:** W3-T07, W3-T08, W6-T03
- **risk:** high
- **verify:** `./gradlew test` green; `BridgeSoftDegradeTest`/`BridgeCoreFailDisablesUiTest`/`BridgeGroupSubsetTest` pass against the adapters; **manual in-game render-confirm**.

### W6-T06 — Marshal server-state writes (op/kick/cheats) onto the integrated-server thread inside `HostOps`
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ops/HostOps.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/WorldControls.java`
- **type:** fix
- **summary:** Route `setPlayerOp`/`kickPlayer`/`setCheatsAllowed` through the integrated server's own executor (reachable reflectively from the `MinecraftServer` `HostOps` already holds) instead of the render-thread click handler; document `worldPlayers` as a best-effort cached snapshot refreshed once per render pass. Preserve the best-effort/no-op-on-failure contract.
- **rationale:** audit mc-bridge#39 / xcut-resilience#73 — removes a masked cross-thread mutation. Lands AFTER `HostOps` exists (ADR-0019).
- **dependsOn:** W6-T05
- **risk:** medium
- **verify:** `./gradlew test` green; **manual in-game host-world op/kick confirm** (still works, now on the server thread).

### W6-T07 — Split `AgentClient` orchestration into `HostController` + `JoinController` (injected); introduce `HookBridge` callback
- **area:** restructure
- **files:** `src/main/java/com/loontail/network/agent/HostController.java` (new), `src/main/java/com/loontail/network/agent/JoinController.java` (new), `src/main/java/com/loontail/network/agent/minecraft/hooks/HookBridge.java` (new), `src/main/java/com/loontail/network/agent/AgentClient.java` (DELETED), `src/main/java/com/loontail/network/agent/minecraft/hooks/LoontailHooks.java`, `src/main/java/com/loontail/network/agent/AgentEventListener.java`, `src/test/java/com/loontail/network/agent/{HostControllerAdvertiseTest,JoinControllerTest}.java` (new)
- **type:** restructure
- **summary:** Move host logic (`autoOpenToLan`/`syncWorldAdvertisement`/`applyHostOnlineMode`) into `HostController` and join logic (`autoConnectIfPending`/`updateJoinedWorldState`/`requestConnect`) into `JoinController`, each injected with `McClient`, the `net-core` ports, `NetworkUi`, a `Clock`, and the background `Executor`. Keep `onClientTick` as the single tick entry (tick-thread confinement). **DELETE `AgentClient`**; introduce a NEW thin static `HookBridge` (`HookBridge.get()`/`HookBridge.install(host, joinCtl)`) as the sole sanctioned `INVOKESTATIC` callback surface, and repoint `LoontailHooks.onClientTick()` at `HookBridge.get()`. (The pre-fix tick semantics are preserved here; the `JoinState` epoch FIX is W6-T08.)
- **rationale:** ADR-0015/0010/0016; critiques (major): name the surviving callback apart from the demoted orchestrator (`HookBridge`, not in-place `AgentClient`) so the byte-sensitive hook path isn't thrashed; the orchestrator `AgentClient` is fully deleted.
- **dependsOn:** W5-T04, W6-T01, W6-T03
- **risk:** high
- **verify:** `./gradlew test` green; `HostControllerAdvertiseTest`/`JoinControllerTest` run with fakes (no statics/live IO); Grep: `AgentClient` gone, `HookBridge.get()` is the only static the hooks reach.

### W6-T08 — Inject the UI data/action port; retarget the 5 `AgentClient.get()` call sites (acyclic, WITH the narrowing)
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ui/NetworkUiPort.java` (new), `src/main/java/com/loontail/network/agent/minecraft/ui/NetworkOverlay.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/FriendsModal.java`, `src/main/java/com/loontail/network/agent/minecraft/hooks/LoontailHooks.java`, `src/main/java/com/loontail/network/agent/{HostController,JoinController}.java`
- **type:** refactor
- **summary:** Define a narrow injected UI data/action port (`requestConnect`/`network`-data accessors/`joinedWorldSessionId`/`joinedWorldAllowsFriendInvites`) and retarget the 5 `AgentClient.get()` call sites — `NetworkOverlay:352` (`network()`), `NetworkOverlay:411` (`requestConnect`), `FriendsModal:86`/`:206` (joinedWorld*), and the bytecode-reachable `LoontailHooks.onClientTick` (→ `HookBridge`) — so the UI no longer reaches UP into the orchestrator. Inject the port into `NetworkOverlay` at construction (in the root) and into modals via the view-model (W7). This lands IN THE SAME WAVE as the `HookBridge` narrowing.
- **rationale:** ADR-0018/0010 + critique (BLOCKER, ordering): the UI→orchestrator edge MUST be inverted in/before the wave that narrows the callback; the 4 UI call sites move to the injected port first, then the bytecode-only surface is `HookBridge`.
- **dependsOn:** W6-T07
- **risk:** medium
- **verify:** `./gradlew test` green; Grep: zero `AgentClient.get()` and zero `LoontailNetwork.get()` anywhere; the UI reaches data only via the injected port + `HookBridge` (bytecode only).

### W6-T09 — `JoinController.JoinState` epoch-record async-race fix (SANCTIONED behavior change, own gated task)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/JoinController.java`, `src/test/java/com/loontail/network/agent/JoinStateEpochTest.java` (new)
- **type:** fix
- **summary:** Collapse the 7 join/host tick fields (`enteredJoinedWorld`/`leaveScheduled`/`tickFailureStreak`/`joinGraceTicks`/`joinedWorldSessionId`/`joinedWorldAllowsFoF`/`pendingConnectAddress`) into ONE immutable `record JoinState(long epoch, Phase phase, UUID worldSessionId, boolean allowsFoF, String pendingAddr, …)` in an `AtomicReference`, mutated only via `updateAndGet`; `requestConnect`'s `whenComplete` captures the epoch at issue-time and applies only if it still matches (fixes the `enteredJoinedWorld` write-from-async-callback race at the old `AgentClient:349`); any clear bumps the epoch. Use a fake `Clock` for the grace-tick countdown. Land as its OWN task.
- **rationale:** ADR-0009 + critique (major): this is the FIX for audit #20/#60 (thread-confinement → lock-free CAS, changed stale-callback timing), so it is NOT bundled into the structural split (W6-T07); pin the pre-fix tick semantics first so the split is provably equivalent independently.
- **dependsOn:** W6-T07
- **risk:** medium
- **verify:** `./gradlew test` green; `JoinStateEpochTest` proves a stale connect callback no-ops after a clear and the grace timeout fires deterministically via the fake `Clock`.

---

# Wave 4 — UI seam (Surface/Widgets/view-model), local UI fixes, non-blocking premain

**Theme:** the `Surface` test seam + the small/local UI fixes first (minimal churn), then the Controller/Widgets/view-model extraction as test-driven follow-ups; the cache-only premain + background prefetch. (= ARCHITECTURE-TARGET §9 wave 7.)

### W7-T01 — Extract a `Surface` interface (Canvas as impl + a fake) — the offline render seam
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ui/Surface.java` (new), `src/main/java/com/loontail/network/agent/minecraft/ui/Canvas.java`, `src/test/java/com/loontail/network/agent/minecraft/ui/FakeSurface.java` (new test), `src/test/java/com/loontail/network/agent/minecraft/ui/CanvasLayoutTest.java` (new)
- **type:** refactor
- **summary:** Define a narrow `Surface` interface (`rect/text/ellipsize/textWidth/clip/layer/avatar/icon` + screen metrics) that `Canvas` implements over `McClient`; have the overlay/modals/`RowList`/`Widgets` draw against `Surface`. Provide a `FakeSurface` and a first `CanvasLayoutTest` exercising layout/hit-test/draw-order offline. Keep per-frame try/catch + throws-on-failure on the real `Canvas`. `Canvas` is already a package-private draw surface over the bridge, so this is largely formalizing its role into an interface.
- **rationale:** ADR-0018 + critiques (both, major): the `Surface` seam is the one change that genuinely unblocks offline UI tests; do it with minimal churn FIRST, before the larger overlay split.
- **dependsOn:** W6-T03
- **risk:** medium
- **verify:** `./gradlew test` green; `CanvasLayoutTest` asserts a layout against `FakeSurface` with no Minecraft.

### W7-T02 — Local UI fixes: kill dead `NetworkData.onChange`; single-owner writes; incremental ellipsize; per-frame worldPlayerNames hoist
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ui/NetworkData.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/NetworkOverlay.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/Canvas.java`, `src/main/java/com/loontail/network/agent/minecraft/ui/FriendsModal.java`
- **type:** fix
- **summary:** Delete the vestigial `onChange` Runnable + the no-op constructor (`NetworkData` only ever `new NetworkData(() -> {})` — overlay L57); route query/searchResults mutation through synchronized/atomic `NetworkData` methods (close the lost-update race); make `Canvas.ellipsize` incremental (accumulate width per char, drop the O(n²) rebuild); compute the world player-name set once per render pass in `FriendsModal.buildRows` and pass it into `searchRow` (drop the per-result reflective server walk).
- **rationale:** audit mc-ui-overlay#50/#51/#52, xcut-concurrency#61 — small, local, now testable behind `Surface`/`FakeSurface`.
- **dependsOn:** W7-T01
- **risk:** low
- **verify:** `./gradlew test` green; Grep: no `onChange` in `NetworkData`; an ellipsize test against `FakeSurface` is output-identical and single-pass.

### W7-T03 — Split `NetworkOverlay` into Controller + stateless `Widgets` (signatures byte-stable for the hooks)
- **area:** restructure
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ui/Widgets.java` (new), `src/main/java/com/loontail/network/agent/minecraft/ui/NetworkOverlay.java`, `src/test/java/com/loontail/network/agent/minecraft/ui/WidgetsTest.java` (new)
- **type:** restructure
- **summary:** Carve the embedded widget kit (`button/iconButton/toggleSwitch/searchField/scrollbar/setContentHeight`) into a stateless `Widgets` taking `(Surface, pointer, hotspot-sink)`; the controller keeps only frame state + dispatch. Keep the public `on*`/`NetworkUi` method signatures byte-stable (the ASM hooks bind them). Test `Widgets` against `FakeSurface`. Test-driven: pull `Widgets` only as the widget tests need it.
- **rationale:** ADR-0018 + critique (major): treat the Controller/Widgets extraction as a SEPARATE, test-driven step after the `Surface` seam, not a mandated 4-seam up-front split.
- **dependsOn:** W7-T01, W7-T02
- **risk:** medium
- **verify:** `./gradlew test` green; `WidgetsTest` exercises hit-testing against `FakeSurface`; `on*` signatures unchanged (HookTargets/TransformerHookKind still green).

### W7-T04 — Modal view-models + DRY scaffolding (invert modal→controller dependency)
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ui/{OverlayModal,ActivityModal,FriendsModal,WorldModal,ModalShell,RowList}.java`, `src/test/java/com/loontail/network/agent/minecraft/ui/ModalRowsTest.java` (new)
- **type:** refactor
- **summary:** Change `OverlayModal.render` to take an immutable per-modal view-model (rows already built, host-player set, flags) + a `Widgets`/`Surface` surface instead of the whole controller; make `buildRows`/`searchRow`/`members` pure functions testable without Minecraft. Hoist the 4× copy-pasted empty-state, the duplicated create-ticket-then-connect block, and the per-modal list skeleton into `RowList.empty(...)`/`ModalShell.renderList(...)`/a `connectFromTicket(future,label)` helper. Behavior-equivalent rows.
- **rationale:** audit mc-ui-modals#54/#55/#56/#57; ADR-0018 (view-model inverts the dependency, makes rows pure).
- **dependsOn:** W7-T03
- **risk:** medium
- **verify:** `./gradlew test` green; `ModalRowsTest` asserts `buildRows` output for sample DTOs with no Minecraft; modals no longer reference the controller directly.

### W7-T05 — Non-blocking premain: cache-only mappings at premain + background prefetch
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/MappingProvider.java`, `src/main/java/com/loontail/network/agent/LoontailNetworkAgent.java`, `src/test/java/com/loontail/network/agent/minecraft/MappingProviderCacheOnlyTest.java` (new)
- **type:** fix
- **summary:** Add a cache-only `MappingProvider.loadCached(...)` (no network) + an async `prefetch(...)` seam. On the premain thread, register the transformer using ONLY an already-cached `client.txt`; if absent, register NOTHING this run (→ `NoopNetworkUi`) and kick a background prefetch for next launch. Warm-cache path is behavior-equivalent; the cold path trades no-overlay-this-run for a window that never hangs.
- **rationale:** audit agent-runtime#19 (HIGH, P0) + ADR-0013/0024. H-nonblocking. Depends on the `MappingProvider` split (W4-T09).
- **dependsOn:** W4-T09, W4-T10
- **risk:** high
- **verify:** `./gradlew test` green; `MappingProviderCacheOnlyTest`: cold cache → no transformer registered + prefetch kicked; warm cache → registered as before.

### W7-T06 — `PremainNoIoTest` as a runtime socket/file probe (not a static call-graph)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/PremainNoIoTest.java` (new)
- **type:** tests
- **summary:** Call `LoontailNetworkAgent.premain` with a stub `Instrumentation` and a probe (a custom `SocketImplFactory`/URL-stream-handler or a JFR/`Files` interception) that FAILS the test if any socket or mappings-file network read occurs on the premain thread. State explicitly it is a best-effort tripwire, not a proof.
- **rationale:** H-nonblocking executable gate; critique (major): use a RUNTIME probe, not a transitive bytecode call-graph engine (which would be untested analysis code on the safety path).
- **dependsOn:** W7-T05
- **risk:** medium
- **verify:** `./gradlew test` green; injecting a synchronous download on the premain path makes it red.

---

# Wave 5 — Security/version-additivity assertion tests + version model accessors + TS harness

**Theme:** the remaining executable invariant gates (E-token source scan, version-literal leak), the additive-calendar accessors, and the TS launcher hardening. (= ARCHITECTURE-TARGET §9 wave 8.)

### W8-T01 — `SecuritySourceScanTest` (forbidden identifiers grep + LaunchSession whitelist) — robust form
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/SecuritySourceScanTest.java` (new)
- **type:** tests
- **summary:** A plain scan over the main source/bytes for the three forbidden identifiers (`accessToken`/`xuid`/`clientId`) failing on any read/log/send occurrence, PLUS reuse the already-green `LaunchSessionSecurityTest` whitelist behavior and assert `devMode=false ⇒ online=true`. State it is a best-effort tripwire (not a semantic taint analysis). Scope to `sourceSets.main`, exclude `bin/`.
- **rationale:** E-token; critique (major): keep the existing behavioral whitelist test + a robust grep, NOT a "read/log/send" semantic analysis with false-confidence modes.
- **dependsOn:** W5-T05
- **risk:** low
- **verify:** `./gradlew test` green; adding `accessToken` to a logged string (locally) makes it red.

### W8-T02 — `McVersion.isCalendarAtLeast(year, drop)` + pre-release `compareTo` tie-break (parse stays total)
- **area:** fix
- **files:** `src/main/java/com/loontail/network/agent/minecraft/version/McVersion.java`, `src/test/java/com/loontail/network/agent/minecraft/version/McVersionTest.java`, `src/test/java/com/loontail/network/agent/minecraft/version/VersionMatrixTest.java`
- **type:** fix
- **summary:** Add `McVersion.isCalendarAtLeast(int year, int drop)` (true for CALENDAR by year/drop, true for UNKNOWN). Carry the pre-release ordinal (CALENDAR regex group 4) as a `compareTo` tie-break ordering a pre-release just below its target patch; reflect it in `equals`/`hashCode` carefully so release-era ordering is byte-stable. `parse` stays TOTAL (unparseable → UNKNOWN=newest). Land behind expanded `McVersionTest` cases (pre/rc/snapshot/junk) FIRST; re-assert `select()`/`VersionProfiles` ordering via `VersionMatrixTest`.
- **rationale:** audit mc-version#58/#59; ADR-0023. Critique (minor): land the new ordinal behind tests first; keep parse total; re-assert selection ordering after.
- **dependsOn:** W2-T03
- **risk:** medium
- **verify:** `./gradlew test` green; `McVersionTest` orders `26.1-pre-1 < 26.1-pre-9 < 26.1`; `VersionMatrixTest` selection unchanged.

### W8-T03 — `NoVersionLiteralLeakTest` (regex over main source, excluding the version package)
- **area:** tests
- **files:** `src/test/java/com/loontail/network/agent/minecraft/version/NoVersionLiteralLeakTest.java` (new), `src/main/java/com/loontail/network/agent/minecraft/version/VersionProfile.java`, `src/main/java/com/loontail/network/agent/minecraft/version/Profile_1_20_2.java`
- **type:** tests
- **summary:** A regex scan (e.g. `\b1\.2[0-9]`, `\b26\.`) over `sourceSets.main` (excluding the `version/` package and `bin/`) failing if a concrete MC version string / era branch leaks outside `version`. Add a `// why` on `VersionProfile` recording "intentionally open" (D-addprofile) and on `Profile_1_20_2` naming the protected-fragment override points. State it is a best-effort tripwire.
- **rationale:** ADR-0021 (open `VersionProfile`); D-addprofile. Critique (major): a regex grep, not call-graph analysis.
- **dependsOn:** W2-T03
- **risk:** low
- **verify:** `./gradlew test` green; planting `"1.21.4"` in a non-version file (locally) makes it red.

### W8-T04 — TS harness: `lib/args.ts` (`parseArgs` + validated numeric flags + `--help`)
- **area:** refactor
- **files:** `scripts/lib/args.ts` (new), `scripts/launch.ts`, `scripts/lib/args.test.ts` (new)
- **type:** refactor
- **summary:** Extract `node:util.parseArgs` + a `parsePositiveInt(flag, raw, {min})` rejecting NaN/non-integer/out-of-range for `--mem`(≥512)/`--clients`(≥1)/`--timeout`(≥0); add `--help`/`-h`; keep `--mc` as a manual alias for `--version`; make `requireValue` reject values starting with `--`. `private` keyword, no `any`. Add `node:test` cases.
- **rationale:** audit tool-launcher#93; ADR §3.5. Biome-only, `private`, no `any`.
- **dependsOn:** W1-T05
- **risk:** medium
- **verify:** `biome check ./scripts` + `tsc --noEmit` clean; `node --test` green for `args.test.ts`; `--clients foo` exits with a clear error.

### W8-T05 — TS harness: jar selection by mtime/semver + a single combined AbortController + smoke gate
- **area:** fix
- **files:** `scripts/lib/agent.ts`, `scripts/launch.ts`, `scripts/lib/smoke.ts` (new), `scripts/lib/agent.test.ts` (new)
- **type:** fix
- **summary:** `findAgentJar` selects by newest mtime (tie-break: numeric semver), not lexical sort — a test asserts `…-0.10.0.jar` wins over `…-0.9.0.jar`. Track each client's abort surface BEFORE the first `await` and combine SIGINT/`--timeout` via `AbortSignal.any([controller.signal, AbortSignal.timeout(...)])` so an interrupt during the multi-GB base install actually aborts. Add `lib/smoke.ts`: `--dry-run` command-assembly check + a readiness scan for `[LoontailNetwork] … ready` and absence of `error|exception|crash`; a pre-launch assertion that the freshly built shadowJar exists and carries `Premain-Class`.
- **rationale:** audit tool-launcher#92/#94/#95; ADR §3.5/§8.2.
- **dependsOn:** W8-T04
- **risk:** medium
- **verify:** `node --test` green incl. the mtime/semver picker; `biome check`/`tsc --noEmit` clean; `--dry-run` asserts `Premain-Class` present.

---

# Wave 6 — Assertion-library conversion + dead-code removal + docs (LAST, no structural churn overlap)

**Theme:** convert `Assert.*` → JUnit `Assertions` (pass 2), retire `TestMain`, remove proven-dead code, optional sealed `MemberBinding`, and rewrite/archive docs. (= ARCHITECTURE-TARGET §9 waves 2-pass-2 + 9.)

### W9-T01 — Convert all migrated tests `Assert.*` → `org.junit.jupiter.api.Assertions` (pass 2)
- **area:** tests
- **files:** all `src/test/java/com/loontail/network/**/*Test.java` migrated in W2 (excluding the new W3+ tests already on Assertions)
- **type:** tests
- **summary:** Mechanically convert each `Assert.*` call to `Assertions.*` (and `assumeTrue` already in place), class by class. No structural `@Test`/tag churn (done in W2). Keep each class independently green.
- **rationale:** ADR-0003 pass 2: assertion-library churn is split from structural churn and lands last. C5.
- **dependsOn:** W2-T07, W8-T05 (after all structural waves; nothing else depends on the shim)
- **risk:** low
- **verify:** `./gradlew test` green; Grep: no `com.loontail.network.testkit.Assert` import remains in `*Test.java`.

### W9-T02 — Retire `TestMain`/`Assert`/`SkipException` (after the platform run reproduces all 26)
- **area:** dead-code
- **files:** `src/test/java/com/loontail/network/agent/test/TestMain.java`, `src/test/java/com/loontail/network/testkit/{Assert,SkipException}.java`, `run-tests.ps1`
- **type:** dead-code
- **summary:** Delete `TestMain`, the `Assert` shim, and `SkipException` once `TestRegistryParityTest` (W2-T08) confirms the platform run reproduces all 26 names and W9-T01 removed the last `Assert` usage. Reduce `run-tests.ps1` to a thin `gradlew --offline test` wrapper (keep `TestEnv` for `assumeTrue` gating).
- **rationale:** ADR-0003 (retire-last); audit tool-testing#78/#79. Aggressive dead-code removal (C5).
- **dependsOn:** W9-T01, W2-T08
- **risk:** low
- **verify:** `./gradlew test` green; `run-tests.ps1` runs `gradlew --offline test`; Grep: no `TestMain`/`SkipException`/`Assert` shim remains.

### W9-T03 — Remove proven-dead code (`WorldModal` stop-hosting doc/keys; AgentEventListener threading doc; misc)
- **area:** dead-code
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ui/WorldModal.java`, `src/main/java/com/loontail/network/agent/AgentEventListener.java`, the orphaned `loontail.network.settings.stop_hosting(+.tip)` lang keys (en/ru), `README.md:89`, `src/main/java/com/loontail/network/agent/AgentLog.java`
- **type:** dead-code
- **summary:** Delete the `WorldModal` Javadoc clause describing an unrendered stop-hosting action + the orphaned lang keys + fix `README.md:89`; correct the `AgentEventListener`/`NetworkUi` threading-contract wording (refresh runs synchronously on the caller; safety comes from `NetworkData` volatiles, not a marshalling boundary); remove the decorative comment at `AgentLog.java:78`.
- **rationale:** audit mc-ui-modals#54, mc-ui-overlay#53, agent-i18n-log#29. C5 ("по красоте"), `LangParityTest` keeps en/ru in sync after key deletion.
- **dependsOn:** W7-T04
- **risk:** low
- **verify:** `./gradlew test` green incl. `LangParityTest`/`LangDuplicateKeyTest`; Grep: no `stop_hosting` key remains; no decorative comment at the cited line.

### W9-T04 — (OPTIONAL, YAGNI-gated) `MemberBinding` sealed hierarchy + default-less `resolveOne` switch
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/version/MemberBinding.java`, `src/main/java/com/loontail/network/agent/minecraft/MemberResolver.java`, `src/main/java/com/loontail/network/agent/minecraft/hooks/Hooks.java`, all profile fragments under `…/version/*Profile.java`
- **type:** refactor
- **summary:** ONLY IF a future unmapped field/library member actually needs it: replace the flat `MemberBinding` with a `sealed interface … permits ClassRef, MethodRef, FieldRef, CtorRef`; migrate the ~87 factory call sites + the default-less `resolveOne` switch + `Hooks` in ONE compile-checked step, behavior-equivalent (same resolved handles). Pinned by the contract net (W3) + `MappingsResolution`/`HookTargets` against a real cached `client.txt`.
- **rationale:** ADR-0022; critiques (major, both reviewers): DROP/defer the sealed migration — the real defect is already fixed cheaply in W4-T11; this 87-site rewrite of the in-game-verified resolution path is high-churn/high-risk for cosmetic type-tidiness, so it is last and conditional. NOTE the contract tests SKIP without a cached `client.txt`, so this must run on a runner WITH the 1.21.4 baseline.
- **dependsOn:** W4-T11, W3-T02, W3-T03
- **risk:** high
- **verify:** `./gradlew test` green; `MappingsResolutionTest`/`HookTargetsTest` green AGAINST a cached 1.21.4 `client.txt` (not skipped); adding a 5th `MemberBinding` variant fails compilation.

### W9-T05 — Optional MethodHandle hot-path migration in `DrawOps` (behind a micro-benchmark)
- **area:** refactor
- **files:** `src/main/java/com/loontail/network/agent/minecraft/ops/DrawOps.java`, `src/test/java/com/loontail/network/agent/minecraft/DrawOpsHandleTest.java` (new)
- **type:** refactor
- **summary:** Bind the per-frame `fill`/`drawString`/`fontWidth`/`blit` members to `MethodHandle`s once at resolve time and `invokeExact` (deliberately-cast `MethodType`) inside `DrawOps`; gate `AgentLog.debug` string-building with `isDebug()` on the render path; cache the pre-1.21.9 `getName`/`getId` as unmapped members so `worldPlayers` stops re-resolving per-player-per-frame. Optional, behind a property-gated nanoTime micro-benchmark (never in the jar).
- **rationale:** audit mc-bridge#38/#40/#41 — pure perf, behavior-equivalent; ADR-0019 defers it after `DrawOps` exists. `java.lang.invoke` is JDK (C1 safe).
- **dependsOn:** W6-T05
- **risk:** medium
- **verify:** `./gradlew test` green; `DrawOpsHandleTest` asserts the same MemberRef is invoked via the handle; the benchmark is skipped by `gradle test`.

### W9-T06 — Docs rewrite/archive sweep
- **area:** docs
- **files:** `docs/README.md`, `docs/architecture.md`, `docs/versioning-and-mappings.md`, `docs/testing-guide.md`, `docs/dead-code-inventory.md`, `docs/agent-architecture-audit.md`, `docs/audit-2026-06-02-claude.md`, `docs/claude-refactor-prompt-v2.md`, `docs/archive/` (new)
- **type:** docs
- **summary:** Move the five 2026-06-02 docs (`architecture.md`, `audit-2026-06-02-claude.md`, `agent-architecture-audit.md`, `dead-code-inventory.md`, `claude-refactor-prompt-v2.md`) to `docs/archive/`; rewrite `docs/README.md` so it stops claiming the top-level README is stale and points at README + code (and now this refactor set) as the source of truth; refresh `versioning-and-mappings.md`/`testing-guide.md` to mark the now-DONE items (G1-G4, the migrated suite, the loopback/contract tests) and the new JUnit-5 layout.
- **rationale:** audit tool-repo-docs#99-105. C5 (docs accurate, English).
- **dependsOn:** W9-T02
- **risk:** low
- **verify:** Grep: `docs/README.md` no longer says the README is stale; the five files live under `docs/archive/`; `docs/` describes the JUnit-5/Shadow/CI reality.

---

## Coverage / deferral ledger

Every audit finding worth doing maps to a task above; the few explicit deferrals:

- **`MemberBinding` sealed (ADR-0022 / mc-version)** → W9-T04, OPTIONAL/YAGNI-gated (the real defect is fixed in W4-T11). Per both adversarial reviewers.
- **`has()`-probes behind named profile predicates (mc-version refactor map)** → deferred (not scheduled): adds logic to the hot in-game-verified bridge path for marginal gain; the `has(MemberRef)` branching is already the sanctioned D-addprofile mechanism (D-addprofile keyed on `has`). Revisit only after W9-T04 if it lands.
- **`VersionProfiles` injectable-registry seam (mc-version map)** → deferred: the open `VersionProfile` + ordered registry is the correct shape (ADR-0021); a fake-registry overload is additive and only needed if a stateful profile appears.
- **`JoinService` typed `DirectConnectTarget` return** → folded into W6-T09 (the loopback `127.0.0.1:` contract moves into the join layer when `JoinState` is reworked).
- **`core-relay#6` (blocking write on shared executor) / `core-relay#7` (EOF half-close) / `core-signaling#10` (unclosed HttpClient) / `core-signaling#11` (backoff RMW)** → addressed opportunistically within W4-T03/T06/T08 where the file is already open; tracked as LOW/unverified, not separate tasks.
- **`agent-i18n-log#27` (locale source)** → documented `// why` within W5-T01 (Lang instance from `AgentSettings.lang`); a lazy in-game-language resolve via the bridge is explicitly out of scope.
- **`Notification` value-type (agent-runtime map)** → not scheduled: pure tidy with no audit finding; would land only after controllers have tests (W6) if desired.

## Manual-confirm watchlist (cannot be fully proven by unit tests)

These tasks ship behind a defineClass/seam net AND require an in-game render-confirm; a regression could ship green if the manual confirm is skipped:
- **W6-T04** (bridge-init relocation) — overlay draws once on top; host/join no longer wait on a re-checked frame.
- **W6-T05** (capability-adapter split) — overlay draws; era-branching paths intact.
- **W6-T06** (server-thread op/kick marshalling) — host-world op/kick still work.
- **W6-T02** (render-depth try/finally) — verifier-sensitive; `TransformerRenderDepthTest` is the gate, but confirm the overlay survives a mid-render throw.
