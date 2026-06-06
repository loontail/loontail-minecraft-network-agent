# Contributing

## Setup

- JDK 21+ on `JAVA_HOME` or `PATH` (the canonical Gradle build and the JUnit suite need it).
- Node ≥ 20.11, npm 10+ (for the dev/launch/verify scripts under `scripts/`).

```bash
git clone <your-fork>
cd loontail-minecraft-network-agent
npm install
```

`npm install` installs the git hooks via husky's `prepare` script.

## Git hooks

| Hook | Runs |
|---|---|
| `commit-msg` | commitlint (Conventional Commits) |
| `pre-commit` | lint-staged (Biome on staged `scripts/`) + `npm run typecheck` |
| `pre-push` | `npm test` (launch-script unit tests) |

Don't bypass with `--no-verify` — CI runs the same checks.

## Commands

Everything runs through npm (cross-platform; the wrappers shell out to the JDK / Gradle wrapper):

| Command | What it does |
|---|---|
| `npm run build:gradle` | **Canonical** build — `gradlew shadowJar`, relocated + reproducible agent jar. |
| `npm run build:agent` | Deprecated offline `javac`/`jar` fallback (no relocation; never the shipped artifact). |
| `npm run test:gradle` | The JUnit 5 suite (`gradlew --offline test`). |
| `npm run verify:versions` | Cross-version capability report + regenerates `config/minecraft-versions.json`. |
| `npm run verify:nextgen` | Checks the 26.x profile against the real deobfuscated `client.jar`. |
| `npm run launch` | Launch one or more vanilla clients with the agent attached (see `scripts/README.md`). |
| `npm run typecheck` | `tsc --noEmit` against the strict tsconfig (scripts only). |
| `npm run lint` | `biome check ./scripts`. |
| `npm run lint:fix` | Apply safe Biome fixes to `./scripts`. |
| `npm run format` | Apply Biome formatting to `./scripts`. |
| `npm test` | Launch-script unit tests (`node:test`). |
| `npm run clean` | Remove the generated `tests/base` and `tests/clients`. |

Before opening a PR, the fast lane plus the JVM suite must pass:

```bash
npm run typecheck && npm run lint && npm test && npm run test:gradle
```

## Project conventions

Full rules: [`docs/code-and-test-guidelines.md`](./docs/code-and-test-guidelines.md). Highlights:

- **Biome only** — no ESLint. Accept lint gaps over reintroducing ESLint.
- **Default to no comments** — only a `// why` for a genuine workaround or hidden invariant
  (Java/TS alike). Rename helpers/constants so the intent is implicit.
- **TypeScript `private`** for class encapsulation — never `#`-prefixed fields.
- **No `any`** — narrow at the boundary.
- **Core stays Minecraft-free** — `com.loontail.network.core` imports nothing from the `agent`
  package (ADR-0006; CI enforces it). Version-specific names live behind `VersionProfile`/`MemberRef`.
- **Safe mode is sacred** — the agent must never crash Minecraft; wrap so a failure disables only
  the affected feature.
- **No bumping a dep without refreshing the lockfile** — edit `package.json`, then
  `npm install` (or `--package-lock-only`) and commit `package-lock.json`.

The version-support model and the "add Minecraft version X" runbook live in
[`docs/versioning-and-mappings.md`](./docs/versioning-and-mappings.md); the test layout in
[`docs/testing-guide.md`](./docs/testing-guide.md).

## Commit & PR

[Conventional Commits](https://www.conventionalcommits.org/), enforced by `commit-msg`:

```
<type>[scope][!]: <description>
```

Allowed types: `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`, `ci`,
`chore`, `revert`. Suffix with `!` for breaking changes.

```
feat: add NextGen26 player-face extractor binding
fix(relay): close the loopback socket on guest abort
feat!: rename loontail.network.serviceUrl to loontail.network.service
```

- One logical change per PR.
- Update the matching doc under `docs/` when observable behaviour changes.
- A change to the shipped jar's contents must regenerate `docs/build/jar-entries.golden.txt`
  (the CI parity gate diffs against it).

## Reporting bugs

Open an issue with the bug template: Minecraft version, loader, the full `-javaagent`/`-D` flags,
JDK version, agent jar version, and the `[LoontailNetwork] …` log (run with
`-Dloontail.network.debug=true` for stack traces). Tokens/secrets are never logged, so the
output is safe to share.

## Asking before writing

For a new Capability, a new version profile, or a new JVM property / agent arg, open an issue
first to align on scope.
