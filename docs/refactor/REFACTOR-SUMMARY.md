# Global Refactor — Summary

**Date:** 2026-06-05 → 2026-06-06
**Scope:** total refactor of `loontail-minecraft-network-agent` (audit → target architecture → execution under a green test gate).
**Result:** complete. 69 commits on `main` (`2f747e7` baseline → HEAD), local only (not pushed).

This refactor was driven by the audit ([`../audit-2026-06-05-agent.md`](../audit-2026-06-05-agent.md)) and the design set in this folder ([`ARCHITECTURE-TARGET.md`](./ARCHITECTURE-TARGET.md), [`ADRS.md`](./ADRS.md), [`BACKLOG.md`](./BACKLOG.md)). Every step ran under a green build + test gate, with one commit per task.

## Outcome at a glance

| | Before | After |
|---|---|---|
| Build | dual path (Gradle `jar` + hand-rolled `build-agent.ps1`), divergent, no CI | **Gradle 9.5 + Shadow** single source of truth; relocated, reproducible, **purity-gated** jar; GitHub Actions CI |
| Tests | 26 home-grown `static run()` via a custom `TestMain` runner; **zero** behavioural coverage of the risky code; Gradle ran none | **192 idiomatic JUnit 5 tests** (relay loopback, REST contract, ASM `defineClass` matrix, mappings integrity, bridge soft-degrade, controller/epoch races, UI layout, premain no-IO, security scan); `MinTestCountGate` floor |
| `MinecraftBridge` | 639-line reflective monolith | **372-line thin aggregator** + 7 single-`FeatureGroup` `ops/` capability adapters |
| Orchestration | `AgentClient` god-object + dead `LoontailNetwork` singleton + misnamed `MainThreadExecutor` | composition root + immutable `AgentRuntime`; `HostController`/`JoinController` + `HookBridge`; `Lifecycle` with two-phase shutdown |
| Dependency direction | `core` imported `agent.AgentLog` (inverted) | **`core` imports nothing from `agent`** (`core.diag.Log` port; enforced by `DependencyLawTest` + CI grep) |
| Docs | the `docs/` set actively misdirected readers (audit HIGH) | rewritten; the stale 2026-06-02 set archived under `docs/archive/` |

## Audit findings fixed

All seven **HIGH** findings are resolved:

1. **Mappings trust root** (mc-mappings#32/#33/#34/#67) — `MappingProvider` now SHA-1 + size verifies the downloaded `client.txt`, writes to a temp file + `ATOMIC_MOVE` (no poisoned cache), enforces HTTPS-only, and follows redirects. Split into `MappingProvider` (IO/integrity) + pure `MappingTable`.
2. **`premain` blocked the game window** (agent-runtime#19) — premain is now cache-only; a cold cache drops to a no-op UI this run and prefetches mappings on a background daemon. Pinned by `PremainNoIoTest`.
3. **Relay teardown race** (core-relay#5) — `volatile closed` + closed-path pump/socket close handles a teardown-during-handshake; relay sockets gained read timeouts.
4. **Presence host-world race** (core-session#12) — collapsed into one `AtomicReference<HostWorld>` with an epoch guard; a stale open callback after a close no-ops.
5. **Zero test coverage of the risky code** (tool-testing#80) — the relay pump, REST boundary, signaling codec, ASM transformer, mappings integrity, bridge soft-degrade, and the controllers are all now tested.
6/7. **Docs inversion** (tool-repo-docs#99/#100) — `docs/README.md`/`architecture.md` rewritten; the stale set archived.

Plus the medium/low fixes: REST trust boundary (null-DTO→`ApiException`, error sanitisation+cap, body byte-cap), signaling buffer reset on reconnect, one shared `HttpClient` + injected scheduler, idempotent `presence.start()`, `JoinState` epoch race, op/kick marshalled onto the server thread, `resolveField` mapped()-symmetry, `devMode` arg gap, `--uuid`/value-flag hardening, render-depth exception-pairing, dead-code removal, the TS launcher (validated args, mtime/semver jar pick, `AbortSignal.any`, smoke gate), `McVersion` calendar accessor + pre-release ordering, and a token-never-leaked source-scan gate.

## Target architecture (delivered)

Four logical modules in one Gradle source set, acyclic (enforced at test time):

- **`version`** — pure version-extensibility leaf (profiles, `MemberRef`→Mojmap bindings, `McVersion`). Add a Minecraft version = add a profile.
- **`net-core`** (`com.loontail.network.core`) — pure-JDK transport + domain: `NetworkApi` port, relay tunnel, signaling + `SignalEventCodec`, presence/join/session, `core.diag.Log` port. Zero Minecraft/asm/reflection, zero `agent` imports.
- **`mc-adapter`** (`…agent.minecraft`) — the Minecraft hexagon: ports `McClient`/`NetworkUi`/`Surface`; isolated ASM instrumentation (`ScreenTransformer`, `LoontailHooks` ABI, `HookDispatcher`); the reflective bridge as 7 `ops/` adapters; `MappingProvider`/`MappingTable`; the UI (`NetworkOverlay` controller + stateless `Widgets` + modal view-models).
- **`agent-runtime`** (`…agent`) — composition root (`premain`), immutable `AgentRuntime`, `Lifecycle`, `HostController`/`JoinController`, `HookBridge`, `AgentSettings`, `AgentLog`, `Lang`, `LaunchSession`.

Deleted: `LoontailNetwork`, `AgentClient`, `MainThreadExecutor`, `Mappings`, `AgentConfig`, `CustomSuiteBridge`, `TestMain`, `Assert`, `SkipException`.

## Build / test / run

```
# build the shipped agent jar (relocated, reproducible, purity-gated)
$env:JAVA_HOME='<JDK 21+>' ; ./gradlew shadowJar      # → build/libs/loontail-minecraft-network-agent-<ver>.jar

# tests
./gradlew --offline test                              # 192 JUnit 5 tests

# TS multi-client launcher
npm ci ; npm run lint ; npm run typecheck ; npm test
npm run launch -- --version 1.21.4 --clients 3
```

CI (`.github/workflows/ci.yml`) runs the JVM build+test on Windows + Ubuntu, a jar purity/parity + 0-byte-file gate, and the scripts lane.

## Manual-confirm watchlist (needs an in-game launch)

The offline suite proves the bytecode verifies, the reflective partition holds, and behaviour is equivalent — but it cannot exercise the live Minecraft render. Please confirm in-game (the agent jar is at `build/libs/…`, attach via `npm run launch`):

- **Overlay still draws** on the title/pause screen, and **survives a mid-render throw** (render-depth fix, W6-T02).
- **Bridge binds once** at the first screen render and the overlay draws on top (bridge-init relocation, W6-T04).
- **Era-branching intact** across versions (1.21.4 sync-skin/3D-pose/GameProfile-op; 1.21.6 2D-pose; 1.21.9 async-skin/event-input; 26.x identity) (capability split, W6-T05).
- **Host op/kick/cheats** take effect on a hosted LAN world — now applied on the server thread (1-frame lag) (W6-T06).
- **Host/join** auto-open-to-LAN, advertise, and join-via-relay on a LAN world (controllers + epoch fixes, W6-T07/T09).

## Deferred / optional (not done; low value)

- `gradle/libs.versions.toml` version catalog (cosmetic).
- Sealed `MemberBinding` hierarchy (YAGNI — the real `resolveField` defect was fixed in W4-T11).
- `MethodHandle` hot-path migration in `DrawOps` (perf, behind a benchmark).
- Modernise the `MinTestCountGate` `afterSuite` hook (deprecated for Gradle 10; works on 9.5).
