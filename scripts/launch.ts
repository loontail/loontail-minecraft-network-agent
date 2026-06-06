// Launch one or more Minecraft clients with the Loontail Network agent attached, using
// @loontail/minecraft-kit. Each client can run its own Minecraft version AND mod loader
// (vanilla / fabric / forge), so you can exercise the agent's join/invite compatibility gate
// end-to-end — e.g. a Fabric host next to a vanilla guest, or two clients on different versions.
//
// Each client gets its own isolated game directory (saves/options/logs); the heavy install dirs
// (assets/libraries/versions) and the Java runtime are shared from a per-(version, loader) base
// instance via Windows junctions. A managed base is installed on demand under
// tests/base/<version>-<loader>, or point --base at an existing .minecraft instance (which then
// serves every client; per-client version/loader are ignored).
//
//   npm run launch -- --clients 3
//   npm run launch -- Host@1.21.4:fabric Guest@1.21.4:vanilla   (different loaders)
//   npm run launch -- Host@1.21.4 Guest@1.21.5                  (different versions)
//   npm run launch -- --loader fabric Alice Bob                 (both Fabric, default version)
//   npm run launch -- --dry-run
//
// Ctrl+C aborts every launched client.

import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';
import {
  AuthModes,
  EventTypes,
  MinecraftKit,
  type ProgressEvent,
  asMinecraftVersionId,
} from '@loontail/minecraft-kit';
import { agentJvmArgs, findAgentJar } from './lib/agent.js';
import { HELP_TEXT, type LaunchArgs, parseLaunchArgs } from './lib/args.js';
import { type ResolvedClient, resolveClients } from './lib/identities.js';
import {
  baseDirFor,
  ensureBaseInstalled,
  loaderInput,
  prepareClientDir,
  runtimeRootFor,
} from './lib/instance.js';
import { ReadinessScanner, assertAgentJarManifest, assertDryRunCommand } from './lib/smoke.js';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const AGENT_DIR = path.resolve(SCRIPT_DIR, '..');

const quoteCommand = (parts: readonly string[]): string =>
  parts.map((part) => (/\s/.test(part) ? `"${part}"` : part)).join(' ');

const onClientEvent = (name: string, scanner: ReadinessScanner, event: ProgressEvent): void => {
  if (event.type === EventTypes.LAUNCH_STDOUT || event.type === EventTypes.LAUNCH_STDERR) {
    const line = event.line;
    scanner.observe(line);
    if (line.includes('[LoontailNetwork]')) {
      console.log(`[${name}] \x1b[36m${line}\x1b[0m`);
    } else if (/error|exception|crash/i.test(line)) {
      console.log(`[${name}] ${line}`);
    }
  } else if (event.type === EventTypes.LAUNCH_EXITED) {
    console.log(`[${name}] exited (code ${event.code ?? '?'})`);
  }
};

/** Distinct (version, loader) base instances to install, keyed so each is installed once. */
const distinctBases = (clients: readonly ResolvedClient[]): ResolvedClient[] => {
  const seen = new Map<string, ResolvedClient>();
  for (const client of clients) {
    seen.set(`${client.version}-${client.loader}`, client);
  }
  return [...seen.values()];
};

