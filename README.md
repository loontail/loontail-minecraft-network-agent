# Loontail Minecraft Network (Java Agent)

A **Java Agent** that brings the Loontail Minecraft Network — friends, presence,
and joining your friends' local worlds through the service's relay tunnel — to
**any** Minecraft launch via a single JVM argument:

```
-javaagent:/path/to/loontail-minecraft-network-agent.jar
```

It is the agent-architecture successor to the Fabric mod
([`../loontail-minecraft-network-mod`](../loontail-minecraft-network-mod)), which
is now reference-only. The agent never touches Minecraft's classes or threads, so
it runs the same in **vanilla** (the primary target) and best-effort alongside
**Fabric / Forge / NeoForge**, and it cannot crash the game.

## What carried over

All of the mod's business logic ported **verbatim** — it was already
loader-agnostic (pure JDK + Gson, no Minecraft imports):

```
com/loontail/network/core/
  api/         NetworkApiClient (async java.net.http) + DTOs
  model/       NetworkStatus, MinecraftSessionData
  session/     in-memory session token (never persisted, never logged)
  presence/    heartbeat + world-session lifecycle
  join/        join flow (joinable / approval)
  signaling/   WebSocket client for server→client events
  relay/       TCP↔WebSocket tunnel (guest/host)
```

The Fabric glue (entrypoints, mixins, in-menu UI) was replaced with agent-native
equivalents under `com/loontail/network/agent/`:

| Fabric mod | Agent |
|---|---|
| `LoontailNetworkClient` entrypoint | `LoontailNetworkAgent.premain` → `AgentClient` |
| `NetworkConfigLoader` (config file) | `AgentConfig` (JVM system properties) |
| `FabricSessionReader` (`MinecraftClient.getSession()`) | `LaunchSession` (parses launch args; **never** the access token) |
| `FabricMainThreadExecutor` (game thread) | Render-thread hooks + background executor |
| `TitleScreenMixin`/`GameMenuScreenMixin` panel | `ScreenTransformer` (ASM) + `NetworkOverlay` (immediate-mode in-game overlay) |
| Yarn-mapped Minecraft GUI calls | `Mappings` (Mojang `client.txt`) + `MinecraftBridge` reflection facade |
| Auto open-to-LAN via `IntegratedServer` | `AgentClient.onClientTick` (auto opens + advertises the world) |
| Auto Direct Connect via `ConnectScreen` | `MinecraftBridge.connectToServer` (auto-connect after join) |
| `ClientEventListener` (toasts) | `AgentEventListener` → Minecraft `SystemToast` |

## How the in-game UI works (the vanilla constraint)

The mod's in-menu UI used **Fabric mixins + Yarn-mapped Minecraft internals**. In
vanilla those classes are obfuscated and version-locked. The agent solves this
without a mod loader and without an external window:

- **Mappings** → on startup the agent loads Mojang's official `client.txt`
  mappings (found next to the version jar, or downloaded once and cached), so it
  can resolve readable names like `net.minecraft.client.gui.GuiGraphics` to the
  installed version's obfuscated names. Nothing obfuscated is hard-coded.
- **Version profile** → the active `VersionProfile` (see *Version support* below)
  decides, for the installed version, which methods to instrument and which
  members the bridge binds. The rest of the agent is written against stable keys
  and never mentions a version.
- **Instrumentation** → `ScreenTransformer` (ASM) injects the profile's hooks: one
  into `Screen`/`TitleScreen` `render(GuiGraphics, …)` to draw the overlay on top of
  the screen (state captured at entry, drawn before each return), consume-guards into
  `mouseClicked`/`mouseScrolled`/`keyPressed`/`charTyped` so the overlay can swallow
  input before vanilla sees it, and one into `Minecraft.tick()` to drive auto
  open-to-LAN. No widgets are added to the screen and no vanilla method is replaced.
- **UI** → `NetworkOverlay` is a fully **immediate-mode** overlay: it draws every
  frame with Minecraft's own `GuiGraphics` (via `Canvas`/`Theme`) and renders its own
  buttons, toggles, search field, scrollbars and modals (`FriendsModal` /
  `ActivityModal` / `WorldModal`) — it instantiates **no** native `Button`/`EditBox`
  widgets. Same flows as the mod: friends list with status + Join/Ask/Invite/Remove,
  player search, the notifications inbox (friend/join requests, invites, approvals),
  and world management. Everything runs on the render thread.
- **Toasts** → Minecraft's `SystemToast`, not OS notifications.

If no profile fits the version, or the mappings/instrumentation can't be set up,
the in-game UI is disabled with a logged warning — never replaced by an external
window (hosting and joining still work, logged only).
- **Hosting** → on every client tick the agent auto-opens the loaded singleplayer
  world to LAN (so a world hosts by default) and advertises + bridges it over the
  host relay. Production hosts in online-mode; `-Dloontail.network.devMode=true`
  hosts offline so offline test accounts can join.
