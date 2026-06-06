# Architecture Overview (current, verified)

Date: 2026-06-02
Author: Claude (Opus) deep-audit pass — supplements `agent-architecture-audit.md` (Codex).

This is the accurate, code-verified picture of how the agent is built **today**. It exists
because `README.md` describes a UI architecture that no longer ships (native `Button`/`EditBox`
widgets, classes `InGameNetworkUi`/`PanelRenderer`/`UiPalette`/`FriendsView`/`ActivityView`/
`ManageView`). None of those classes exist anymore; treat this file as the reference until the
README is rewritten (see `dead-code-inventory.md` and the doc-drift findings).

## What the agent is

A self-contained Java agent (`-javaagent:loontail-minecraft-network-agent.jar`) that embeds the
Loontail Network (friends, presence, joining a friend's local world over a relay tunnel) into
**vanilla** Minecraft, with no mod loader and no external window. It never crashes the game: every
mapping/binding/instrumentation/UI/network failure degrades to "feature off", at worst the whole
in-game UI off, never a crash and never a Swing/AWT window.

~7,000 LOC of Java 21, JDK + Gson + ASM only. Built into a fat jar with the Java Agent manifest.

## Package map

```
com.loontail.network
  core/                         loader-agnostic network logic — ZERO Minecraft/ASM/instrument/Swing imports
    api/        NetworkApiClient (async java.net.http) + Dtos + ApiException
    signaling/  SignalingClient (server->client WS events) + ServerEventListener
    relay/      HostRelay / GuestRelay / RelayManager / SocketWebSocketPump (TCP<->WS tunnel)
    presence/   PresenceService (heartbeat + world-session lifecycle)
    join/       JoinService (join flow)
    model/      NetworkStatus, MinecraftSessionData
    session/    NetworkSessionManager (in-memory token; never persisted/logged)
    LoontailNetwork, NetworkConfig, MainThreadExecutor
  agent/                        JVM-agent startup + orchestration
    LoontailNetworkAgent (premain/agentmain), AgentClient (host/join state machine),
    AgentConfig, AgentArgs, LaunchSession, AgentEventListener, Lang, AgentLog
    minecraft/                  reflective bridge to obfuscated Minecraft
      Mappings, MemberResolver, MinecraftBindings, MinecraftBridge
      version/  MemberRef, MemberBinding, MemberKind, FeatureGroup, Capability,
                HookKind, HookSpec, McVersion, VersionProfile, ModernProfile, VersionProfiles
      hooks/    ScreenTransformer (ASM ClassFileTransformer), Hooks, LoontailHooks
      ui/       NetworkOverlay (state/input controller) + EntryBar (entry-bar renderer)
                + ModalShell (modal-shell renderer) + WorldControls (world-management),
                Canvas, Theme, RowList, Rect, Icons,
                OverlayModal + FriendsModal/ActivityModal/WorldModal, NetworkData,
                Toasts, UiText, NetworkUi/NoopNetworkUi
```

The core ↔ agent boundary is **verified intact**: no `net.minecraft`, `org.objectweb.asm`,
`java.lang.instrument`, `javax.swing`, `java.awt`, or `net.fabricmc` imports anywhere under
`core/` (grep-confirmed across all core files). Keep it that way.

## The version seam (the heart of the design)

Everything that differs between Minecraft versions lives behind one seam so the rest of the agent
is written against stable, version-independent keys:

1. **`MemberRef`** — an enum of stable keys for every Minecraft member the UI touches
   (a class, method, field, or constructor). `MinecraftBridge` and the hooks refer to Minecraft
   *only* through these keys.
2. **`VersionProfile`** (only impl: `ModernProfile`, claims `1.20.2+`) — binds each `MemberRef` to
   that version's concrete **Mojmap** owner-class + signature (`bindings()`), and lists the methods
   to instrument (`hooks()`). `VersionProfiles.select(McVersion)` returns the first profile that
   `supports(...)` the running version, newest-narrowest first.
3. **`Mappings`** — parses Mojang's per-version ProGuard `client.txt` and translates Mojmap names
   to the installed version's **obfuscated** runtime names. Nothing obfuscated is hard-coded.
4. **`MemberResolver`** — turns the profile's declarative `MemberBinding` table into live reflective
   `Method`/`Field`/`Constructor`/`Class` handles (`MinecraftBindings`), translating names through
   `Mappings` and loading classes with Minecraft's own class loader.
5. **`MinecraftBridge`** — a typed reflective facade (`fill`, `drawString`, `toast`, `publishToLan`,
   `connectToServer`, …) that the rest of the agent calls. It never exposes reflection or versions.

> **Why Mojmap as the stable key (not Fabric intermediary)?** The agent is a plain `-javaagent`
> over vanilla; there is no Fabric loader / `MappingResolver` at runtime, and `client.txt` is the
> only per-version mapping Mojang ships. The tradeoff: **Mojmap names drift across versions** more
> than intermediary would, so `MemberRef` is "stable by verification", not "stable by construction".
> The mitigation is the cross-version verifier + a committed support matrix (see
> `versioning-and-mappings.md`).

## Feature groups and safe-mode degradation

`MemberResolver.resolveAll` groups bindings by `FeatureGroup`:

- **`CORE` is mandatory.** Its bindings are resolved first and **any failure propagates** (throws),
  which `MinecraftBridge.tryInit` catches → `failed=true` → the in-game UI is disabled (logged, no
  window). CORE = the immediate-mode overlay essentials.
- **Every other group degrades independently.** Each is resolved in its own `try/catch`; if it can't
  bind on this version, only that one feature is dropped (logged), and the rest of the UI runs.

`Capability` maps a user-facing feature to the `FeatureGroup` it needs, so "can this version do X"
reduces to "did X's bindings resolve". Pure-network features (bootstrap, heartbeat, friends, join,
relay) live in `core`, never touch Minecraft, and are always available once connected.

> **Known structural defect (see `dead-code-inventory.md`):** ~14 of the CORE bindings are the dead
> native-`Button.Builder`/`EditBox`/widget API, which the immediate-mode overlay no longer uses.
> Because CORE failure is non-degrading, a signature drift in any of those *dead* members disables
> the whole UI on a future version for no reason. This is the single highest-leverage cleanup.

## Instrumentation (ASM)

`ScreenTransformer` is a `ClassFileTransformer` registered in `premain` **before** Minecraft loads
its `Screen`/`Minecraft` classes. For each obfuscated target class it injects one `INVOKESTATIC` to
`LoontailHooks` per hooked method:

- `CLIENT_TICK` — `void` call at method entry (drives `AgentClient.onClientTick`).
- `RENDER_OVERLAY` — capture `(this, gfx, mouseX, mouseY)` at entry (`onRenderEnter`) and call
  `onRenderExit` before each `RETURN` (draws the overlay on top of the screen).
- `MOUSE_CLICK` / `MOUSE_SCROLL` / `KEY_PRESS` / `CHAR_TYPED` — "consume guards": call a `boolean`
  hook at entry and `return true` immediately if it returns `true` (so the overlay can swallow input),
  else fall through to the original body (an explicit `F_SAME` frame keeps the verifier happy).

Invariants worth knowing (these are load-bearing — see `hooks-asm` findings):

- **Supported attach mode is `premain` only.** The manifest sets `Can-Retransform-Classes:false`
  and `Can-Redefine-Classes:false`, and `addTransformer(canRetransform=false)`, so the transformer
  only sees classes loaded *after* registration. The `agentmain`/`Launcher-Agent-Class` late-attach
  path is wired but installs nothing on already-loaded classes — decide to support it (flip
  retransform on) or drop it.
- **`LoontailHooks` method signatures are an ABI.** The injected `INVOKESTATIC`s reference
  `onClientTick()V`, `onRenderEnter(Ljava/lang/Object;Ljava/lang/Object;II)V`, `onMouseClick(...)Z`,
  etc. literally. Renaming/retyping any hook silently breaks instrumentation.
- **Input hooks assume instance methods** (`this` at local slot 0). Only point `MOUSE_*`/`KEY_*`/
  `CHAR_TYPED` `HookSpec`s at instance methods.
- **Render-nesting state in `LoontailHooks` is render-thread-confined and non-volatile.**
  `onRenderEnter`/`onRenderExit` are *not* exception-paired; they self-heal only via a depth-in-`[0,64]`
  clamp.
- **Drift fails safe but silently.** Matching requires an exact obf name *and* descriptor; a single
  drifted parameter makes the hook a no-op, logged only at DEBUG. Use the verifier to detect drift.

## Threading model

- `premain` builds the UI bridge **synchronously** (so the transformer is registered before `Screen`
  loads), then starts a daemon `loontail-bootstrap` thread that retries the service bootstrap with
  exponential backoff (5s→40s).
- `AgentClient.onClientTick()` runs on **Minecraft's render thread** (via the `Minecraft.tick` hook).
- `AgentClient.background` (constructor param misleadingly named `mainThread`) is the **serialized
  `loontail-core` single-thread executor** — NOT the game thread. All socket-closing teardown is
  routed there, because closing sockets must never block the render/tick thread.
- `NetworkApiClient`, `SignalingClient`, and `RelayManager` each own a separate `HttpClient`
  (3 total; none explicitly closed). `SignalingClient`/`PresenceService` each own a single-thread
  daemon scheduler; `SocketWebSocketPump` spawns one daemon reader thread per tunnel.
- REST requests time out at 15s; the shared `HttpClient`s connect-timeout at 10s. Relay/WS handshakes
  have no explicit timeout. `SocketWebSocketPump` serializes WS sends with `.join()` because the
  WebSocket API forbids overlapping `sendBinary` — do not parallelize sends.

## Hosting / joining (the tick state machine)

`AgentClient.onClientTick` (render thread) drives:

- **Auto open-to-LAN**: once per loaded singleplayer world, publish to LAN (so a world hosts by
  default), then advertise it on the network and bridge it over the host relay. Production hosts in
  online-mode; `-Dloontail.network.devMode=true` hosts offline so offline test accounts can join.
  Auto-advertised worlds start **approval-only** (`openWorld(joinable=false)`) until the user toggles
  free-join in the UI.
- **Auto Direct-Connect**: a guest tunnel opens a loopback port (core), and the agent auto-connects
  to `127.0.0.1:<port>` **only once the player is at the menu** (connecting from inside one's own
  world deadlocks the integrated-server teardown). Joined-world state clears after the guest entered
  and then left.

## Configuration

Resolution order for `serviceUrl` (actual, code-verified — the README is wrong about env vs inline):

`-Dloontail.network.serviceUrl` **>** inline agent arg `serviceUrl=` (promoted to the property)
**>** `LOONTAIL_NETWORK_SERVICE_URL` env **>** default `http://localhost:8080`.

Inline agent-arg keys are limited to `serviceUrl`, `headless`, `debug`, `autoAdvertise`. `devMode`
and `lang` are `-D`/env-only and cannot be passed inline.

## Build & verify lanes

- `build-agent.ps1` — the **canonical** build today (manual fat-jar with JDK + `--release 21`).
  `gradle build` is documented but there is **no Gradle wrapper** in the repo.
- `run-tests.ps1` — offline `TestMain` runner (mapping tests SKIP without a local `1.21.4 client.txt`
  under `../.minecraft`).
- `verify-versions.ps1` — downloads each release's `client.txt` from Mojang and runs `VersionVerify`
  to print, per version, which `FeatureGroup`s/`HookKind`s bind (the predicted capability report).
  Needs network on first run.

All three hard-code an absolute JDK path and the two test lanes share `build/test-classes` (cannot
run concurrently) — see the build-tooling findings.

## Security posture

- The Minecraft **access token** is never read: `LaunchSession` parses only `--username/--uuid/
  --version/--userType/--gameDir` from `sun.java.command` and ignores `--accessToken/--xuid/--clientId`.
  (Sound by construction, but **untested** — add a regression test.)
- The **network session token** lives only in `NetworkSessionManager` (volatile, in-memory), never
  persisted, never logged. REST uses `Authorization: Bearer`.
- **But**: signaling + both relay roles pass the token in the **WebSocket query string** (and do not
  URL-encode it). Query strings leak into proxy/server/APM logs even over TLS — see the security
  finding; prefer a handshake header or subprotocol.