const main = async (): Promise<void> => {
  const parsed = parseLaunchArgs(process.argv.slice(2));
  if (parsed.kind === 'help') {
    console.log(HELP_TEXT);
    return;
  }
  const options: LaunchArgs = parsed.args;
  // With a provided --base, every client runs that one instance, so per-client version/loader are
  // forced to the global defaults (the base's actual content is the user's responsibility).
  const resolved = resolveClients(options.names, options.clients, options.version, options.loader);
  const clients: ResolvedClient[] = options.base
    ? resolved.map((client) => ({ ...client, version: options.version, loader: options.loader }))
    : resolved;

  const providedBase = options.base ? path.resolve(options.base) : undefined;
  const baseFor = (client: ResolvedClient): string =>
    providedBase ?? baseDirFor(AGENT_DIR, client.version, client.loader);

  const agentJar = findAgentJar(AGENT_DIR);
  if (!options.dryRun) assertAgentJarManifest(agentJar);
  const extraJvmArgs = agentJvmArgs({
    jar: agentJar,
    serviceUrl: options.service,
    devMode: true,
    debug: true,
    ...(options.lang ? { lang: options.lang } : {}),
  });

  console.log('Loontail Network agent — multi-client launcher');
  console.log(`  agent:   ${agentJar}`);
  console.log(`  service: ${options.service}`);
  console.log(`  base:    ${providedBase ? `${providedBase} (provided)` : 'managed'}`);
  console.log('  clients:');
  for (const client of clients) {
    console.log(`    ${client.name} — ${client.version} (${client.loader})`);
  }
  console.log('');

  const kit = new MinecraftKit();

  // One controller for Ctrl+C, combined with --timeout, threaded through every long await
  // (base installs + each launch) so an interrupt before a client spawns still aborts it.
  const interrupt = new AbortController();
  const launchSignal: AbortSignal =
    options.timeout > 0
      ? AbortSignal.any([interrupt.signal, AbortSignal.timeout(options.timeout * 1000)])
      : interrupt.signal;
  process.on('SIGINT', () => {
    console.log('\nAborting all clients...');
    interrupt.abort('user-interrupt');
  });
  launchSignal.addEventListener(
    'abort',
    () => {
      if (interrupt.signal.aborted) return;
      console.log(`\nTimeout (${options.timeout}s) reached — aborting all clients...`);
    },
    { once: true },
  );

  if (!providedBase) {
    for (const base of distinctBases(clients)) {
      const label = `${base.version} (${base.loader})`;
      console.log(`Ensuring base install for ${label} (downloads on first run)...`);
      let downloads = 0;
      await ensureBaseInstalled({
        kit,
        baseDir: baseDirFor(AGENT_DIR, base.version, base.loader),
        version: base.version,
        loader: base.loader,
        signal: launchSignal,
        onEvent: (event) => {
          if (event.type === EventTypes.INSTALL_PHASE_CHANGED) {
            console.log(`  [${label}] phase: ${event.phase}`);
          } else if (event.type === EventTypes.DOWNLOAD_COMPLETED) {
            downloads++;
            if (downloads % 50 === 0) console.log(`  [${label}] ${downloads} files...`);
          }
        },
      });
      console.log(`Base ready: ${label}.`);
    }
    console.log('');
  }

  const launchClient = async (client: ResolvedClient): Promise<void> => {
    if (launchSignal.aborted) return;
    const { name, version, loader } = client;
    const baseDir = baseFor(client);
    const directory = prepareClientDir({ agentDir: AGENT_DIR, version, loader, name, baseDir });
    const target = await kit.targets.resolve({
      id: `loontail-agent-${version}-${loader}-${name}`,
      directory,
      minecraft: { version: asMinecraftVersionId(version) },
      loader: loaderInput(loader),
      // Reuse the base instance's already-installed Java runtime.
      runtime: { installRoot: runtimeRootFor(baseDir) },
    });

    if (launchSignal.aborted) return;
    const preflight = await kit.launch.preflight(target);
    if (!preflight.ok) {
      console.error(
        `[${name}] cannot launch — missing files:\n  ${preflight.missing.join('\n  ')}`,
      );
      return;
    }

    const composition = await kit.launch.compose(target, {
      auth: { mode: AuthModes.OFFLINE, username: name },
      memory: { maxMb: options.mem },
      launcherName: 'LoontailNetworkAgentTest',
      launcherVersion: '0.3.0',
      extraJvmArgs,
    });

    if (options.dryRun) {
      const argv = assertDryRunCommand(composition, agentJar);
      console.log(`[${name}] (${version}/${loader}) ${quoteCommand(argv)}\n`);
      return;
    }

    if (launchSignal.aborted) return;
    const scanner = new ReadinessScanner();
    const session = kit.launch.run(composition, {
      signal: launchSignal,
      onEvent: (event) => onClientEvent(name, scanner, event),
    });
    console.log(`[${name}] launched (pid ${session.pid})`);
    const exit = await session.exited;
    if (exit.aborted) console.log(`[${name}] aborted`);
    else if (!scanner.ready && scanner.failure !== undefined) {
      console.error(`[${name}] never reached ready — first failure: ${scanner.failure}`);
    }
  };

  const results = await Promise.allSettled(clients.map((client) => launchClient(client)));
  for (const result of results) {
    if (result.status === 'rejected') console.error('launch error:', result.reason);
  }
  if (!options.dryRun) console.log('All clients have exited.');
};

main().catch((error: unknown) => {
  console.error(error instanceof Error ? error.message : error);
  process.exit(1);
});