- **Joining** → the guest relay opens a loopback port (core, unchanged) and the
  agent auto Direct-Connects to `127.0.0.1:<port>` once the player is at the menu.

Player kick/op operated on the integrated server in the mod; in vanilla use the
in-game `/op` and `/kick` commands. All network-side world settings (free join,
friend-of-friend policy, allow commands) work fully.

## Code layout

```
com/loontail/network/
  core/                 business logic, zero Minecraft/Fabric/Forge classes
                        (api, bootstrap, session, heartbeat, friends, join, relay)
  agent/                Java Agent + runtime (premain, config, launch session, AgentClient)
                        AgentLog: dependency-free, per-module categorized logger
    minecraft/          reflective MinecraftBridge + MinecraftBindings + MemberResolver + Mappings
      hooks/            ASM instrumentation (ScreenTransformer, Hooks, LoontailHooks)
      ui/               immediate-mode overlay: NetworkOverlay state/input controller +
                        EntryBar/ModalShell renderers + WorldControls, Canvas + Theme +
                        Rect + RowList + Icons drawing primitives, OverlayModal +
                        FriendsModal/ActivityModal/WorldModal, NetworkData, Toasts, UiText
                        (NetworkUi/NoopNetworkUi are the presentation surfaces)
      version/          version profiles + capabilities + the stable keys they bind
```

Logging goes through `AgentLog.<MODULE>` (e.g. `AgentLog.UI.warn(...)`), printing
`[LoontailNetwork] HH:mm:ss LEVEL [module] message`. Modules: agent, version, hooks,
ui, network, session, relay, runtime. Tokens/secrets are never logged.

## Version support

The agent is built to extend to **any** Minecraft version. Everything that differs
between versions lives behind one seam — a `VersionProfile` in
`com.loontail.network.agent.minecraft.version`:

- `MemberRef` is a stable, version-independent key for every Minecraft member the
  UI touches (a class, method, field or constructor). `MinecraftBridge` and the
  instrumentation refer to Minecraft *only* through these keys.
