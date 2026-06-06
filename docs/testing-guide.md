# Testing Guide

How the test suite is laid out today and how to add a test. The full testing-architecture rationale
(seams, tags, the ASM bytecode-verification net, the structural gates) is in
[`refactor/ARCHITECTURE-TARGET.md`](./refactor/ARCHITECTURE-TARGET.md) §6.

## The runner: JUnit 5 on Gradle

Tests run under **JUnit 5 (Jupiter) on the JUnit Platform**, on a Gradle `test` source set with
`useJUnitPlatform()`. JUnit, the platform launcher, and everything else test-scoped are **test/build
scope only** — they never enter the shipped agent jar (the runtime classpath stays vendored gson + asm,
relocated). `JarPurityGate` and `ManifestPurityTest` red the build if a test dependency leaks into the
jar.

```
.\gradlew.bat --offline test   # Windows
./gradlew --offline test       # Linux / macOS
```

`test` depends on `shadowJar`, so the purity/parity gates run against the freshly built jar.
`run-tests.ps1` is an offline fallback that runs the same suite; `verify-versions.ps1` produces the
out-of-band cross-version capability report (`VersionVerify`) and is not part of the PR gate.

A `MinTestCountGate` (an `afterSuite` listener in `build.gradle`) fails the build if the number of
executed tests drops below a floor — turning a silent discovery/classpath regression that runs ~no
tests into a red build. It counts executed tests (dynamic tests included) and asserts zero failures
separately, so a legitimate contract-skip (cached `client.txt` absent) never reds the build.

## Tags and lanes

```
src/test/java/com/loontail/network/…
  (no tag)             pure, offline, no Minecraft, no IO, no mappings — the fast default lane
  @Tag("integration")  socket loopback / bytecode defineClass / a real cached client.txt
  @Tag("contract")     needs a real client.txt → Assumptions.assumeTrue(...) skips when absent
```

`test` runs everything. **Skips, not failures:** every external-resource dependency calls
`Assumptions.assumeTrue(TestEnv.gameDir() != null, …)` **inside the `@Test` body** — never in
`@BeforeAll`/`@BeforeEach`, because a failed assumption in Gradle setup reports the build green with
zero tests (the silent-void hazard). Multi-profile/matrix tests use `@ParameterizedTest` +
`@MethodSource` so each version/case is a named, independently reported result.

> A legacy `CustomSuiteBridge` still adapts the original hand-registered `TestMain` cases into the
> platform run during the migration tail; it is retired once the platform run reproduces all of them
> by name. New tests are written directly as JUnit 5 classes — do not add to `TestMain`.

## Seams that make the hard parts testable

| Production unit | Seam | Test |
| --- | --- | --- |
| `NetworkApiClient` | `NetworkApi` interface + `HttpServer` on `127.0.0.1:0` | `NetworkApiContractTest` (2xx decode, empty-body→`ApiException`, capped error, byte-cap, header-only auth) |
| `SocketWebSocketPump` | two loopback sockets + a fake `WebSocket` | `SocketWebSocketPumpRoundTripTest` (byte-exact both ways, `Authorization: Bearer`, idempotent close, teardown-during-handshake) |
| `MinecraftBridge`/adapters | `MinecraftBindings.of(Map,EnumSet)` + a prebuilt-bindings bridge seam | `BridgeSoftDegradeTest`, `BridgeCoreFailDisablesUiTest`, `BridgeGroupSubsetTest`, `BridgeInitCaptureTest` — without the game |
| `HostController`/`JoinController` | injected `McClient`/ports/`Clock`/`Executor` | `HostControllerAdvertiseTest`, `JoinControllerTest`, `JoinStateEpochTest` (grace timeout via a fake `Clock`) |
| `NetworkOverlay`/modals | the `Surface` interface (`FakeSurface`) + prepared view-models | `CanvasLayoutTest`, `WidgetsTest`, `ModalRowsTest`, `EllipsizeTest`, `NetworkDataTest` |
| `MappingTable`/`MappingProvider` | the split (pure table vs IO provider) | `MappingsParseTest` (no IO), `MappingsIntegrityTest` (`HttpServer`: SHA-1 mismatch → safe-mode, HTTPS-only, redirect) |
| `SignalingClient` | `SignalEventCodec` extracted from `onText` | `SignalEventCodecTest`, `SignalingFramingTest` (frame cap + partial-frame-on-reconnect) |
| `LaunchSession` | static over `sun.java.command` (saved/restored in-body) | `LaunchSessionSecurityTest`, `LaunchSessionParseTest` |

