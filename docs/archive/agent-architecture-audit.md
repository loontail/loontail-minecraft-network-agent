# Loontail Minecraft Network Agent Architecture Audit

Date: 2026-06-02

Scope: full repository audit of `loontail-minecraft-network-agent` with no production-code changes. The output is intended to guide a later Claude refactor/cleanup pass.

## Verification Baseline

Commands run from the project root:

- `powershell -ExecutionPolicy Bypass -File .\run-tests.ps1`
  - Result: `8 passed, 0 failed, 0 skipped`
  - Baseline mappings: `E:\workspace\elixir\.minecraft\fabric-1.21.4-0.19.2-host`
  - Noted output: `HOVER` has 1 unresolved binding on `1.21.4`.
- `powershell -ExecutionPolicy Bypass -File .\verify-versions.ps1`
  - Result: `CORE OK` for `1.21.4` through `1.21.11` and `26.1` through `26.1.2`.
  - Degradations:
    - `HOVER`: unresolved `MINECRAFT_GET_MOUSE_HANDLER` on `1.21.4+`.
    - `TEXTURE_ICONS`: degraded from `1.21.6+`, worse in `1.21.11`.
    - `AVATARS`, `INTEGRATED_SERVER` operator methods, and input hooks degrade from `1.21.9+`.
  - Calendar versions `26.1+` were reported as identity mappings because no `client_mappings` were present.
- `powershell -ExecutionPolicy Bypass -File .\build-agent.ps1`
  - Result: jar built at `build\libs\loontail-minecraft-network-agent-0.3.0.jar`
  - Warning: `ApiException` extends `RuntimeException` without `serialVersionUID`.
- `gradle build`
  - Could not run: `gradle` is not installed and there is no Gradle wrapper in this project.

External version facts checked against Mojang Piston metadata:

- Manifest URL: https://piston-meta.mojang.com/mc/game/version_manifest_v2.json
- On 2026-06-02, latest release in manifest was `26.1.2`; latest snapshot was `26.2-pre-3`.
- Releases `1.21.4` through `1.21.11` expose `client_mappings`.
- Releases `26.1`, `26.1.1`, and `26.1.2` expose only `client` and `server` downloads, not `client_mappings`.
- Official Mojang mappings have redistribution constraints; do not commit complete unmodified `client.txt` files unless licensing has been explicitly approved. A safer default is to download/cache them for dev/CI and commit only derived minimal data or verification metadata.

## Current Architecture

The project is a self-contained Java agent for vanilla Minecraft.

- `com.loontail.network.core`
  - Loader-agnostic network/business logic.
  - Owns REST API, DTOs, session token, presence, join flow, notifications, signaling interfaces, and relay tunneling.
  - Has no direct Minecraft imports, which is the right architectural boundary.
- `com.loontail.network.agent`
  - Java agent entrypoint, JVM-arg config, launch-session parsing, bootstrap orchestration, signaling listener, and Minecraft tick-driven hosting/joining.
- `com.loontail.network.agent.minecraft`
  - Mapping loading/parsing, profile binding resolution, and the reflective Minecraft facade.
- `com.loontail.network.agent.minecraft.version`
  - Stable `MemberRef` keys, `VersionProfile`, `ModernProfile`, feature groups, capabilities, hook specs, and version parsing.
- `com.loontail.network.agent.minecraft.hooks`
  - ASM transformer and stable injected hook methods.
- `com.loontail.network.agent.minecraft.ui`
  - Immediate-mode in-game overlay, modal views, drawing canvas, row rendering, icons, toasts, theme, and UI text helpers.

The strongest existing design decision is the stable `MemberRef`/`VersionProfile` seam. Minecraft version drift is mostly isolated away from the core network and UI flow.

## Main Findings

### 1. Mapping loading conflates missing metadata with identity runtime

`Mappings.load(Path gameDir, String version, Set<String> keepMembersFor)` returns `Mappings.identity()` whenever `resolveMappingsFile(...)` returns `null`. That `null` currently means multiple different things:

