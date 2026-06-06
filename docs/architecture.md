# Architecture Overview

This describes the **implemented** architecture of `loontail-minecraft-network-agent` as it stands
today. The full, decision-by-decision reference is
[`refactor/ARCHITECTURE-TARGET.md`](./refactor/ARCHITECTURE-TARGET.md) (the shape the global refactor
was executed against and which the current code realises); each decision is recorded in
[`refactor/ADRS.md`](./refactor/ADRS.md). This file is the short orientation; that one is the
authority.

The agent is a Java 21 `-javaagent` that overlays a friends/presence/join-via-relay network UI onto
vanilla Minecraft, plus a pure-JDK networking core. It never replaces a Minecraft method, adds no
native widgets, and cannot crash the game — every transform and injected hook is isolated in
`catch(Throwable)`, and any binding/mapping/instrumentation failure disables only the affected feature
(or the whole UI, falling back to a logging-only `NoopNetworkUi`).

## Four logical modules (one Gradle source set, package-by-feature)

There is no multi-project split. The "modules" are logical layers expressed as Java packages, and the
dependency direction between them is enforced by `DependencyLawTest` (a reflective package scan) plus a
CI grep — not by build boundaries.

```
agent-runtime   com.loontail.network.agent
                composition root + premain + lifecycle + config/log/i18n + controllers
                  LoontailNetworkAgent (premain), AgentRuntime, Lifecycle,
                  HostController, JoinController, AgentEventListener,
                  AgentSettings, AgentLog, Lang, LaunchSession
        │ depends ↓                                  │ depends ↓
mc-adapter  …agent.minecraft (+ .ui)        net-core  com.loontail.network.core
  the Minecraft-facing hexagon                pure-JDK transport + domain
    ports: McClient, NetworkUi, Surface         port: NetworkApi
    instrumentation: ScreenTransformer,         NetworkApiClient (HTTP impl)
      LoontailHooks (ABI), HookDispatcher        RelayManager / GuestRelay / HostRelay /
    reflection core: MinecraftBridge              SocketWebSocketPump
      (+ capability adapters under ops/),        SignalingClient + SignalEventCodec
      MemberResolver, MinecraftBindings,         PresenceService / JoinService /
      MappingProvider + MappingTable              NetworkSessionManager
    UI: NetworkOverlay, Widgets, modals,         value model: Dtos, NetworkStatus,
      Canvas (Surface impl), Theme                 NetworkConfig
    version (pure leaf): VersionProfile(s),      diagnostics port: Log
      McVersion, MemberRef, FeatureGroup,
      Capability, MemberBinding, HookKind
        └──────────────┬─────────────────────────────┘
                       ▼
        vendored, relocated in the jar:
          com.loontail.network.agent.shaded.gson  (JSON)
          com.loontail.network.agent.shaded.asm   (bytecode)

ts-harness  scripts/  — a separate hexagon (Biome-only); contract with the agent is
                        the built jar path + JVM args + the Premain-Class manifest attribute.
```

### The dependency law (acyclic, enforced)

| Module | May depend on |
| --- | --- |
| `version` (pure leaf) | nothing in the project (JDK `java.util`/`regex` only) |
| `net-core` | JDK + vendored gson only — **no `agent` imports**, version-agnostic, loader-agnostic |
| `mc-adapter` | `version`, `net-core` (its `NetworkApi` port + value model), vendored asm/gson |
| `agent-runtime` | `mc-adapter` (ports `McClient`/`NetworkUi`), `net-core`, `version` |
| `ts-harness` | the built jar on disk (path + manifest) — no Java source coupling |

Key direction facts the law fixes (all now true in source):

- **`net-core` imports nothing from `agent`.** It logs through a core-owned `Log` port; `AgentLog`
  implements it in `agent-runtime` and is injected at the root. (`DependencyLawTest.coreImportsNothingFromAgent`.)
- **The UI depends on ports, not the concrete bridge.** `NetworkOverlay`/modals draw against the
  `Surface` interface and reach Minecraft via the `McClient` port; `MinecraftBridge` is the sole impl
  behind both. (`DependencyLawTest.uiDependsOnMcClientPortNotConcreteBridge`.)
