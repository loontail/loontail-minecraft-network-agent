# Docs index

Two audit passes produced these docs. **Codex** wrote the first three; **Claude (Opus)** added the rest
on 2026-06-02 to go deeper, verify the claims with exact `file:line` evidence, research the Mojang
mappings license + 2026 Minecraft versioning reality, and turn the findings into actionable plans.

## Start here

- **`architecture.md`** — accurate, code-verified architecture of the agent **as it is today**. Read
  this first; the top-level `README.md` describes a UI that no longer ships.
- **`audit-2026-06-02-claude.md`** — severity-ranked findings + sequenced roadmap (Claude).
- **`agent-architecture-audit.md`** — the original audit (Codex).

## Acting on it

- **`claude-refactor-prompt-v2.md`** — the master prompt to drive the refactor/cleanup, in verified
  phases.
- **`dead-code-inventory.md`** — exact dead symbols, adversarially confirmed, with deletion order.
- **`versioning-and-mappings.md`** — how versions are added, the mappings **licensing** reality (you
  cannot commit raw `client.txt`), the storage model (matrix + gitignored cache + derived slice), the
  2026 de-obfuscation cliff, and the evidence-driven redesign + runbook.

## Conventions & tests

- **`code-and-test-guidelines.md`** — architecture/style/version rules + test strategy (Codex).
- **`testing-guide.md`** — how to write a test in the home-grown runner + the prioritized backlog with
  sketches (Claude).

## One-paragraph summary

The design is sound (clean `core/` boundary; a real stable-key → per-version-binding seam). The
highest-leverage issues: (1) ~14 **dead** native-widget bindings are `CORE`, so a future-version drift
can disable the whole UI for no reason — delete them to roughly halve the mandatory surface;
(2) `Mappings.load` treats "mappings unavailable" (incl. a download failure) the same as "deobfuscated
runtime" — make it a typed result and gate identity on version ≥ 26.1; (3) make the cross-version
verifier authoritative (committed matrix + CI gate) so "supports 1.20.2+" becomes evidence, not a claim.
Then split the two oversized classes, add the missing core/agent/transformer tests, and fix the stale
README + build hygiene.
