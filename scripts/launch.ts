// Launch one or more Minecraft clients (any version) with the Loontail Network agent
// attached, using @loontail/minecraft-kit. Each client gets its own isolated game
// directory (saves/options/logs); the heavy install dirs (assets/libraries/versions) and
// the Java runtime are shared from a single base instance via Windows junctions. A managed
// base is installed on demand under tests/base/<version>, or point --base at an existing
// .minecraft instance. Vanilla is launched on purpose — it ignores any installed mods/, so
// this exercises the agent alone, its primary target.
//
//   npm run launch -- --version 1.21.4 --clients 3
//   npm run launch -- Alice Bob Charlie
//   npm run launch -- --version 26.1 --clients 2
//   npm run launch -- --base "..\\.minecraft\\fabric-1.21.4-0.19.2-host"
//   npm run launch -- --dry-run
//
// Ctrl+C aborts every launched client.

import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';
import {
  AuthModes,
  EventTypes,
  Loaders,
  MinecraftKit,
  type ProgressEvent,
  asMinecraftVersionId,
} from '@loontail/minecraft-kit';
import { agentJvmArgs, findAgentJar } from './lib/agent.js';
import { HELP_TEXT, type LaunchArgs, parseLaunchArgs } from './lib/args.js';
import { resolveClientNames } from './lib/identities.js';
import {
  baseDirFor,
  ensureBaseInstalled,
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

const main = async (): Promise<void> => {
  const parsed = parseLaunchArgs(process.argv.slice(2));
  if (parsed.kind === 'help') {
    console.log(HELP_TEXT);
    return;
  }
  const options: LaunchArgs = parsed.args;
  const { version } = options;
  const names = resolveClientNames(options.names, options.clients);
  const agentJar = findAgentJar(AGENT_DIR);
  if (!options.dryRun) assertAgentJarManifest(agentJar);
  const baseDir = options.base ? path.resolve(options.base) : baseDirFor(AGENT_DIR, version);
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
  console.log(`  mc:      ${version} (vanilla)`);
  console.log(`  base:    ${baseDir} ${options.base ? '(provided)' : '(managed)'}`);
  console.log(`  clients: ${names.join(', ')}`);
  console.log('');

  const kit = new MinecraftKit();

  // One controller for Ctrl+C, combined with --timeout, threaded through every long await
  // (base install + each launch) so an interrupt before a client spawns still aborts it.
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

  if (!options.base) {
    console.log(`Ensuring base install for ${version} (downloads on first run)...`);
    let downloads = 0;
    await ensureBaseInstalled({
      kit,
      baseDir,
      version,
      signal: launchSignal,
      onEvent: (event) => {
        if (event.type === EventTypes.INSTALL_PHASE_CHANGED) {
          console.log(`  [install] phase: ${event.phase}`);
        } else if (event.type === EventTypes.DOWNLOAD_COMPLETED) {
          downloads++;
          if (downloads % 50 === 0) console.log(`  [install] ${downloads} files...`);
        }
      },
    });
    console.log('Base install ready.\n');
  }

  const launchClient = async (name: string): Promise<void> => {
    if (launchSignal.aborted) return;
    const directory = prepareClientDir({ agentDir: AGENT_DIR, version, name, baseDir });
    const target = await kit.targets.resolve({
      id: `loontail-agent-${version}-${name}`,
      directory,
      minecraft: { version: asMinecraftVersionId(version) },
      loader: { type: Loaders.VANILLA },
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
      console.log(`[${name}] ${quoteCommand(argv)}\n`);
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

  const results = await Promise.allSettled(names.map((name) => launchClient(name)));
  for (const result of results) {
    if (result.status === 'rejected') console.error('launch error:', result.reason);
  }
  if (!options.dryRun) console.log('All clients have exited.');
};

main().catch((error: unknown) => {
  console.error(error instanceof Error ? error.message : error);
  process.exit(1);
});