- **Instrumentation is isolated.** `ScreenTransformer` depends only on vendored asm + the `version`
  enums/records. `LoontailHooks` is the one sanctioned static `INVOKESTATIC` ABI surface (injected
  bytecode cannot be handed a reference); it delegates to an instance `HookDispatcher`.

## Ports and adapters

- **`McClient`** (driven port) — the typed reflective facade the UI/controllers call. `MinecraftBridge`
  is the sole impl, decomposed into per-`FeatureGroup` capability adapters under `…minecraft/ops/`
  (`DrawOps`, `AvatarOps`, `HostOps`, `JoinOps`, …) behind the same facade. Tests inject an in-memory
  fake instead of touching obfuscated classes.
- **`NetworkUi`** (driving port) — the network→UI surface (`onConnected`/`refresh`/`toast`/…).
  `NetworkOverlay` is the in-game impl; `NoopNetworkUi` the headless fallback. `refresh()` runs
  synchronously on the caller; thread-safety comes from `NetworkData`'s volatile fields and concurrent
  sets, not a marshalling boundary.
- **`Surface`** (UI-internal port) — a narrow draw interface (`rect`/`text`/`ellipsize`/`textWidth`/…).
  `Canvas` implements it over `McClient`; a `FakeSurface` lets layout/hit-test/draw-order run offline.
- **`NetworkApi`** (driven port) — the REST surface presence/join/UI use. `NetworkApiClient` is the
  sole `HttpClient`-backed impl, with the trust-boundary hardening (null-DTO → `ApiException`,
  capped/control-stripped error text, byte-capped body) and header-only `Authorization: Bearer`.
- **`Log`** (diagnostics port) — the core-owned logging interface; `AgentLog` is the production adapter.

## Composition root

`LoontailNetworkAgent.premain` is the only place that constructs cross-layer collaborators. It parses
args, registers the `ScreenTransformer` (cache-only mappings — no IO on the premain thread), spawns the
`loontail-agent-init` daemon and returns. The daemon builds the object graph — one shared `HttpClient`,
one `loontail-scheduler`, one `loontail-core` background executor, the session/api/presence/relay/
signaling, and the `HostController`/`JoinController`/`Lifecycle` — and hands everything down by
constructor. `AgentRuntime` is the immutable record that carries the wired graph; the single sanctioned
static (`HookBridge`/the tick-callback surface) exists only because injected bytecode cannot receive a
reference. There is no DI framework — wiring is plain constructor calls in one root.

## Mappings (the trust root)

`MappingProvider` (acquisition/IO) is split from `MappingTable` (pure Mojmap→obf lookup), so the table
is unit-testable without IO and the integrity controls live in one place: SHA-1 (+ size) verification
against the Mojang manifest, atomic temp-file→rename write, HTTPS-only, `followRedirects(NORMAL)`, and
delete-and-safe-mode on mismatch. Both `MemberResolver` and the hook target builder depend only on the
pure `MappingTable`. Calendar (26.x) versions use an identity-runtime path that bypasses download
untouched. See [`versioning-and-mappings.md`](./versioning-and-mappings.md).

## Build, test, CI

- **Build:** the Gradle Shadow plugin produces the single, relocated, reproducible agent jar
  (`npm run build:gradle`); `npm run build:agent` is a demoted offline fallback. A committed entry-list golden
  + CI parity gate keep the two builders in lockstep.
- **Test:** JUnit 5 (Jupiter) on a Gradle `test` source set, `useJUnitPlatform()`, test/build scope
  only — enforced out of the jar by `JarPurityGate`/`ManifestPurityTest`. A `MinTestCountGate`
  (`afterSuite`) reds the build if discovery silently runs too few tests.
- **CI:** PR-gated GitHub Actions — JVM `gradlew build test` on Windows + Ubuntu, jar-purity/parity,
  and the TypeScript scripts lane (`biome check`, `tsc --noEmit`, `node:test`).

See [`testing-guide.md`](./testing-guide.md) for the test layout and seams, and
[`refactor/ARCHITECTURE-TARGET.md`](./refactor/ARCHITECTURE-TARGET.md) §§5–7 for the full lifecycle,
threading model, and build/CI design.