- no `gameDir`;
- no local version JSON;
- no local `client.txt`;
- failed metadata lookup;
- version JSON exists but has no `client_mappings`.

Only the final case should imply an identity/Mojmap-named runtime. For an obfuscated version with missing local metadata, identity mappings are wrong and can silently produce unusable hook targets.

Recommended refactor:

- Introduce a `MappingSource` or `MappingLoader` that returns a typed result:
  - `OBFUSCATED_MAPPINGS(Path clientTxt)`
  - `IDENTITY_RUNTIME`
  - `MISSING_METADATA`
  - `DOWNLOAD_FAILED`
  - `PARSE_FAILED`
- Treat `MISSING_METADATA`, `DOWNLOAD_FAILED`, and `PARSE_FAILED` as safe-mode UI disable, not identity.
- Add tests proving `1.21.4` without `client.txt`/version JSON does not become identity.
- Store source metadata and hash in logs so version-verification output explains why a version is identity.

### 2. Version support is claimed more broadly than it is verified

`ModernProfile.supports(...)` claims every `1.20.2+` release and every unrecognized/snapshot version because `McVersion` treats non-plain release IDs as "newest". This is safe only because runtime binding can degrade, but it mixes three meanings:

- "verified";
- "likely compatible";
- "try and safe-mode if wrong".

Recommended refactor:

- Add an explicit support matrix generated from Mojang manifest:
  - version id;
  - release time;
  - mapping kind (`client_mappings` vs identity);
  - selected profile id;
  - resolved `FeatureGroup` status;
  - resolved `HookKind` status;
  - verification timestamp.
- Keep profile selection conservative:
  - exact/narrow profiles own known drift windows;
  - open-ended fallback is allowed only after verifier records the latest release.
- Treat snapshots/pre-releases as experimental unless explicitly verified.

### 3. `ModernProfile` is a monolithic binding table

`ModernProfile.java` is 281 lines and owns all class names, member bindings, and hook specs for a wide version family. The profile is readable today, but every new release makes the file more likely to become a fragile table of exceptions.

Recommended refactor:

- Split profile data by capability group or by version-family fragments.
- Keep one public profile per supported window, but compose its bindings from small tables:
  - `CoreBindings`;
  - `WorldHostingBindings`;
  - `DirectConnectBindings`;
  - `TextureIconBindings`;
  - `AvatarBindings`;
  - `HookBindings`.
- Add drift-specific profile windows for `1.21.6-1.21.8`, `1.21.9-1.21.11`, and identity calendar releases if needed.

### 4. Dead binding surface increases version fragility

The current immediate-mode overlay no longer uses several reflection helpers from the old native-widget approach:

- `MinecraftBridge.addWidget`
- `MinecraftBridge.removeWidget`
- `MinecraftBridge.setActive`
- `MinecraftBridge.button`
- `MinecraftBridge.editBox`
- `MinecraftBridge.editValue`
- `MinecraftBridge.setEditValue`
- `MinecraftBridge.removeButtonsByKey`

Related likely-dead `MemberRef`/binding groups include native `Button`, `EditBox`, `SCREEN_ADD_WIDGET`, `SCREEN_REMOVE_WIDGET`, `WIDGET_ACTIVE`, `SCREEN_CHILDREN`, `I18N_GET`, `WIDGET_GET_MESSAGE`, `COMPONENT_GET_STRING`, and `BUTTON_REMOVAL`.

The `HOVER` group is also an orphan:

- no `Capability` maps to `FeatureGroup.HOVER`;
- `MinecraftBridge.hoverAvailable()` and `cursor(...)` are not called by the overlay;
- verifier reports one unresolved `HOVER` binding even on `1.21.4`.

Recommended cleanup:

- Delete dead bridge methods only after `rg` confirms no external use.
- Delete their `MemberRef`s and `ModernProfile` bindings in the same change.
- Update `ProfileConsistencyTest` so every binding is reachable from either a bridge method, a hook, or a documented capability.
- Add a test that no `FeatureGroup` is orphaned unless explicitly marked internal.

