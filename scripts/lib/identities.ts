import type { ClientSpec, LoaderName } from './args.js';

const DEFAULT_NAMES = ['LoontailHost', 'LoontailGuest'];

/** A client ready to launch: its name and the resolved (version, loader) it runs. */
export type ResolvedClient = {
  readonly name: string;
  readonly version: string;
  readonly loader: LoaderName;
};

const autoNames = (count: number): string[] =>
  Array.from({ length: count }, (_, index) =>
    index === 0 ? 'LoontailHost' : `LoontailGuest${index}`,
  );

/**
 * Resolve the clients to launch. Explicit positional specs win; otherwise `--clients N` yields one
 * host + (N-1) guests; otherwise the two defaults. Each spec's missing version/loader is filled from
 * the global `--version` / `--loader` defaults. Each distinct username maps to a stable offline UUID
 * inside minecraft-kit, so identities (and their friendships) persist across runs.
 */
export const resolveClients = (
  specs: readonly ClientSpec[],
  count: number | undefined,
  defaultVersion: string,
  defaultLoader: LoaderName,
): ResolvedClient[] => {
  const base: readonly ClientSpec[] =
    specs.length > 0
      ? specs
      : (count !== undefined && count > 0 ? autoNames(count) : DEFAULT_NAMES).map((name) => ({
          name,
        }));
  return base.map((spec) => ({
    name: spec.name,
    version: spec.version ?? defaultVersion,
    loader: spec.loader ?? defaultLoader,
  }));
};
