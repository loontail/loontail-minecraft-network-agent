# Deep Audit — Findings & Roadmap (Claude Opus)

Date: 2026-06-02
Scope: full read-only audit of `loontail-minecraft-network-agent`, no production-code changes.
Method: 8 parallel subsystem analyses + 3 web-research reports (Mojang mappings licensing, 2026
Minecraft versioning, multi-version agent design) + 2 adversarial verification passes (dead-code and
mapping-semantics) — every concrete claim cites `file:line` and was confirmed against source.

This **supplements** Codex's `agent-architecture-audit.md`: it reconfirms its main findings with exact
call-site evidence, adds researched facts Codex flagged as open (mappings license; whether "no
`client_mappings` ⇒ identity" is actually safe), and ranks everything for execution. Detailed designs
live in `versioning-and-mappings.md`, `dead-code-inventory.md`, `testing-guide.md`, and `architecture.md`.

## Verdict

The architecture is **sound and unusually disciplined** for what it does: a clean loader-agnostic
`core/` (zero Minecraft imports, grep-verified), a stable `MemberRef` → `VersionProfile` →
`MemberResolver` → `MinecraftBridge` seam that genuinely isolates version drift, independent
feature-group degradation, and an offline cross-version verifier. The weaknesses are **localized and
fixable**, and three of them compound to make adding versions more fragile and expensive than the
design intends. None require rewriting the product.

## Severity-ranked findings

### HIGH

1. **Dead native-widget bindings are `CORE` → drift disables the whole UI for nothing.**
   ~14 `CORE` bindings describe the native `Button.Builder`/`EditBox`/widget API that the immediate-mode
   overlay no longer uses; CORE failures are non-degrading (`MemberResolver.java:62-66`), so a drift in
   any of those *dead* members disables the in-game UI on a future version. *Fix:* delete the cluster
   (`dead-code-inventory.md` Cluster A); CORE drops ~34 → ~18. **Highest leverage for cheap versioning.**

2. **`Mappings.load` conflates "mappings unavailable" with "deobfuscated identity runtime".**
   Five distinct causes (null gameDir/version, missing `<id>.json`, missing `client_mappings` key, **and
   a download/network failure**) all collapse to `identity()` (`Mappings.java:74-118`). A transient
   download failure on a genuinely obfuscated version is silently treated as Mojmap-named. Asymmetric:
   parse failure → UI off; download failure → UI on against wrong names. *Fix:* typed `MappingSource`
   (`versioning-and-mappings.md` §G2), and gate identity on version ≥ 26.1.

3. **No Gradle wrapper, but `gradle build` is the documented build.** The only working build is
   `build-agent.ps1`. *Fix:* commit a wrapper or make the script canonical in the docs.

4. **README's in-game-UI architecture is fully stale (doc-drift).** It describes native `Button`/`EditBox`
   widgets and 6 classes that no longer exist (`InGameNetworkUi`, `PanelRenderer`, `UiPalette`,
   `FriendsView`, `ActivityView`, `ManageView`) and wrong hook targets (`setInitialFocus`/
   `renderBackground`). *Fix:* rewrite against `architecture.md`.

### MEDIUM

5. **"Supports 1.20.2+ and everything newer" is asserted, not verified** — only `1.21.4` is CI-verified;
   the broad claim rests on `McVersion`'s `NEWEST` fallback. Optional groups already degrade from
   `1.21.6+`/`1.21.9+`. *Fix:* commit a verifier-generated support matrix + CI gate (`versioning-and-mappings.md` §5).

6. **Calendar releases (26.x) parse as "newest" and run on identity mappings; `McVersion` can't order
   them.** The regex requires a literal `1.` prefix. *Fix:* teach `McVersion` the calendar/snapshot
   families and order by `releaseTime` (§4).

7. **Auth tokens in WebSocket query strings** (signaling + both relay roles; not URL-encoded) —
   `SignalingClient.java:75`, `GuestRelay.java:70`, `HostRelay.java:48`. Query strings leak into proxy/
   server/APM logs even over TLS. *Fix:* handshake `Authorization` header or WS subprotocol.

8. **`LaunchSession` tokenizes `sun.java.command` on whitespace** → `--gameDir` with a space (common on
   Windows `C:\Users\John Doe\.minecraft`) is truncated, silently dropping the UI to `NoopNetworkUi`.
   *Fix:* read gameDir from a launcher-injected `-D`, or greedily re-join path tokens.

9. **`MinecraftBridge` (606 lines) and `NetworkOverlay` (580 lines)** exceed the repo's 500-line rule and
   each mix many responsibilities. *Fix:* split into capability adapters / extract the widget toolkit
   (architecture-preserving).

10. **`RelayManager.closers` grows unbounded** — per-relay closers are never removed; `closeAll()` is the
    only reclamation and re-invokes every historical closer. *Fix:* deregister on per-relay teardown.

11. **No automated coverage for core networking, the agent state machine, mapping-failure states, or the
    transformer bytecode.** All are pure/mockable. *Fix:* `testing-guide.md` Tiers 1–3.

12. **No lang parity / duplicate-key test** — and there **is** a duplicate key
    `loontail.network.action.remove` (en_us.json & ru_ru.json, lines 26 & 41), silently last-wins.
    *Fix:* delete the dup + add `LangParityTest`/`LangDuplicateKeyTest`.

### LOW / INFO (selected — full list in the subsystem notes below)

- `agentmain`/`Launcher-Agent-Class` is wired but installs nothing (`Can-Retransform=false`) — decide to
  support or drop.
- `NetworkConfig` does no scheme validation; a non-`http(s)` base URL silently yields an invalid ws URL.
- `SignalingClient`: `onClose` + `onError` can both schedule a reconnect (double cadence); unbounded
  `messageBuffer`.
- 3 separate `HttpClient`s, never closed (AutoCloseable on Java 21+).
- Per-tick safe-mode failures log at DEBUG only → persistent host/join breakage is invisible by default.
- `normalizeUuid` passes malformed UUIDs through unchanged → forwarded as a non-null identity.
- `worldPlayers` reaches `GameProfile.getName/getId` via raw `getClass().getMethod` instead of `MemberRef`s
  (safe — authlib is unobfuscated — but an inconsistency to document).
- `tools/IconGen.java`/`PreviewGen.java` are unwired icon-authoring utilities (legit; add a one-line note).
- `gradle.properties` comment says Gson comes from the Gradle cache; the build vendors it from `libs/`.
- `build-agent.ps1` hard-codes version `0.3.0` instead of reading `agent_version`.
- All three PowerShell scripts hard-code an absolute JDK path; the two test lanes share `build/test-classes`.

## Dead code (all adversarially confirmed)

Full inventory with deletion order in `dead-code-inventory.md`. Clusters:
**A** native widgets (`addWidget/removeWidget/setActive/button/editBox/editValue/setEditValue` +
14 CORE `MemberRef`s), **B** vanilla-button removal (`removeButtonsByKey`/`widgetLabel` +
`FeatureGroup.BUTTON_REMOVAL` + `Capability.VANILLA_BUTTON_CLEANUP` + 3 refs + CORE `SCREEN_CHILDREN`),
**C** hover (`cursor`/`hoverAvailable`/`MinecraftBindings.isReady` + orphan `FeatureGroup.HOVER` +
8 refs), **D** UI helpers (`Canvas.textRight`/`Canvas.wrap`/`Theme.LINE`/`Theme.CARD`/`Rect.inset`),
**E** misc (`literal()` → private, `AgentClient.leaveJoinedWorld()`, `ApiException` status-0 branch,
stray `tests/bootstrapNetwork(ui)`). Verify-before-deleting: `NetworkApiClient.me/outgoingFriendRequests/
friendsPresence` (possible external contract).

## Researched facts that change decisions

- **Mojang mappings license forbids redistributing `client.txt` "complete and unmodified"** — so the
  "commit all mappings" plan must become "commit a version matrix + derived minimal slices; cache the
  raw maps but gitignore them." No private-repo exception. (~39 release maps ≈ 299 MB raw.) See
  `versioning-and-mappings.md` §3.
- **Minecraft dropped obfuscation at `26.1-snapshot-1` (2025-12-16).** So "no `client_mappings` ⇒ Mojmap
  runtime" is correct **only for ≥ 26.1**; for `19w36a … 1.21.11` a missing map must be an error, not
  identity. `26.x` needs Java 25. Order versions by `releaseTime`, not lexically.
- The project already implements the canonical multi-version pattern (stable key → per-version table →
  mapping-driven reflection, like Mixin/Fabric). Using Mojmap as the key is the right tradeoff for a
  loader-less agent, but Mojmap drifts — so the key is "stable by verification", which is exactly why the
  committed matrix + CI gate matters.

## Recommended roadmap (sequenced)

1. **Fix mapping-source semantics (typed `MappingSource`) before adding any versions** — highest leverage,
   prevents false "supported"/identity reports. Add the load-state tests.
2. **Delete the dead native-widget/HOVER/BUTTON_REMOVAL clusters** in one slice — shrinks CORE and removes
   the drift fragility. Add the `noOrphanFeatureGroup`/`everyBindingReachable`/`coreEssentials` guard tests.
3. **Make the verifier authoritative** — emit + commit `config/minecraft-versions.json`, gate CI on CORE/
   hook regression. Teach `McVersion` the calendar/snapshot families.
4. **Split `MinecraftBridge`/`NetworkOverlay`** into capability adapters / a widget toolkit (behavior-
   preserving, per the 500-line rule).
5. **Add the core/agent/transformer test suites** (Tiers 1–3) — the main missing confidence.
6. **Fix docs/build hygiene** — rewrite the README UI sections, Gradle wrapper (or canonical script),
   JDK-from-JAVA_HOME, separate test output dirs, lang dup/parity, stray file.
7. **Security follow-up** — move WS tokens out of query strings if the service protocol can change.

A ready-to-run, sequenced prompt encoding all of this is `claude-refactor-prompt-v2.md`.