### 5. Two production files exceed the local 500-line rule

- `MinecraftBridge.java`: 606 lines.
- `NetworkOverlay.java`: 580 lines.

Recommended refactor:

- Keep `MinecraftBridge` as a stable facade, but delegate implementation to capability adapters:
  - `MinecraftDrawing`
  - `MinecraftTextures`
  - `MinecraftToasts`
  - `MinecraftAvatars`
  - `MinecraftWorldHost`
  - `MinecraftDirectConnect`
- Split `NetworkOverlay` into:
  - overlay state/input controller;
  - entry bar renderer;
  - modal shell renderer;
  - modal state/search controller;
  - world-management controller.

### 6. README and comments drift from current code

Examples:

- README still references `InGameNetworkUi`, `PanelRenderer`, `UiPalette`, `FriendsView`, `ActivityView`, and `ManageView`.
- Current code uses `NetworkOverlay`, `Canvas`, `Theme`, `FriendsModal`, `ActivityModal`, and `WorldModal`.
- `tests/README.md` says to manually Open to LAN, but `AgentClient` now auto-opens to LAN when enabled.
- `LoontailNetwork` and `MainThreadExecutor` comments still reference Fabric naming.
- `gradle.properties` says Gson is resolved from local Gradle cache, while `build.gradle` actually uses vendored jars from `libs/`.

Recommended cleanup:

- Update docs/comments in the same PR as structural refactors.
- Make README version-support wording match the new support matrix.

### 7. Build and test scripts are local-machine fragile

Problems:

- `run-tests.ps1`, `verify-versions.ps1`, and `build-agent.ps1` hard-code `C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot`.
- `gradle build` is documented but not runnable in this environment because no Gradle wrapper exists and `gradle` is not installed.
- `run-tests.ps1` and `verify-versions.ps1` share `build\test-classes`; running them in parallel causes deletion/access conflicts.
- `verify-versions.ps1` stores large downloaded mappings under ignored `build\verify`, which is fine for cache, but not a reproducible source of truth.

Recommended refactor:

- Add a Gradle wrapper or document a single supported local build path.
- Teach scripts to use `JAVA_HOME` or `java`/`javac` from `PATH`, with the hard-coded local path only as a fallback.
- Use script-specific output dirs: `build\test-classes-offline` and `build\test-classes-version-verify`.
- Move scripts to `scripts/` in a later cleanup if repo conventions require no root scripts.

### 8. Input validation is uneven at system boundaries

Examples:

- `LaunchSession.read()` tokenizes `sun.java.command` by whitespace. This can misread `--gameDir` if the path contains spaces.
- `NetworkConfig` accepts non-URI service URLs and derives WebSocket URLs by string prefix.
- `SignalingClient.dispatch(...)` assumes some fields exist, for example `worldPolicyChanged` reads `invitePolicy` directly.
- `NetworkApiClient` builds paths from base URL + path strings without validating base URI once.

Recommended refactor:

- Validate service URL once in `NetworkConfig`.
- Create a small `LaunchArguments` parser that handles quoted values or read safer launch properties if available.
- Make signaling event parsing tolerant: missing/invalid fields should log and drop the event, not throw through the whole dispatch.
- Add boundary tests for malformed input.

### 9. Security and operational note: tokens in WebSocket query strings

`SignalingClient`, `HostRelay`, and `GuestRelay` pass tokens in WebSocket query strings. The agent itself does not log tokens, but query strings can be logged by servers, proxies, launchers, crash reporters, or diagnostics.

Recommended refactor, if the service protocol can change:

- Prefer `Authorization` header, WebSocket subprotocol token, or a one-time short-lived relay credential.
- If query strings must remain, enforce very short lifetimes and never log full WebSocket URIs.

### 10. Test coverage is concentrated around mappings and UI helpers

