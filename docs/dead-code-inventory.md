# Dead-Code Inventory (cross-verified, evidence-backed)

Date: 2026-06-02
Author: Claude (Opus) deep-audit pass.

Every item below was confirmed by an **adversarial verification pass** (default verdict "refuted"
unless a no-caller proof existed) and corroborated by independent subsystem audits. File:line points
to the **definition**. "bin/" and "build/" are stale compiled artifacts — ignore them.

The single most valuable cleanup is **Cluster A** (native widgets): those bindings are `CORE`, so
deleting them shrinks the mandatory version surface and removes a fragility that can disable the whole
in-game UI on a future version. See `versioning-and-mappings.md` §G1.

---

## Cluster A — Native-widget API (the pre-overlay UI; entirely orphaned)

The overlay is fully immediate-mode (`Canvas` → `GuiGraphics`) and instantiates **no** vanilla
widgets. The whole native-widget surface is dead. Verified: no production callers and no reflective
(string-name) lookups.

**`MinecraftBridge` methods — confirmed dead:**

| Method | Line | Note |
|---|---|---|
| `addWidget(Object,Object)` | 123 | no caller |
| `removeWidget(Object,Object)` | 127 | only caller is the dead `removeButtonsByKey` (589) → dead transitively |
| `setActive(Object,boolean)` | 131 | no caller |
| `button(String,int,int,int,int,Runnable)` | 136 | no caller. NOTE: `RowList.java:122` `host.button(...)` resolves to the **unrelated** immediate-mode `NetworkOverlay.button(Canvas,Rect,...)` (NetworkOverlay.java:219), not this. |
| `editBox(...)` | 159 | no caller |
| `editValue(Object)` | 174 | no caller |
| `setEditValue(Object,String)` | 179 | no caller |

**`MemberRef` keys consumed only by the dead methods above (all bound `CORE` in `ModernProfile`):**

`SCREEN_ADD_WIDGET`, `SCREEN_REMOVE_WIDGET`, `WIDGET_ACTIVE`, `BUTTON_ON_PRESS_CLASS`,
`BUTTON_BUILDER`, `BUTTON_BUILDER_BOUNDS`, `BUTTON_BUILDER_BUILD`, `EDIT_BOX_CTOR`, `EDIT_SET_VALUE`,
`EDIT_GET_VALUE`, `EDIT_SET_RESPONDER`, `EDIT_SET_MAX_LENGTH`, `EDIT_SET_HINT`
(`MemberRef.java:34-39,58-68`; `ModernProfile.java:110,117-124,136-147`).

> These are **dead-but-CORE weight**: `MemberResolver.resolveAll` resolves CORE first and propagates
> any failure (`MemberResolver.java:62-66`), so if `Button.builder(...)` or `EditBox.<init>(...)`
> drifts on a future version, the UI is disabled even though nothing live uses them.

## Cluster B — Vanilla-button removal (`BUTTON_REMOVAL`; consumed only by dead code)

- `MinecraftBridge.removeButtonsByKey(Object,String)` (571) — no external caller (only its own log
  line at 592).
- `MinecraftBridge.widgetLabel(Object)` private (597) — called only from `removeButtonsByKey` (584).
- `FeatureGroup.BUTTON_REMOVAL` (FeatureGroup.java:22) + `Capability.VANILLA_BUTTON_CLEANUP`
  (Capability.java:25) — the capability's only consumer is the `supports()` gate inside the dead
  `removeButtonsByKey` (572).
- `MemberRef` keys `I18N_GET`, `WIDGET_GET_MESSAGE`, `COMPONENT_GET_STRING` (ModernProfile.java:220-222)
  — consumed only inside `removeButtonsByKey`/`widgetLabel`.
- `SCREEN_CHILDREN` (`MemberRef.java:38`; `ModernProfile.java:123`, **CORE**) — consumed only by the
  dead `removeButtonsByKey` (578). Another dead CORE binding.

## Cluster C — Hover (orphan `FeatureGroup`; never worked in production)

- `MinecraftBridge.hoverAvailable()` (295) — called only by `cursor()` (306).
- `MinecraftBridge.cursor(int[])` (305) — no caller.
- `MinecraftBindings.isReady(FeatureGroup)` (MinecraftBindings.java:46) — sole user is `hoverAvailable()`.
- `FeatureGroup.HOVER` (FeatureGroup.java:28) — **no `Capability` maps to it** (orphan). The verifier
  reports `MINECRAFT_GET_MOUSE_HANDLER` unresolved even on the baseline `1.21.4`, and
  `MappingsResolutionTest.java:30,54,62` already exempts HOVER as "dead/degraded, scheduled for cleanup".
