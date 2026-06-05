# Prompt for Claude — Architecture, Version Support, Cleanup & Tests (v2)

You are working in `loontail-minecraft-network-agent`. This is a serious, evidence-driven cleanup +
refactor. **Preserve product behavior and the safe-mode guarantees.** Work in small, verified slices;
run the checks after each slice. It is backed by:

- `docs/architecture.md` — accurate current architecture (the README is stale; trust this).
- `docs/audit-2026-06-02-claude.md` — severity-ranked findings + roadmap.
- `docs/dead-code-inventory.md` — exact dead symbols, evidence, deletion order.
- `docs/versioning-and-mappings.md` — version-addition mechanic, mappings licensing/storage, redesign.
- `docs/testing-guide.md` — how to write tests here + the prioritized backlog with sketches.
- `docs/code-and-test-guidelines.md` and `docs/agent-architecture-audit.md` — Codex's originals.

**Read those first.** Every claim there is cited with `file:line` and was adversarially verified.

## Hard constraints

- The agent must **never crash Minecraft**: no mapping/binding/instrumentation/UI/network/relay failure
  may propagate into the game. No external (Swing/AWT) window, ever.
- No Minecraft/ASM/`java.lang.instrument`/Swing imports in `com.loontail.network.core` (grep-verify).
- No hard-coded obfuscated names — everything resolves through `Mappings`/`MemberRef`.
- **Do not commit complete, unmodified Mojang `client.txt` files.** The license forbids redistributing
  them "complete and unmodified" — even in a private repo (see `versioning-and-mappings.md` §3). Commit
  only the version matrix and, after the user approves, derived minimal slices. Cache raw maps under
  gitignored `build/verify/...`.
- Don't delete public-ish `core` methods until `rg` proves they're unused **and** the user confirms no
  sibling repo needs them (`me`/`outgoingFriendRequests`/`friendsPresence`).
- Keep production files under 500 lines; split by responsibility before adding behavior.
- Repo language is English for all docs/comments/commit messages. Default to **no comments**; add a
  `// why` only for a genuine workaround or a hidden invariant. Do not append a Claude co-author trailer.

## Phase 0 — Baseline

1. Run and record exact output/warnings BEFORE changing anything:
   - `powershell -ExecutionPolicy Bypass -File .\run-tests.ps1`  (expect `8 passed, 0 failed`)
   - `powershell -ExecutionPolicy Bypass -File .\verify-versions.ps1`  (expect CORE OK 1.21.4–1.21.11,
     26.1–26.1.2; HOVER unresolved; texture/avatar/input degrade on later versions)
   - `powershell -ExecutionPolicy Bypass -File .\build-agent.ps1`  (jar builds; `ApiException`
     `serialVersionUID` lint warning)
2. If a script fails on the hard-coded JDK path, first make it resolve `javac`/`java` from
   `$env:JAVA_HOME` (PATH fallback), with the absolute path as a last resort.

## Phase 1 — Fix mapping-source semantics (do this BEFORE adding versions)

Problem: `Mappings.load` returns `identity()` for five distinct causes; only "`<id>.json` exists but has
no `client_mappings` key" legitimately means a deobfuscated runtime. A download/network failure on a
genuinely obfuscated version is silently treated as identity.

Implement a typed result (replace the boolean `identity` flag):

```
OBFUSCATED(Path clientTxt) | IDENTITY_RUNTIME | MISSING_METADATA | DOWNLOAD_FAILED | PARSE_FAILED
```

- Choose `IDENTITY_RUNTIME` **only** when `<id>.json` exists, has no `client_mappings`, **and** the
  version is ≥ 26.1 (Mojang dropped obfuscation at `26.1-snapshot-1`; before that, missing maps = error).
- Treat `MISSING_METADATA`/`DOWNLOAD_FAILED`/`PARSE_FAILED` as **safe-mode UI disable, never identity**.
- Log the selected source per version so the verifier explains *why* a version is identity.

Tests (Tier 1 in `testing-guide.md`): `MappingsLoadStatesTest` (esp. **missing `<id>.json` must NOT be
identity**), `MappingsParseTest`.

**Accept:** `run-tests` green; `verify-versions` reports true identity only for genuinely-unobfuscated
versions; logs explain each version's mapping source.

## Phase 2 — Delete the dead binding/UI surface (one coherent slice)

