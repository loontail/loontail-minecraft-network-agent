# Code and Test Guidelines

These guidelines are for `loontail-minecraft-network-agent`.

## Architecture Rules

- Keep `com.loontail.network.core` loader-agnostic. It must not import Minecraft, Fabric, Forge, NeoForge, ASM, or agent UI classes.
- Keep Minecraft-version differences behind `com.loontail.network.agent.minecraft.version`.
- Never hard-code obfuscated names. Runtime names must come from a mapping source or identity-runtime proof.
- Do not add a `MemberRef` unless a production bridge/hook path uses it.
- Do not add a `FeatureGroup` unless a `Capability`, hook path, or documented internal feature needs it.
- `CORE` bindings must be minimal. Anything optional must live in its own feature group.
- Safe mode is mandatory: mapping, binding, and instrumentation failures must disable only the affected feature or UI, never crash Minecraft.
- Keep production files under 500 lines. If a class grows past that, split by responsibility before adding more behavior.
- Do not move network I/O onto the Minecraft render/client thread.
- Long-running operations need cleanup paths. Use `try/finally` for timers, sockets, pumps, subscriptions, and maps of active operations.
- Do not log tokens, access tokens, session tokens, relay tickets, or full URLs containing token query parameters.

## Version Support Rules

When adding a Minecraft version:

1. Check the Mojang Piston manifest for the release metadata.
2. Determine mapping kind:
   - `client_mappings` present: obfuscated runtime, use ProGuard `client.txt`.
   - `client_mappings` absent: possible identity/Mojmap-named runtime, but verify with metadata or runtime class names.
   - metadata missing: unsupported/missing metadata, not identity.
3. Select the narrowest matching profile.
4. If signatures drift, add a narrow profile or profile fragment instead of widening a broad catch-all.
5. Run offline tests and cross-version verifier.
6. Update the support matrix/documentation with actual feature/hook results.

Do not commit complete unmodified Mojang mappings unless licensing has been approved. Prefer generated cache plus committed verification metadata.

## Java Style

- Use Java 21 language level only.
- Prefer small final classes and records for immutable data.
- Use explicit names for thread executors. Avoid calling a background executor `mainThread`.
- Keep constructors cheap. Network clients may create threads only when started.
- Validate input at system boundaries: agent args, launch command data, service URLs, signaling JSON, API responses, and mapping metadata.
- Catch broad `Throwable` only at Minecraft/agent safety boundaries where crashing the game is worse than disabling the feature. Use narrower exceptions in core logic.
- Use `AgentLog` for agent logs. Core classes log through the core-owned `com.loontail.network.core.diag.Log` port (injected at the composition root; `AgentLog` is the production adapter) — core must not import `agent.AgentLog` or use JDK `System.Logger`.
- Comments should explain invariants, threading, mapping assumptions, or verifier constraints. Do not keep comments that describe old Fabric/mod behavior as current behavior.

## Resource and Localization Rules

- Language JSON files must have no duplicate keys.
- Every locale must contain the same key set as `en_us.json`.
- Placeholders must match between locales.
- UI code should call `Lang.t(...)`; do not inline user-facing text except fallback labels used before localization is available.
- Generated icon assets belong under `src/main/resources` only when they are shipped with the jar. Tool outputs must not land in the repo root.

## Test Strategy

Tests run under JUnit 5 (Jupiter) on the Gradle `test` source set (`useJUnitPlatform()`), test/build
scope only — never in the shipped jar (enforced by `JarPurityGate`/`ManifestPurityTest`). Keep tests
fast and offline by default. See [`testing-guide.md`](./testing-guide.md) for the layout, tags, seams,
and how to add a test.

### Test Types

- Unit tests (no tag): pure helpers, parsers, config, DTO conversions, state transitions; UI
  layout/hit-test/draw-order against a `FakeSurface`.
- Mapping/profile tests: profile consistency, `MappingTable` parsing (no IO), binding resolution, hook
  target generation.
- Contract tests (`@Tag("contract")`): REST shapes against a local `HttpServer`; signaling event JSON
  dispatch; the real-`client.txt` resolution baselines (which `Assumptions.assumeTrue(...)` skip when
  absent).
- Integration tests (`@Tag("integration")`): relay socket/WebSocket pump over loopback; the ASM
  transformer `defineClass`-verified for every hook kind; the mappings-integrity provider against an
  `HttpServer`.
- Structural gates: `DependencyLawTest`, `NoVersionLiteralLeakTest`, `PremainNoIoTest`,
  `SecuritySourceScanTest`, `JarPurityGate`, `ManifestPurityTest`.
- Manual E2E: the multi-client launcher (`scripts/`), service-backed join/host flows.

### Test Conventions

- Methods are `@Test` / `@ParameterizedTest` + `@MethodSource`; assertions via
  `org.junit.jupiter.api.Assertions`. Do not add to the legacy `TestMain` registry — it is being
  retired (a `CustomSuiteBridge` adapts its remaining cases onto the platform during the tail).
- Any `assumeTrue` for a missing external resource goes **inside the `@Test` body**, never in
  `@BeforeAll`/`@BeforeEach` (a failed setup assumption reports green with zero tests).
- Tests that use generated/fake mappings must never hit the network; only real-`client.txt` baselines
  may, and they skip (not fail) when the baseline is absent.
- Any test mutating process-global state (`System` properties, default `Locale`, `sun.java.command`)
  must save and restore it (one shared JVM); prefer injecting an in-memory fake over poking the global.
- The `MinTestCountGate` floor in `build.gradle` should be raised in step with the suite when a future
  discovery regression could otherwise silently run too few tests.
- Local E2E state belongs under `tests/clients/` and must stay gitignored.

## Build and Verification Lanes

- Tests (canonical): `npm run test:gradle` (forwards to `gradlew --offline test`).
- Agent jar (canonical): `npm run build:gradle` (`gradlew shadowJar`); `npm run build:agent` is a demoted
  offline fallback that does not relocate and must not be the shipped artifact.
- Version compatibility: `npm run verify:versions` (and `npm run verify:nextgen` for the 26.x jar check).
- CI: PR-gated GitHub Actions — `gradlew build test` on Windows + Ubuntu, the jar-purity/parity gate,
  and the TypeScript scripts lane (`biome check ./scripts`, `tsc --noEmit`, `node:test`).

## Pull Request Checklist

- No production class above 500 lines unless the PR only documents the existing violation.
- No new obfuscated literal names.
- No new required `CORE` binding unless the UI cannot run without it.
- No orphan `FeatureGroup`.
- No duplicate localization keys.
- No token or ticket in logs.
- Offline tests pass.
- Version verifier updated or explicitly skipped with a reason.
- README/docs updated when behavior, version support, build, or testing changes.

