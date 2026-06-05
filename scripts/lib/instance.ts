import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync } from 'node:fs';
import path from 'node:path';
import {
  Loaders,
  type MinecraftKit,
  type ProgressEvent,
  asMinecraftVersionId,
} from '@loontail/minecraft-kit';

// Heavy, read-only-at-runtime install dirs shared across every client via a
// Windows directory junction (no admin, no multi-GB duplication).
export const SHARED_DIRS = ['assets', 'libraries', 'versions'] as const;

export const baseDirFor = (agentDir: string, version: string): string =>
  path.join(agentDir, 'tests', 'base', version);

export const clientDirFor = (agentDir: string, version: string, name: string): string =>
  path.join(agentDir, 'tests', 'clients', version, name);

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
 * Make sure the managed base instance for `version` is fully installed (client jar,
 * libraries, assets, logging config, and the manifest's Java runtime). A no-op once
 * the launch preflight passes, so re-runs are instant.
 */
export const ensureBaseInstalled = async (input: {
  readonly kit: MinecraftKit;
  readonly baseDir: string;
  readonly version: string;
  readonly onEvent?: (event: ProgressEvent) => void;
  readonly signal?: AbortSignal;
}): Promise<void> => {
  const { kit, baseDir, version, signal } = input;
  mkdirSync(baseDir, { recursive: true });
  const target = await kit.targets.resolve({
    id: `loontail-base-${version}`,
    directory: baseDir,
    minecraft: { version: asMinecraftVersionId(version) },
    loader: { type: Loaders.VANILLA },
  });
  const preflight = await kit.launch.preflight(target);
  if (preflight.ok) return;
  const plan = await kit.install.plan(target);
  await kit.install.run(plan, {
    ...(input.onEvent ? { onEvent: input.onEvent } : {}),
    ...(signal ? { signal } : {}),
  });
};

/**
 * Create a client's isolated game directory and junction its shared install dirs to
 * the base instance. Saves/options/logs stay local; assets/libraries/versions are shared.
 */
export const prepareClientDir = (input: {
  readonly agentDir: string;
  readonly version: string;
  readonly name: string;
  readonly baseDir: string;
}): string => {
  const dir = clientDirFor(input.agentDir, input.version, input.name);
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