Strong existing coverage:

- version parsing;
- profile consistency;
- real `client.txt` mapping resolution;
- hook target generation;
- identity mappings;
- UI text helpers;
- palette rules.

Missing coverage:

- `NetworkApiClient` request/response/error behavior;
- `SignalingClient` event parsing;
- `PresenceService` state transitions;
- `AgentClient` hosting/join state machine;
- `LaunchSession` token safety and path parsing;
- `NetworkConfig` URL validation;
- language JSON duplicate keys;
- mapping-loader failure states;
- transformer bytecode smoke tests with synthetic classes.

## Recommended Version/Mappings Architecture

Do not commit complete unmodified Mojang `client.txt` files by default. They are large, churn often, and have redistribution constraints. Use this model instead:

1. Add `config/minecraft-versions.json` or `src/test/resources/minecraft-version-matrix.json`.
   - Contains version id, release time, metadata URL, mapping kind, SHA-1, selected profile, and verified feature/hook statuses.
2. Keep full `client.txt` files in a generated cache.
   - Use `build\verify\versions\<version>\client.txt` for local/CI cache.
   - Never package this cache into the agent jar.
3. Generate a minimal derived snapshot for tests if needed.
   - Only include classes/members referenced by active profiles.
   - Include the source version id and SHA-1.
   - Use this only after legal review if the repo is distributed.
4. Make verifier authoritative.
   - It should fetch the current manifest, update the matrix, and fail when a release claimed as supported has a `CORE` failure or required hook failure.
5. Keep runtime robust.
   - Runtime may download missing mappings when metadata exists.
   - Runtime must not treat missing metadata as identity.
   - Runtime should log the selected profile and mapping source.

Suggested profile ownership:

- `Modern_1_20_2_to_1_21_5`: current full modern profile before texture/icon drift.
- `Modern_1_21_6_to_1_21_8`: texture icon drift isolated.
- `Modern_1_21_9_to_1_21_11`: avatar/operator/input hook drift isolated.
- `CalendarIdentity_26_1_plus`: identity/Mojmap-named releases, verified separately against real runtime or bytecode metadata.

Do not create these names blindly; first confirm actual signatures from mappings and, for identity versions, from the client jar/class metadata.

## Cleanup Candidates

Confirmed or strongly suspected:

- Remove orphan `FeatureGroup.HOVER`, hover bindings, and bridge cursor helpers if no future UI plan needs raw cursor.
- Remove native widget/EditBox/Button bridge methods and bindings if immediate-mode overlay is the final UI strategy.
- Remove `BUTTON_REMOVAL` if vanilla button cleanup is no longer called.
- Remove unused `Canvas.textRight(...)` and `Canvas.wrap(...)` if no pending UI work needs them.
- Remove unused `Theme.CARD` and `Theme.LINE` if no UI references them after refactor.
- Remove duplicate `loontail.network.action.remove` entries from both lang files.
- Remove or move zero-byte `tests/bootstrapNetwork(ui)`.
- Add `serialVersionUID` to `ApiException` or suppress serialization warning intentionally.
- Review unused API methods (`me`, `outgoingFriendRequests`, `friendsPresence`) before deleting; they may be public contract for another repo.
- Review `PresenceService.setOnlineMenu()`, `AgentClient.leaveJoinedWorld()`, and `NotificationLog.snapshot/clear()` before deleting; these may be intended UI features.

## Top Recommendations

1. Fix mapping-source semantics before adding more versions.
   - This is the highest leverage and prevents false support reports.
2. Delete dead version bindings.
   - This shrinks the mandatory version surface and makes every future version cheaper.
3. Add a version support matrix and verifier-generated report.
   - This turns "support 1.20.2+" from a claim into evidence.
4. Split `MinecraftBridge` and `NetworkOverlay`.
   - This improves locality and makes targeted tests possible.
5. Expand tests around boundaries and state machines.
   - Mapping tests are good; service/event/agent state tests are the main missing confidence.

