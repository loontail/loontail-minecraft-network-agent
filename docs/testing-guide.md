# Testing Guide

Date: 2026-06-02
Author: Claude (Opus) deep-audit pass — supplements `code-and-test-guidelines.md` (Codex) with a
hands-on "how to write a test here" section and a prioritized, sketched backlog.

## The runner (no JUnit)

The project uses a dependency-free home-grown runner. The test classpath is **only** `gson` + `asm`
(from `libs/`); there is no JUnit, by design — it keeps JUnit off the agent's own runtime classpath
and matches the "no extra deps" posture of an instrumentation agent.

- `TestMain.main()` holds a `List<Case>`; each `Case` is `new Case("Name", YourTest::run)`.
- A test is a `public final class` with a single `public static void run() throws Exception`.
- Assertions: `com.loontail.network.agent.test.Assert` (`isTrue/isFalse/notNull/isNull/equals/fail`).
  A failed assert throws; `TestMain` prints `[FAIL]` and the message and exits non-zero.
- `throw new SkipException(reason)` → `[SKIP]` (never a fail). Use it when a test needs a real local
  `client.txt` that may be absent.
- Run: `powershell -ExecutionPolicy Bypass -File .\run-tests.ps1` (compiles main+test with
  `--release 21`, puts `src/main/resources` on the run classpath so `Lang` loads).

### How to add a test (checklist)

1. Create `src/test/java/.../<Pkg>/<Name>Test.java` next to the package it covers, with
   `public static void run() throws Exception`.
2. Register it in `TestMain.main()`'s `List.of(...)` — **unregistered tests never run.**
3. Keep it **offline and fast**. For HTTP, stand up a `com.sun.net.httpserver.HttpServer` bound to
   `127.0.0.1:0` (ephemeral port) — never a real service. For mappings, use synthetic in-memory
   fixtures; only the baseline mapping tests may touch a real `client.txt` (and they must `SKIP`,
   not fail, when it is absent — resolve the dir via `TestEnv`).
4. Any test that mutates **process-global state** (`System` properties, default `Locale`,
   `sun.java.command`) MUST save and restore it in a `finally` block — all cases share one JVM and
   run sequentially in registration order.
5. Prefer many small named `Case`s over one giant `run()`: the runner aborts a `run()` at the first
   failed assert, so fine-grained cases give better failure locality.

### Keep the home-grown runner, or adopt JUnit?

**Keep it for now.** It is sufficient and on-brand. If the suite grows past ~20 classes or needs
parameterized/data-driven mapping tests, revisit JUnit — but isolate it to a `gradle test` source set
so it never reaches the agent's runtime classpath, and add a Gradle wrapper first.

## Current coverage (what exists)

`McVersion`, `VersionProfiles`, `ProfileConsistency`, `Mappings(identity)`, `MappingsResolution`
(real `client.txt`, baseline), `HookTargets` (target-map level), `UiText`, `Theme`. Plus the
out-of-band `VersionVerify` cross-version report (`verify-versions.ps1`).

**The big gaps**, in priority order: core networking (zero coverage), the agent host/join state
machine, `Mappings.load` failure states, `LaunchSession` (incl. the security guarantee), the ASM
transformer at the bytecode level, and lang parity/duplicate keys.

---

## Prioritized test backlog (with sketches)

Each test is a `static run()` registered in `TestMain`. The `// why` explains the risk it pins.

### Tier 1 — guards that lock in the cleanup & the highest-risk untested code

**`MappingsLoadStatesTest`** *(unit)* — drive every `Mappings.load` branch with temp-dir fixtures:
(a) `client.txt` present → parsed table; (b) `<id>.json` with no `client_mappings` key → identity;
(c) **no `<id>.json` at all → must NOT be identity** (today it wrongly is — pin the bug, then the fix);
(d) malformed `client.txt` → safe-mode/null. *why: the identity-conflation bug (G2) is the highest-
leverage mapping bug and is entirely uncovered. Adversarial verification confirmed no test exists.*

