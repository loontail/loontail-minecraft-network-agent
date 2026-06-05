# Agent launch scripts

Launch one or more **vanilla** Minecraft clients — **any version** — with the Loontail
Network agent attached, using [`@loontail/minecraft-kit`](https://www.npmjs.com/package/@loontail/minecraft-kit).
Use it to exercise the agent end-to-end: friends, presence, hosting (Open to LAN), and
joining across several clients on one machine.

Vanilla is launched on purpose: an installed instance's `mods/` folder is ignored by
vanilla, so this tests the agent alone, in its primary target.

## Prerequisites

1. Install dependencies once (from the project root): `npm install`.
2. Build the agent jar: `npm run build:agent` (writes `build/libs/loontail-minecraft-network-agent-<version>.jar`).
3. The network service reachable (default `http://localhost:8080`); override with `--service`
   or `LOONTAIL_NETWORK_SERVICE_URL`. Offline test accounts join via the agent's dev mode,
   which is always on for these launches.

## Usage

```bash
# Two clients (LoontailHost, LoontailGuest) on the default version:
npm run launch

# Named clients (each gets a distinct, stable offline UUID):
npm run launch -- Alice Bob Charlie

# N auto-named clients on a specific version (host + guests):
npm run launch -- --version 1.21.9 --clients 3

# Any version — installed on demand into a managed base, then shared via junctions:
npm run launch -- --version 26.1 --clients 2

# Reuse an existing install instead of the managed base:
npm run launch -- --base "..\\.minecraft\\fabric-1.21.4-0.19.2-host"

# Print the composed java command without launching:
npm run launch -- --dry-run

# Point at a production service / tune memory / auto-stop after 60s:
npm run launch -- --service https://network.example.com --mem 3072 --timeout 60
```

| Flag | Default | Meaning |
|---|---|---|
| (positional) | `LoontailHost LoontailGuest` | client usernames |
| `--clients N` | — | launch N auto-named clients (host + N-1 guests) instead |
| `--version V` | `1.21.4` | Minecraft version (`--mc` is an alias) |
| `--service URL` | `http://localhost:8080` | network service base URL |
| `--base DIR` | managed `tests/base/<version>` | existing install to source the shared dirs/runtime from |
| `--mem MB` | `2048` | max heap per client |
| `--lang CODE` | system locale | agent UI/notification language (`en`, `ru`) |
| `--timeout SEC` | `0` (off) | auto-abort all clients after N seconds |
| `--dry-run` | off | print the java command, don't launch |

`Ctrl+C` aborts every launched client. Agent log lines (`[LoontailNetwork] …`) are
highlighted per client.

Run `npm run clean` to remove the generated `tests/base` and `tests/clients`.

## How isolation works

Each client gets its own game directory under `tests/clients/<version>/<username>/`
(`saves`, `options.txt`, `logs`, …) so several clients run side by side without clashing.
The heavy, read-only install dirs (`assets`, `libraries`, `versions`) are shared from a
single base instance via Windows **directory junctions** (no admin, no multi-GB copies),
and the JDK runtime is shared via `runtime.installRoot`. A managed base is installed once
per version into `tests/base/<version>/`; pass `--base` to reuse an existing install. All
generated dirs are git-ignored.

## What a successful run looks like

```
[LoontailHost]  launched (pid 35420)
[LoontailHost]  [LoontailNetwork] INFO Loontail Minecraft Network agent 0.3.0 starting (premain)
[LoontailHost]  [LoontailNetwork] INFO Service URL: http://localhost:8080
[LoontailHost]  [LoontailNetwork] INFO Bootstrapped against the network service
```

Each client's Loontail Network panel appears in the title and pause menus (no external
window). To test hosting → joining: in one client open a singleplayer world to LAN
(Esc → Open to LAN); the agent advertises it, and the other client can Join/Ask from its
in-game panel, then Direct Connect to the surfaced `127.0.0.1:<port>` address.
