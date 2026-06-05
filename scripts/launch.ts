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
  type LaunchSession,
  Loaders,
  MinecraftKit,
  type ProgressEvent,
  asMinecraftVersionId,
} from '@loontail/minecraft-kit';
import { agentJvmArgs, findAgentJar } from './lib/agent.js';
import { resolveClientNames } from './lib/identities.js';
import {
  baseDirFor,
  ensureBaseInstalled,
  prepareClientDir,
  runtimeRootFor,
} from './lib/instance.js';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const AGENT_DIR = path.resolve(SCRIPT_DIR, '..');

type Options = {
  version: string;
  service: string;
  base?: string;
  mem: number;
  timeout: number;
  lang?: string;
  dryRun: boolean;
  names: string[];
  clients?: number;
};

const requireValue = (argv: readonly string[], index: number, flag: string): string => {
  const value = argv[index];
  if (value === undefined) throw new Error(`Missing value for ${flag}`);
  return value;
};

const parseArgs = (argv: readonly string[]): Options => {
  const options: Options = {
    version: '1.21.4',
    service: process.env.LOONTAIL_NETWORK_SERVICE_URL ?? 'http://localhost:8080',
    mem: 2048,
    timeout: 0,
    dryRun: false,
    names: [],
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === undefined) continue;
    switch (arg) {
      case '--version':
      case '--mc':
        options.version = requireValue(argv, ++i, arg);
        break;
      case '--service':
        options.service = requireValue(argv, ++i, arg);
        break;
      case '--base':
        options.base = path.resolve(requireValue(argv, ++i, arg));
        break;
      case '--mem':
        options.mem = Number(requireValue(argv, ++i, arg));
        break;
      case '--timeout':
        options.timeout = Number(requireValue(argv, ++i, arg));
        break;
      case '--lang':
        options.lang = requireValue(argv, ++i, arg);
        break;
      case '--clients':
        options.clients = Number(requireValue(argv, ++i, arg));
        break;
      case '--dry-run':
        options.dryRun = true;
        break;
      default:
        if (arg.startsWith('--')) throw new Error(`Unknown flag: ${arg}`);
        options.names.push(arg);
    }
  }
  return options;
};

const quoteCommand = (parts: readonly string[]): string =>
  parts.map((part) => (/\s/.test(part) ? `"${part}"` : part)).join(' ');

const onClientEvent = (name: string, event: ProgressEvent): void => {
  if (event.type === EventTypes.LAUNCH_STDOUT || event.type === EventTypes.LAUNCH_STDERR) {
    const line = event.line;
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
  const options = parseArgs(process.argv.slice(2));
  const { version } = options;
  const names = resolveClientNames(options.names, options.clients);
  const agentJar = findAgentJar(AGENT_DIR);
  const baseDir = options.base ?? baseDirFor(AGENT_DIR, version);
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

  if (!options.base) {
    console.log(`Ensuring base install for ${version} (downloads on first run)...`);
    let downloads = 0;
    await ensureBaseInstalled({
      kit,
      baseDir,
      version,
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

  const sessions: { name: string; session: LaunchSession }[] = [];

  const launchClient = async (name: string): Promise<void> => {
    const directory = prepareClientDir({ agentDir: AGENT_DIR, version, name, baseDir });
    const target = await kit.targets.resolve({
      id: `loontail-agent-${version}-${name}`,
      directory,
      minecraft: { version: asMinecraftVersionId(version) },
      loader: { type: Loaders.VANILLA },
      // Reuse the base instance's already-installed Java runtime.
      runtime: { installRoot: runtimeRootFor(baseDir) },
    });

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
      const cmd = [
        composition.javaPath,
        ...composition.jvmArgs,
        composition.mainClass,
        ...composition.gameArgs,
      ];
      console.log(`[${name}] ${quoteCommand(cmd)}\n`);
      return;
    }

    const session = kit.launch.run(composition, {
      onEvent: (event) => onClientEvent(name, event),
    });
    sessions.push({ name, session });
    console.log(`[${name}] launched (pid ${session.pid})`);
    await session.exited;
  };

  process.on('SIGINT', () => {
    console.log('\nAborting all clients...');
    for (const { session } of sessions) session.abort('user-interrupt');
  });

  if (options.timeout > 0) {
    setTimeout(() => {
      console.log(`\nTimeout (${options.timeout}s) reached — aborting all clients...`);
      for (const { session } of sessions) session.abort('timeout');
    }, options.timeout * 1000).unref();
  }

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