**`MappingsParseTest`** *(unit)* — write a tiny synthetic ProGuard file (a class header
`net.minecraft.client.Minecraft -> abc:`, member lines with and without the `start:end:` prefix, a
field line, a method line) to a temp dir and assert `obfClass/obfMethod/obfField` resolve. *why: the
parser (`Mappings.java:186-214`) and the `obf*` miss-throws are the most fragile untested code.*

**`CoreBindingsAreOnlyOverlayEssentialsTest`** *(contract)* — assert the set of `CORE`-grouped
`MemberRef`s equals the documented overlay-essential set, i.e. **no native `Button`/`EditBox`/widget
keys remain in CORE**. *why: prevents re-introducing dead bindings into the mandatory surface that
disables the whole UI on drift; becomes meaningful right after the Cluster-A deletion.*

**`NoOrphanFeatureGroupTest`** *(contract)* — assert every `FeatureGroup` is either `CORE` or the
`requiredGroup()` of some `Capability` (or on an explicit internal allowlist). *why: this would have
caught the orphan `HOVER` group and prevents a new one.*

**`EveryBindingReachableTest`** *(contract)* — for each `MemberRef` bound by `ModernProfile`, assert
it is read by a `MinecraftBridge` method that itself has a caller, or by a hook, or maps to a
`Capability`. *why: turns dead-binding detection into a build gate so the version surface cannot
silently grow back.*

**`LaunchSessionSecurityTest`** *(unit)* — set `sun.java.command` to a full realistic client command
including `--accessToken SECRET --xuid X --clientId C` alongside the safe args; assert none of the
secret substrings appear in any `Result` field. *why: converts the load-bearing "token never read"
guarantee from prose into a regression-protected invariant.*

### Tier 2 — core networking (currently 0% covered, all pure & easily testable)

**`NetworkApiContractTest`** *(contract/integration)* — `com.sun.net.httpserver.HttpServer` on
`127.0.0.1:0`; assert: a 200 JSON body deserializes to the DTO; a 4xx error envelope maps to
`ApiException` with the right code; `Authorization: Bearer` is attached only when a token exists and
**never** on bootstrap; invalid JSON maps to a parse error; 2xx empty body works for `Void`. *why:
`request()/handleResponse()/parseError()` (NetworkApiClient.java:245-301) is the trust boundary for
all server input and has zero coverage.*

**`SignalingDispatchTest`** *(contract)* — feed crafted JSON (one sample per `type`) to a
`SignalingClient` with a recording `ServerEventListener`; assert each event routes to the right
callback with correctly parsed UUIDs/DTOs, that unknown types are ignored, and that a missing required
field drops the event without crashing the listener loop. *why: 14-branch WS input boundary; mapping
drift silently drops events today (logged DEBUG only).*

**`NetworkConfigTest`** *(unit)* — `http://h:8080/` → `ws://h:8080`; `https://h` → `wss://h`; trailing
slash stripped; null/blank → `DEFAULT_BASE_URL`; pin the current non-`http(s)` passthrough (and assert
the validation behavior once added). *why: pure, high blast radius (drives every URL), untested.*

**`NetworkStatusWireTest`** *(property)* — `fromWire(wireValue()) == value` for every enum; `fromWire(null)`
and `fromWire(garbage)` → `OFFLINE`; `isInWorld()` true only for `IN_WORLD`/`JOINABLE`. *why: wire
contract with the service; a mismatch silently downgrades users to OFFLINE.*

**`NotificationLogTest`** *(unit)* — add > cap notifications, assert newest-first cap; add old-timestamp
entries, assert TTL eviction; `clear()` empties. *why: off-by-one in cap/TTL leaks memory or drops live
notifications.*

**`PresenceServiceStateTest`** *(unit)* — fake `NetworkApiClient` returning completed futures + an
authenticated session stub: `openWorld` sets world/lan-port/status; `closeWorld` clears; `start()` does
not schedule duplicate heartbeats. *why: volatile-field host state machine gates relay/advertising,
untested.*

**`RelayManagerCleanupTest`** *(unit)* — register several guest/host relays against fake suppliers,
`closeAll()`, assert each `close()` ran and the list is emptied; re-call `closeAll()` (idempotency).
*why: pins the `closers`-list growth finding so a fix is verifiable.*

