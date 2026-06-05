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
- Use `AgentLog` for agent logs. Core classes may use JDK `System.Logger`, but do not mix logging styles inside one module without reason.
- Comments should explain invariants, threading, mapping assumptions, or verifier constraints. Do not keep comments that describe old Fabric/mod behavior as current behavior.

## Resource and Localization Rules

- Language JSON files must have no duplicate keys.
- Every locale must contain the same key set as `en_us.json`.
- Placeholders must match between locales.
- UI code should call `Lang.t(...)`; do not inline user-facing text except fallback labels used before localization is available.
- Generated icon assets belong under `src/main/resources` only when they are shipped with the jar. Tool outputs must not land in the repo root.

## Test Strategy

The project currently uses a dependency-free test runner. Keep tests fast and offline by default.

### Test Types

- Unit tests:
  - pure helpers, parsers, config, DTO conversions, state transitions.
- Mapping/profile tests:
  - profile consistency, mapping parsing, binding resolution, hook target generation.
- Contract tests:
  - REST request/response shapes with a local fake HTTP server.
  - signaling event JSON dispatch with a fake listener.
- Integration tests:
  - relay socket/WebSocket pump with local loopback fakes.
  - optional Minecraft-client launch tests under `tests/`.
- Manual E2E:
  - multi-client launcher, service-backed join/host flows.

### Required Coverage Additions

Add focused tests for:

- `Mappings.load` result states:
  - local `client.txt` exists;
  - version JSON has `client_mappings`;
  - version JSON has no `client_mappings`;
  - missing version JSON;
  - failed download;
  - malformed mappings.
- `LaunchSession.read`:
  - ignores `--accessToken`, `--xuid`, `--clientId`;
  - normalizes dashed and undashed UUIDs;
  - handles missing identity;
  - handles game dirs with spaces once parser is fixed.
- `AgentArgs` and `AgentConfig`:
  - inline args do not overwrite explicit `-D` properties;
  - service URL validation;
  - boolean parsing.
- `NetworkConfig`:
  - `http -> ws`, `https -> wss`;
  - invalid scheme rejected or handled explicitly;
  - trailing slash stripping.
- `NetworkApiClient`:
  - auth header only when token exists;
  - expected method/path/body for each endpoint;
  - 2xx empty body for `Void`;
  - structured service error parsing;
  - invalid JSON response maps to `parse_error`.
- `SignalingClient`:
  - every event type dispatches to the expected callback;
  - unknown events are ignored/logged;
  - missing required fields do not crash the listener loop.
- `PresenceService`:
  - `start()` does not schedule duplicate heartbeats;
  - open/update/close world state transitions;
  - API failures do not leave impossible local state.
- `AgentClient` after controllers are extracted:
  - auto-open-to-LAN attempts once per world;
  - advertisement opens and closes with LAN state;
  - pending guest connect waits until not in-world;
  - joined-world state clears only after the guest entered and then left.
- `Lang` resources:
  - no duplicate keys;
  - locale key sets match;
  - placeholders match.
- `ScreenTransformer`:
  - synthetic ASM class smoke test proves expected `INVOKESTATIC` hooks are inserted.

### Test Runner Rules

- Every new test class must expose a static `run()` method and be registered in `TestMain`.
- Tests that require real local Minecraft mappings should `SKIP`, not fail, when the mapping file is absent.
- Tests that use generated/fake mappings should never hit the network.
- Do not share writable output dirs between scripts that may run in parallel.
- Scripts should use `JAVA_HOME` or `java`/`javac` from `PATH`; hard-coded local JDK paths may be fallback only.
- Local E2E state belongs under `tests/clients/` and must stay ignored.

## Build and Verification Lanes

- Local fast:
  - `powershell -ExecutionPolicy Bypass -File .\run-tests.ps1`
- Version compatibility:
  - `powershell -ExecutionPolicy Bypass -File .\verify-versions.ps1`
- Agent jar:
  - `powershell -ExecutionPolicy Bypass -File .\build-agent.ps1`
- Gradle:
  - Add/use a Gradle wrapper before making `gradle build` the documented primary path.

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