- The 8 HOVER `MemberRef`s (`MemberRef.java:124-131`; `ModernProfile.java:236-243`):
  `MINECRAFT_GET_WINDOW`, `MINECRAFT_GET_MOUSE_HANDLER`, `WINDOW_GUI_SCALED_WIDTH`,
  `WINDOW_GUI_SCALED_HEIGHT`, `WINDOW_SCREEN_WIDTH`, `WINDOW_SCREEN_HEIGHT`, `MOUSE_XPOS`, `MOUSE_YPOS`.

## Cluster D — Dead UI helpers (no callers)

| Symbol | Line | Note |
|---|---|---|
| `Canvas.textRight(String,int,int,int)` | Canvas.java:87 | no caller. `RowList.java:113,124` `textRight` is an unrelated **local int variable**. |
| `Canvas.wrap(String,int)` | Canvas.java:111 | ~37-line word-wrap, no caller. The other `.wrap(` is `ByteBuffer.wrap` in `SocketWebSocketPump.java:95` (unrelated). |
| `Theme.LINE` | Theme.java:82 | zero references anywhere, including tests. |
| `Theme.CARD` | Theme.java:23 | no production reference; kept alive only by `ThemeTest.java:16`. Either wire it into a recessed surface (its documented purpose) or drop it from both `Theme` and the test. |
| `Rect.inset(int)` | Rect.java:26 | no caller. |

## Cluster E — Misc dead / unreachable

- `MinecraftBridge.literal(String)` (199) — `public` but only called internally (toast, kickPlayer,
  and the now-dead button/editBox). Reduce to `private` (or move into the drawing adapter) after
  Cluster A is removed.
- `AgentClient.leaveJoinedWorld()` (296) — `public`, no callers; teardown is done inline by
  `updateJoinedWorldState` (189-203). If kept, wire a "Leave world" UI action and route
  `relay().closeAll()` through `background.execute` for thread-safety parity; else delete.
- `ApiException` `statusCode == 0` branch (ApiException.java:27) — `isServiceUnavailable()` treats 0
  as "unavailable", but no code path constructs an `ApiException` with status 0 (transport failures
  surface as raw `java.net` exceptions). Either map transport failures into `ApiException(0,…)` so the
  branch is reachable, or remove the dead branch.
- Stray 0-byte file `tests/bootstrapNetwork(ui)` — looks like a malformed shell-redirection artifact;
  not referenced anywhere. Delete. (`tests/clients/...` junk is under gitignored paths.)

## Verify-before-deleting (possible external/contract surface)

Do **not** delete these blindly — confirm against the network-service API spec / sibling repos first
(repo rule: public-ish core methods need a usage check + user sign-off):

- `NetworkApiClient.me()` (api/NetworkApiClient.java:82) — no caller; UI uses `session().currentUser()`.
  Mirrors `GET /me`.
- `NetworkApiClient.outgoingFriendRequests()` (106) — no caller; only the incoming variant is used.
- `NetworkApiClient.friendsPresence()` (140) — no caller; UI uses `listFriends()` which also carries
  presence.

## Decision needed (not strictly dead, but unreachable as built)

- `LoontailNetworkAgent.agentmain` + `Agent-Class`/`Launcher-Agent-Class` manifest entries — wired for
  late attach, but with `Can-Retransform-Classes:false` and `addTransformer(canRetransform=false)`,
  attaching after the target classes load installs nothing. **Decide:** drop the late-attach entries
  and document "premain only", or flip retransform on and call `retransformClasses(...)` in the
  `agentmain` path.

---

## Suggested deletion order (one coherent slice each, re-run tests after each)

1. **Cluster A + B + C together** (they're interlinked): delete the dead `MinecraftBridge` methods →
   their unique `MemberRef`s and `ModernProfile` bindings → `FeatureGroup.HOVER`,
   `FeatureGroup.BUTTON_REMOVAL`, `Capability.VANILLA_BUTTON_CLEANUP`, and
   `MinecraftBindings.isReady(FeatureGroup)`. Then re-run `run-tests.ps1` + `verify-versions.ps1` and
   confirm CORE still resolves on `1.21.4`. This is the high-value slice (shrinks CORE, removes the
   drift fragility).
2. **Cluster D + E**: UI helpers, `literal()` → private, `leaveJoinedWorld()` (decide), `ApiException`
   branch, stray file.
3. Add the guard tests so dead surface cannot grow back (see `testing-guide.md`):
   `noOrphanFeatureGroup`, `everyBindingReachable`, `coreBindings_areOnlyTheOverlayEssentials`.

After Cluster A–C removal, `CORE` drops from ~34 bindings to ~18 (the 16 essentials pinned in
`ProfileConsistencyTest.java:51-58` plus the toast bindings) — directly making every future version
cheaper to support.