- A `VersionProfile` declares which versions it `supports(...)`, binds each
  `MemberRef` to that version's concrete Mojmap signature (`bindings()`), and lists
  the methods to instrument (`hooks()`). Each profile is composed from per-group
  binding *fragments*, so a newer window extends the nearest profile and overrides
  only the fragment(s) that drifted. The registered windows (newest first):
  - `NextGen26Profile` — **26.1+** calendar releases (the deobfuscated era). 26.1 moved
    the GUI to render-state extraction (`GuiGraphics`→`GuiGraphicsExtractor`,
    `drawString`→`text`, `Screen.render`→`extractRenderState`,
    `PlayerFaceRenderer`→`PlayerFaceExtractor`); the profile binds those. There is no
    `client.txt` for 26.x, so `npm run verify:versions` can only resolve it against identity —
    instead `npm run verify:nextgen` downloads the real deobfuscated `client.jar` and checks
    every binding against the jar's actual class metadata (verified against **26.1 and
    26.1.2**: all groups + hooks resolve). The one residual is whether drawing into the
    extractor visibly renders, which needs a live launch.
  - `Modern_1_21_11_Profile` — **1.21.11+** releases: `ResourceLocation`→`Identifier`
    rename, `AbstractTexture.setFilter` removed.
  - `Modern_1_21_9_Profile` — **1.21.9–1.21.10**: event-record input
    (`KeyEvent`/`MouseButtonEvent`/`CharacterEvent`), async skins
    (`SkinManager.createLookup`), `NameAndId` operator controls.
  - `Modern_1_21_6_Profile` — **1.21.6–1.21.8**: 2D GUI pose (`Matrix3x2fStack`, the
    Z-layer becomes a no-op) and the `RenderPipeline`-first textured `blit`.
  - `ModernProfile` — **1.20.2–1.21.5**: the original `GuiGraphics`/3D-`PoseStack`/
    `Function`-blit era (the agent's first verified target, 1.21.4).

  Per-version capability is recorded in the committed support matrix
  `config/minecraft-versions.json` (regenerated by `npm run verify:versions`, which
  resolves each profile's bindings/hooks against the real Mojang `client.txt`). As of
  this writing every release **1.21.4 through 1.21.11** resolves with full capability
  and no degradation — so the support claim is evidence, not assertion.
- Each binding belongs to a `FeatureGroup`, and a `Capability` (in-game UI, toasts,
  avatars, world hosting, auto-join, texture icons, sound) maps to the group it
  needs. `CORE` must bind for the UI to run; every other group degrades
  independently — if it can't bind on a version, only that one capability is
  dropped (logged), the rest of the UI works. The pure-network features (bootstrap,
  heartbeat, friends, join flow, relay) live in `core`, are
  version-independent, and are always available once connected.

**To add a version:** if signatures match an existing profile, just widen its
`supports(...)` range; if a few drifted, copy the nearest profile and adjust only
the changed `MemberBinding`s/`HookSpec`s; if a structurally new API appeared (e.g.
pre-1.20 `PoseStack`, pre-1.19.4 `Button` constructors), bind the equivalent
members to the same keys. Register the profile in `VersionProfiles` — that is the
only wiring needed.

## Safe mode

The agent never crashes Minecraft. If the running version has no profile, the
mappings can't be loaded, a binding can't resolve, or a hook can't be installed,
the agent logs a warning, the in-game UI drops to a logging-only `NoopNetworkUi`
(**never** a Swing/AWT window), and Minecraft starts and runs normally. Unsupported
versions simply skip instrumentation; everything is wrapped so a failure disables
just the affected feature, not the game.

## Build

All build/verify steps run through npm (cross-platform; `npm install` once). Requires
JDK 21+ on `JAVA_HOME` or `PATH`.

The canonical build uses the Gradle Shadow plugin (wrapper committed at `gradlew` /
`gradlew.bat`):

```
npm run build:gradle
```

This applies relocation (`com.google.gson` → `com.loontail.network.agent.shaded.gson`,
`org.objectweb.asm` → `…shaded.asm`) and produces a reproducible, pure agent jar at
`build/libs/loontail-minecraft-network-agent-<version>.jar`. The committed entry list
at `docs/build/jar-entries.golden.txt` is the reference for the CI parity gate.

`npm run build:agent` is a **deprecated offline fallback** (a plain `javac`/`jar` fat-jar
build) for environments where the Gradle wrapper cannot fetch its distribution. It does
not apply relocation and must not be used as the shipped artifact.

Tests run under JUnit 5 on the Gradle `test` source set (test/build scope only —
never in the shipped jar):

```
npm run test:gradle
```

`npm run verify:versions` produces the cross-version capability report + support matrix;
`npm run verify:nextgen` checks the 26.x profile against the real deobfuscated client.jar.
(`npm test` runs the unit tests for the launch scripts themselves.)

## Run

Add the agent to any Minecraft JVM arguments:

```
-javaagent:/path/to/loontail-minecraft-network-agent.jar
-Dloontail.network.serviceUrl=https://network.example.com
```

The `loontail-launcher` already injects JVM args (authlib-injector, etc.), so it
slots the `-javaagent` and `-D` flags in the same place — no game files change.

For local end-to-end testing, [`scripts/`](scripts/README.md) launches one or more
clients of **any** version **and loader** (vanilla/Fabric/Forge) with the agent attached
(offline identities, shared install via junctions): `npm install` then
`npm run launch -- --clients 3`. Mix versions/loaders to exercise the compatibility gate,
e.g. `npm run launch -- Host@1.21.4:fabric Guest@1.21.4:vanilla`.

## Configure

The service URL is never hard-coded (beyond the localhost dev default). Resolution
order (first match wins):

1. `-Dloontail.network.serviceUrl=https://network.example.com`
2. the inline agent arg `serviceUrl=…` (promoted to the property above)
3. `LOONTAIL_NETWORK_SERVICE_URL` environment variable
4. default `http://localhost:8080`

Inline agent-arg keys are limited to `serviceUrl`, `headless`, `debug`, `autoAdvertise`
(e.g. `-javaagent:agent.jar=serviceUrl=https://…,debug=true`); `devMode` and `lang` are
`-D`/env only. A non-`http(s)` base URL falls back to the default with a logged warning.

| Property | Default | Meaning |
|---|---|---|
| `loontail.network.serviceUrl` | `http://localhost:8080` | REST + WS base (ws derived `http→ws`, `https→wss`) |
| `loontail.network.autoAdvertise` | `true` | advertise a detected open-to-LAN world automatically |
| `loontail.network.headless` | `false` | force logging-only mode (no window) |
| `loontail.network.debug` | `false` | verbose logging + stack traces |
| `loontail.network.lang` | system locale | UI/notification language (`en`, `ru`) |

## Security

- The Minecraft **access token** is never read into any field, never sent, never
  logged — `LaunchSession` parses only `--username`, `--uuid`, `--version`,
  `--userType` from the launch command and explicitly ignores `--accessToken` /
  `--xuid` / `--clientId`.
- The **network session token** lives only in memory and is never logged.
- Tokens never enter any log or debug output.
- All HTTP/WebSocket/relay work runs on background threads; the agent never
  blocks the game.
```