## The ASM transformer is bytecode-verified for every hook kind

This is the highest-verifier-risk code and gets the strongest net:

- `TransformerHookKindTest` — a `@ParameterizedTest` over every `HookKind` × descriptor shape
  (primitive args and the 1.21.9+ `(Ljava/lang/Object;…)` event record). Each case synthesizes a target,
  runs `transform()`, asserts the `INVOKESTATIC LoontailHooks.*`, runs `CheckClassAdapter.verify`,
  then `defineClass`-loads and invokes it so the JVM verifier actually runs on the injected
  `F_SAME`/`IRETURN` guard — driving both the consume and fall-through branches.
- `TransformerContractTest` — asserts the `ClassWriter` uses `COMPUTE_MAXS` (fails if flipped to
  `COMPUTE_FRAMES`); `transform()` returns `null` (not throw) for a non-target and a corrupt buffer.
- `TransformerRenderDepthTest` — the enter/exit pairing is exception-paired: a synth target whose render
  body throws still runs `onRenderExit`, so a mid-render throw cannot permanently disable the overlay.
- `HookTargetsTest` — `@Tag("contract")`: render hooks on both `Screen` and `TitleScreen`, the 26.x
  `extractRenderState` rename still pairs; skips cleanly without a cached `client.txt`.

## Structural / invariant gates (executable, not prose)

- `JarPurityGate` — the jar holds zero JUnit/opentest4j/apiguardian entries; gson/asm appear ONLY under
  the relocated `…shaded.*` prefixes; top-level roots are exactly `com/loontail` + `META-INF`.
- `ManifestPurityTest` — `Premain-Class` set; `Can-Redefine/Retransform-Classes=false`; no
  `Agent-Class`/`agentmain`.
- `DependencyLawTest` — `net-core` imports nothing from `agent`; the UI depends on `McClient`, not the
  concrete `MinecraftBridge`; the UI does not reach up into the orchestrator static.
- `NoVersionLiteralLeakTest` — no concrete Minecraft version literal / era branch outside the `version`
  package (era branching is a `has(MemberRef)` check).
- `PremainNoIoTest` — premain does no socket/file/Minecraft access on a cold mappings cache.
- `SecuritySourceScanTest` — no `accessToken`/`xuid`/`clientId` read/logged/sent; `LaunchSession`
  populates only the five whitelisted fields; `devMode=false` ⇒ online-mode.

## How to add a test (checklist)

1. Create `src/test/java/.../<Pkg>/<Name>Test.java` next to the package it covers; methods are
   `@Test` (or `@ParameterizedTest` + `@MethodSource`), assertions via
   `org.junit.jupiter.api.Assertions`.
2. Keep it **offline and fast** by default (no tag). For HTTP, stand up a
   `com.sun.net.httpserver.HttpServer` bound to `127.0.0.1:0` — never a real service. For mappings, use
   synthetic in-memory fixtures (`MappingsParseTest` pattern); only the baseline resolution tests touch
   a real `client.txt`, and they must `Assumptions.assumeTrue(...)` (skip), not fail, when it is absent.
3. Tag socket-loopback / `defineClass` / real-`client.txt` work `@Tag("integration")` or
   `@Tag("contract")` as appropriate, and put any `assumeTrue` **inside the test body**.
4. Any test that mutates **process-global state** (`System` properties, default `Locale`,
   `sun.java.command`) MUST save and restore it (all tests share one JVM); prefer injecting an
   in-memory fake (`FakeSurface`, a recording `NetworkApi`/`McClient`, a fixed `Clock`) over poking the
   global.
5. Run `gradlew --offline test`. If you added a class, the `MinTestCountGate` floor in `build.gradle`
   should be raised in step with the suite if a future regression could otherwise hide.