Follow `dead-code-inventory.md`. First `rg`-confirm no caller (incl. reflective string lookups), then
delete **Clusters A + B + C together** (they're interlinked):

- `MinecraftBridge`: `addWidget`, `removeWidget`, `setActive`, `button`, `editBox`, `editValue`,
  `setEditValue`, `removeButtonsByKey`, `widgetLabel`, `cursor`, `hoverAvailable`; make `literal()` private.
- `MinecraftBindings.isReady(FeatureGroup)`.
- `MemberRef` + `ModernProfile` bindings: the 14 native-widget keys (incl. CORE `SCREEN_CHILDREN`),
  the 3 BUTTON_REMOVAL keys, the 8 HOVER keys.
- `FeatureGroup.HOVER`, `FeatureGroup.BUTTON_REMOVAL`, `Capability.VANILLA_BUTTON_CLEANUP`.

Then **Cluster D + E**: `Canvas.textRight`, `Canvas.wrap`, `Theme.LINE`, `Rect.inset`; `Theme.CARD`
(drop from `Theme` **and** `ThemeTest.java:16`, or wire it in); `AgentClient.leaveJoinedWorld()` (wire a
"Leave world" action or delete — ask the user); the `ApiException` status-0 branch; the stray
`tests/bootstrapNetwork(ui)` file. Remove the duplicate lang key `loontail.network.action.remove` from
both `en_us.json` and `ru_ru.json`.

Add guard tests so dead surface can't grow back: `NoOrphanFeatureGroupTest`, `EveryBindingReachableTest`,
`CoreBindingsAreOnlyOverlayEssentialsTest`.

**Accept:** CORE shrinks from ~34 to ~18 bindings; no orphan `FeatureGroup`; no duplicate lang keys;
`run-tests` + `verify-versions` still green and CORE still resolves on 1.21.4.

## Phase 3 — Make version addition evidence-driven

Per `versioning-and-mappings.md` §4–§6:

- Teach `McVersion` the three coexisting ID families (old weekly `\d\dw\d\d[a-z]`; old `1.x[-preN/-rcN]`;
  new calendar `YY.drop[.patch]` + `-snapshot-/-pre-/-rc-N`). Make calendar releases a distinct,
  **orderable** family; order by `releaseTime`, not lexically.
- Make `VersionVerify` emit a committed `config/minecraft-versions.json` (id, releaseTime, mappingKind,
  client.txt sha1+size, profileId, per-`FeatureGroup` + per-`HookKind` status, verifiedAt).
- Add a CI gate: **fail** when a version marked supported loses a CORE member or required hook; **warn +
  update matrix** on non-CORE degradation.
- Split `ModernProfile` into per-`FeatureGroup` binding fragments; add a narrow window **only where the
  verifier proves drift** (candidates: `1.20.2–1.21.5`, `1.21.6–1.21.8`, `1.21.9–1.21.11`,
  `CalendarIdentity_26_1_plus`). Keep `blit`/textured-icon members in `TEXTURE_ICONS` (degrade to pixel
  icons), text/fill in CORE.
- (Optional, high value) Add a `tools/` generator that resolves every `MemberRef` against a cached
  `client.txt` and emits the matrix row, the derived slice, and a fragment skeleton with `TODO`s only on
  drifted members — so "add a version" is one command (`add-version.ps1 X`).

**Accept:** a maintainer adds a clean version by running one command and committing only the matrix row;
the README/version docs match the matrix.

## Phase 4 — Split the two oversized classes (behavior-preserving)

- `MinecraftBridge` (606) → keep a thin facade (`tryInit/isReady/supports/minecraft/currentFont/execute`)
  delegating to adapters built from `MinecraftBindings`: `MinecraftDrawing`, `MinecraftTextures`,
  `MinecraftToasts`, `MinecraftAvatars`, `MinecraftWorldHost`, `MinecraftDirectConnect`. Each adapter owns
  its `supports()` guard so call sites stop repeating capability checks.
- `NetworkOverlay` (580) → extract the drawn-widget toolkit (`button/iconButton/toggleSwitch/searchField/
  scrollbar`) and the network-action helpers behind a small facade, leaving a thin controller.
- Extract `HostController` + `JoinController` from `AgentClient` (each takes the small set of bridge
  predicates + the relevant core service) so the tick state machine is unit-testable.

**Accept:** public behavior unchanged; no class > 500 lines; tests pass after each slice.

## Phase 5 — Tests

Implement the `testing-guide.md` backlog, Tiers 1→4. Minimum: mapping load-states, the dead-surface
guards (Phase 2), `LaunchSessionSecurityTest` (token never read), the core suite (`NetworkApiContractTest`,
`SignalingDispatchTest`, `NetworkConfigTest`, `NetworkStatusWireTest`, `NotificationLogTest`,
`PresenceServiceStateTest`, `RelayManagerCleanupTest`), `ScreenTransformerSmokeTest`, and the lang
parity/dup tests. Keep the home-grown runner; register every test in `TestMain`. No network in tests
(use `com.sun.net.httpserver.HttpServer` on `127.0.0.1:0`); real-`client.txt` tests SKIP when absent.

## Phase 6 — Robustness & security follow-ups

- Move WS tokens out of query strings → handshake `Authorization` header or subprotocol (signaling +
  both relay roles), if the service protocol can change. At minimum URL-encode and never log full WS URIs.
- Validate the base URL once in `NetworkConfig` (require absolute http/https; else fall back to default
  with a logged warning).
- Coalesce `SignalingClient` reconnects (single in-flight flag); cap `messageBuffer`.
- Deregister `RelayManager` closers on per-relay teardown.
- Throttle-and-warn the per-tick safe-mode failures (first + periodic at WARN) so persistent host/join
  breakage is visible without `debug=true`.
- Fix `LaunchSession` gameDir-with-spaces (read from a launcher `-D` or greedily re-join path tokens).

## Phase 7 — Docs & build hygiene

- Rewrite the README "How the in-game UI works" + "Code layout" sections against `architecture.md`
  (immediate-mode overlay; `NetworkOverlay`/`Canvas`/`Theme`/`OverlayModal`+modals; render()/tick()/input
  hooks; NO native widgets). Fix the stale Fabric-mapping table row and the config-precedence wording
  (property > inline > env > default).
- Commit a Gradle wrapper OR make `build-agent.ps1` the canonical documented build.
- Fix the `gradle.properties` Gson comment; make `build-agent.ps1` read `agent_version` from
  `gradle.properties`; give the two test lanes separate output dirs.
- Add a `tools/README.md` noting `IconGen`/`PreviewGen` are manual icon-authoring utilities.
- Decide the `agentmain`/`Launcher-Agent-Class` question: support late attach (flip `Can-Retransform`,
  call `retransformClasses`) or drop the entries and document "premain only".

## Final acceptance

Report: what changed; which dead code/bindings were removed (and the new CORE count); how version
addition now works; exact commands + results; remaining risks/deferred work. Required green checks:
`run-tests.ps1`, `verify-versions.ps1`, `build-agent.ps1` (and `gradle build` if a wrapper was added).
