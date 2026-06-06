import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, rmSync } from 'node:fs';
import path from 'node:path';
import {
  Loaders,
  type MinecraftKit,
  type ProgressEvent,
  type TargetLoaderInput,
  VersionPreference,
  asMinecraftVersionId,
} from '@loontail/minecraft-kit';
import type { LoaderName } from './args.js';
import { download, sha1 } from './mojang.js';

// Heavy, read-only-at-runtime install dirs shared across every client via a
// Windows directory junction (no admin, no multi-GB duplication).
export const SHARED_DIRS = ['assets', 'libraries', 'versions'] as const;

/** The minecraft-kit loader spec for a launch loader (latest Fabric / recommended Forge build). */
export const loaderInput = (loader: LoaderName): TargetLoaderInput => {
  switch (loader) {
    case 'fabric':
      return { type: Loaders.FABRIC, preference: VersionPreference.LATEST };
    case 'forge':
      return { type: Loaders.FORGE, preference: VersionPreference.RECOMMENDED };
    default:
      return { type: Loaders.VANILLA };
  }
};

// A base instance is keyed by (version, loader): a Fabric install carries different libraries/
// versions than vanilla, so each combination gets its own shared base (and its own runtime).
const baseKey = (version: string, loader: LoaderName): string => `${version}-${loader}`;

export const baseDirFor = (agentDir: string, version: string, loader: LoaderName): string =>
  path.join(agentDir, 'tests', 'base', baseKey(version, loader));

export const clientDirFor = (
  agentDir: string,
  version: string,
  loader: LoaderName,
  name: string,
): string => path.join(agentDir, 'tests', 'clients', baseKey(version, loader), name);

/** The runtime install root every client shares with the base instance. */
export const runtimeRootFor = (baseDir: string): string => path.join(baseDir, 'runtime');

const ensureJunction = (link: string, target: string): void => {
  if (existsSync(link)) return;
  const result = spawnSync('cmd', ['/c', 'mklink', '/J', link, target], { stdio: 'pipe' });
  if (result.status !== 0) {
    throw new Error(
      `Could not create junction ${link} -> ${target}: ${result.stderr?.toString().trim()}`,
    );
  }
};

/**
 * Make sure the managed base instance for (version, loader) is fully installed (client jar,
 * libraries, assets, the loader's profile/libraries, and the manifest's Java runtime). A no-op
 * once the launch preflight passes, so re-runs are instant.
 */
export const ensureBaseInstalled = async (input: {
  readonly kit: MinecraftKit;
  readonly baseDir: string;
  readonly version: string;
  readonly loader: LoaderName;
  readonly onEvent?: (event: ProgressEvent) => void;
  readonly signal?: AbortSignal;
}): Promise<void> => {
  const { kit, baseDir, version, loader, signal } = input;
  mkdirSync(baseDir, { recursive: true });
  const target = await kit.targets.resolve({
    id: `loontail-base-${baseKey(version, loader)}`,
    directory: baseDir,
    minecraft: { version: asMinecraftVersionId(version) },
    loader: loaderInput(loader),
  });
  const preflight = await kit.launch.preflight(target);
  if (!preflight.ok) {
    const plan = await kit.install.plan(target);
    await kit.install.run(plan, {
      ...(input.onEvent ? { onEvent: input.onEvent } : {}),
      ...(signal ? { signal } : {}),
    });
  }
  // Pre-warm the agent's mapping cache so the in-game overlay is up on the FIRST launch (the agent
  // itself never blocks the game window on this download, so cold-cache launches would otherwise
  // show no UI until the next run). Idempotent; runs even when Minecraft was already installed.
  await ensureMappingsCached(baseDir, version);
};

type ClientMappings = { readonly url: string; readonly sha1?: string };
type LocalVersionMeta = { readonly downloads?: { readonly client_mappings?: ClientMappings } };

/**
 * Cache Mojang's official `client.txt` mappings next to the version jar
 * (`<baseDir>/versions/<version>/client.txt`) — the exact path the agent reads. No-op when already
 * cached, when the version metadata is absent, or when the version ships no `client_mappings` (the
 * deobfuscated 26.x era, where the agent uses an identity table and the overlay needs no download).
 */
export const ensureMappingsCached = async (baseDir: string, version: string): Promise<void> => {
  const versionDir = path.join(baseDir, 'versions', version);
  const clientTxt = path.join(versionDir, 'client.txt');
  if (existsSync(clientTxt)) return;
  const versionJson = path.join(versionDir, `${version}.json`);
  if (!existsSync(versionJson)) return;
  let mappings: ClientMappings | undefined;
  try {
    const meta = JSON.parse(readFileSync(versionJson, 'utf8')) as LocalVersionMeta;
    mappings = meta.downloads?.client_mappings;
  } catch {
    return;
  }
  if (mappings?.url === undefined) return;
  await download(mappings.url, clientTxt);
  if (mappings.sha1 !== undefined && sha1(clientTxt) !== mappings.sha1) {
    rmSync(clientTxt, { force: true });
    throw new Error(`mappings SHA-1 mismatch for ${version}`);
  }
};

/**
 * Create a client's isolated game directory and junction its shared install dirs to the
 * (version, loader) base. Saves/options/logs stay local; assets/libraries/versions are shared.
 */
export const prepareClientDir = (input: {
  readonly agentDir: string;
  readonly version: string;
  readonly loader: LoaderName;
  readonly name: string;
  readonly baseDir: string;
}): string => {
  const dir = clientDirFor(input.agentDir, input.version, input.loader, input.name);
  mkdirSync(dir, { recursive: true });
  for (const shared of SHARED_DIRS) {
    const source = path.join(input.baseDir, shared);
    if (!existsSync(source)) {
      throw new Error(`Shared dir missing in base instance: ${source}`);
    }
    ensureJunction(path.join(dir, shared), source);
  }
  return dir;
};