### Tier 3 — agent runtime & instrumentation

**`AgentArgsConfigTest`** *(unit)* — `applyAsSystemProperties` must not overwrite a pre-set `-D`; assert
the real precedence (property > inline > env > default); values trimmed; unknown inline keys dropped
(and, after a fix, logged). *why: the documented precedence is wrong; pin the real one.*

**`LaunchSessionParseTest`** *(unit)* — undashed 32-hex `--uuid` normalizes to dashed canonical; already
dashed unchanged; malformed → define+assert the chosen behavior; **`--gameDir C:\Users\John Doe\.minecraft`
with a space** — write the *failing* test now and pin the truncation bug, then drive the fix. *why:
spaces in the Windows `.minecraft` path are common and currently truncate `gameDir`.*

**`HostControllerTest` / `JoinControllerTest`** *(unit, after extracting controllers from `AgentClient`)*
— with fake bridge predicates: auto-open-to-LAN fires exactly once per world and advertises on port
change; deferred Direct-Connect only fires at the menu; joined-world state clears only after enter-then-
leave. *why: the tick state machine encodes deadlock-avoidance invariants; extract `HostController`/
`JoinController` so they're testable with fakes (see agent-runtime findings).*

**`ScreenTransformerSmokeTest`** *(smoke)* — use ASM (already on the classpath) to synthesize fake target
classes whose method `name+descriptor` match a target map for `CLIENT_TICK`, `RENDER_OVERLAY`, and one
consume-guard (e.g. `mouseClicked → Z`); run `ScreenTransformer.transform`; then (a) reflect over the
returned bytes to assert the `INVOKESTATIC` to `LoontailHooks` was inserted, and (b) `defineClass` it
with a stub `LoontailHooks` and invoke it to prove the JVM verifier accepts the `F_SAME`/`IRETURN`
bytecode and that a consume-guard returning `true` short-circuits the original body. Also assert a
non-target class returns `null` (untouched) and a corrupt buffer for a target returns `null` (not
throw). *why: the hand-emitted consume-guard frame is the most verifier-sensitive code in the repo and
has no bytecode-level test today — needs no Minecraft and no `client.txt`.*

### Tier 4 — resources & consistency

**`LangParityTest`** *(mapping)* — load `en_us.json` + `ru_ru.json` from the classpath; assert identical
key sets both directions; assert `%s`/`%d` placeholder counts match per shared key; assert every
`NetworkStatus.translationKey()` resolves. *why: parity is currently correct only by luck (108==108)
and enforced only by a doc rule.*

**`LangDuplicateKeyTest`** *(unit)* — parse each lang JSON **line-by-line** (NOT via Gson, which dedupes)
and assert no top-level key appears twice. *why: Gson's `keySet()` hides duplicates — exactly how
`loontail.network.action.remove` got duplicated in both files (en_us.json lines 26 & 41).*

**`LangKeysReferencedInCodeExistTest`** *(contract)* — grep source for `Lang.t("loontail.network...")`
literals and assert each resolves to a real entry. *why: `Lang.t` falls back to the raw key on a miss,
so a typo shows the bare key in-game with no error.*

**`VersionMatrixTest`** *(mapping, after the matrix exists)* — parse the committed support matrix and
assert, for each `CORE-OK` entry, that re-resolving against its cached `client.txt` still yields CORE OK
and the recorded statuses. *why: makes "support 1.20.2+ and newer" evidence-backed and regression-proof.*

---

## Test-hygiene fixes (infrastructure)

- Give `run-tests.ps1` and `verify-versions.ps1` **separate** output dirs (`build/test-classes-offline`
  vs `build/test-classes-verify`) and argfiles so they can run concurrently without racing.
- Resolve `javac`/`java` from `$env:JAVA_HOME` (or PATH) with the hard-coded JDK path only as a
  fallback; fail with a clear message if missing. Toolchain only needs JDK 21+.
- Mapping/identity tests that use synthetic fixtures must never hit the network and must not SKIP;
  only real-`client.txt` tests SKIP when the baseline is absent.
