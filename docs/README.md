# Docs index

The source of truth for this repository is, in order:

1. The top-level [`../README.md`](../README.md) — accurate, code-verified description of what
   the agent does, how the in-game UI works, the version-support model, and how to build/run it.
2. The code under `src/main/java/com/loontail/network` and the tests under `src/test/java`.
3. [`refactor/`](./refactor/) — the design set the global refactor was executed against and which
   the current code now implements:
   [`ARCHITECTURE-TARGET.md`](./refactor/ARCHITECTURE-TARGET.md) (the live architecture reference),
   [`ADRS.md`](./refactor/ADRS.md) (every decision with rationale), and
   [`BACKLOG.md`](./refactor/BACKLOG.md) (the wave-by-wave delivery plan).

The top-level `README.md` is **not** stale. (An earlier docs pass claimed it described a UI that no
longer shipped; that claim was itself outdated and has been removed — the README was rewritten and is
verified against source.)

## In this directory

- [`architecture.md`](./architecture.md) — concise overview of the **implemented** architecture
  (the four logical modules, the ports, the composition root). Points at
  [`refactor/ARCHITECTURE-TARGET.md`](./refactor/ARCHITECTURE-TARGET.md) for the full reference.
- [`versioning-and-mappings.md`](./versioning-and-mappings.md) — how Minecraft versions are added,
  the Mojang mappings **licensing** reality (you cannot commit raw `client.txt`), the storage model
  (matrix + gitignored cache + derived slice), the 2026 de-obfuscation cliff, and the
  `MappingProvider`/`MappingTable` split + integrity controls.
- [`testing-guide.md`](./testing-guide.md) — how the JUnit 5 suite is laid out (tags, seams, the
  loopback/contract tests) and how to add a test.
- [`code-and-test-guidelines.md`](./code-and-test-guidelines.md) — architecture/style/version rules +
  the test strategy.
- [`audit-2026-06-05-agent.md`](./audit-2026-06-05-agent.md) — the most recent total code audit
  (the source of the refactor backlog).
- [`build/jar-entries.golden.txt`](./build/jar-entries.golden.txt) — the committed jar entry-list
  golden the CI parity gate diffs against.

## Archived history

[`archive/`](./archive/) holds the **2026-06-02** audit set, kept for provenance only. It describes
the **pre-refactor** codebase and prescribes a cleanup that has since been executed in full; do not
treat any of it as current:

- `architecture.md` — the pre-refactor architecture snapshot (superseded by `../architecture.md`
  and `refactor/ARCHITECTURE-TARGET.md`).
- `audit-2026-06-02-claude.md`, `agent-architecture-audit.md` — the 2026-06-02 audits (superseded by
  `audit-2026-06-05-agent.md`).
- `dead-code-inventory.md` — a dead-symbol list whose Cluster A/B/C entries no longer exist.
- `claude-refactor-prompt-v2.md` — the completed driver prompt for the 2026-06-02 cleanup.
