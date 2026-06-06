import process from 'node:process';
import { parseArgs } from 'node:util';

/** The mod loaders the launch harness can install + run (the subset minecraft-kit supports). */
export type LoaderName = 'vanilla' | 'fabric' | 'forge';

export const LOADER_NAMES: readonly LoaderName[] = ['vanilla', 'fabric', 'forge'];

/**
 * One requested client from the positional args: a name with an optional per-client Minecraft
 * version and mod loader (`Name`, `Name@1.21.5`, `Name:fabric`, `Name@1.21.5:fabric`). Missing
 * fields fall back to the global `--version` / `--loader` defaults when resolved.
 */
export type ClientSpec = {
  readonly name: string;
  readonly version?: string;
  readonly loader?: LoaderName;
};

export type LaunchArgs = {
  readonly version: string;
  readonly loader: LoaderName;
  readonly service: string;
  readonly base?: string;
  readonly mem: number;
  readonly timeout: number;
  readonly lang?: string;
  readonly dryRun: boolean;
  readonly names: ClientSpec[];
  readonly clients?: number;
};

export type ParseResult =
  | { readonly kind: 'run'; readonly args: LaunchArgs }
  | { readonly kind: 'help' };

export class ArgError extends Error {}

const DEFAULT_VERSION = '1.21.4';
const DEFAULT_LOADER: LoaderName = 'vanilla';
const DEFAULT_SERVICE = 'http://localhost:8080';
const DEFAULT_MEM = 2048;
const DEFAULT_TIMEOUT = 0;

export const HELP_TEXT = `Launch one or more Minecraft clients with the Loontail Network agent attached.

Usage:
  npm run launch -- [options] [client...]

A client is a name with an optional per-client version and loader:
  Name                 default version + loader
  Name@1.21.5          that version, default loader
  Name:fabric          default version, that loader
  Name@1.21.5:fabric   that version + loader

Use heterogeneous clients to exercise the agent's compatibility gate, e.g.:
  npm run launch -- Host@1.21.4:fabric Guest@1.21.4:vanilla   (different loaders)
  npm run launch -- Host@1.21.4 Guest@1.21.5                  (different versions)

Options:
  --version, --mc <id>   Default Minecraft version (default: ${DEFAULT_VERSION}).
  --loader <name>        Default mod loader: vanilla | fabric | forge (default: ${DEFAULT_LOADER}).
  --service <url>        Network service base URL (default: $LOONTAIL_NETWORK_SERVICE_URL
                         or ${DEFAULT_SERVICE}).
  --base <dir>           Use an existing .minecraft instance for every client instead of a
                         managed base (per-client version/loader are ignored).
  --mem <mb>             Max heap in MiB, integer >= 512 (default: ${DEFAULT_MEM}).
  --clients <n>          Launch N auto-named clients (host + N-1 guests), integer >= 1.
  --timeout <s>          Abort all clients after N seconds, integer >= 0; 0 disables.
  --lang <code>          Force the agent UI language (e.g. en_us, ru_ru).
  --dry-run              Print the assembled launch command without spawning.
  --help, -h             Show this help and exit.

Positional clients override --clients; each name maps to a stable offline identity.`;

const FLAG_PREFIX = '--';

export const parsePositiveInt = (
  flag: string,
  raw: string,
  opts: { readonly min: number },
): number => {
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) {
    throw new ArgError(`${flag} expects a non-negative integer, got "${raw}"`);
  }
  const value = Number(trimmed);
  if (!Number.isSafeInteger(value)) {
    throw new ArgError(`${flag} value is out of range: "${raw}"`);
  }
  if (value < opts.min) {
    throw new ArgError(`${flag} must be >= ${opts.min}, got ${value}`);
  }
  return value;
};

export const parseLoaderName = (flag: string, raw: string): LoaderName => {
  const value = raw.trim().toLowerCase();
  if (!(LOADER_NAMES as readonly string[]).includes(value)) {
    throw new ArgError(`${flag} must be one of ${LOADER_NAMES.join(' | ')}, got "${raw}"`);
  }
  return value as LoaderName;
};

/** Parse a single positional `Name[@version][:loader]` token into a {@link ClientSpec}. */
export const parseClientSpec = (token: string): ClientSpec => {
  let rest = token;
  let loader: LoaderName | undefined;
  const colon = rest.indexOf(':');
  if (colon >= 0) {
    loader = parseLoaderName('loader', rest.slice(colon + 1));
    rest = rest.slice(0, colon);
  }
  let version: string | undefined;
  const at = rest.indexOf('@');
  if (at >= 0) {
    version = rest.slice(at + 1).trim();
    if (version === '') throw new ArgError(`empty version in client "${token}"`);
    rest = rest.slice(0, at);
  }
  const name = rest.trim();
  if (name === '') throw new ArgError(`empty client name in "${token}"`);
  return { name, ...(version ? { version } : {}), ...(loader ? { loader } : {}) };
};

const requireValue = (flag: string, value: string | undefined): string => {
  if (value === undefined) throw new ArgError(`Missing value for ${flag}`);
  if (value.startsWith(FLAG_PREFIX)) {
    throw new ArgError(`Missing value for ${flag} (got the flag "${value}")`);
  }
  return value;
};

const OPTION_SPEC = {
  version: { type: 'string' },
  mc: { type: 'string' },
  loader: { type: 'string' },
  service: { type: 'string' },
  base: { type: 'string' },
  mem: { type: 'string' },
  clients: { type: 'string' },
  timeout: { type: 'string' },
  lang: { type: 'string' },
  'dry-run': { type: 'boolean' },
  help: { type: 'boolean', short: 'h' },
} as const;

export const parseLaunchArgs = (argv: readonly string[]): ParseResult => {
  const parsed = (() => {
    try {
      return parseArgs({
        args: [...argv],
        allowPositionals: true,
        strict: true,
        options: OPTION_SPEC,
      });
    } catch (error) {
      throw new ArgError(error instanceof Error ? error.message : String(error));
    }
  })();

  const { values, positionals } = parsed;

  if (values.help === true) return { kind: 'help' };

  if (values.version !== undefined && values.mc !== undefined && values.version !== values.mc) {
    throw new ArgError('Conflicting values for --version and --mc');
  }
  const versionRaw = values.version ?? values.mc;

  const memRaw = values.mem === undefined ? undefined : requireValue('--mem', values.mem);
  const clientsRaw =
    values.clients === undefined ? undefined : requireValue('--clients', values.clients);
  const timeoutRaw =
    values.timeout === undefined ? undefined : requireValue('--timeout', values.timeout);

  const args: LaunchArgs = {
    version: versionRaw === undefined ? DEFAULT_VERSION : requireValue('--version', versionRaw),
    loader:
      values.loader === undefined
        ? DEFAULT_LOADER
        : parseLoaderName('--loader', requireValue('--loader', values.loader)),
    service:
      values.service === undefined
        ? (process.env.LOONTAIL_NETWORK_SERVICE_URL ?? DEFAULT_SERVICE)
        : requireValue('--service', values.service),
    ...(values.base === undefined ? {} : { base: requireValue('--base', values.base) }),
    mem: memRaw === undefined ? DEFAULT_MEM : parsePositiveInt('--mem', memRaw, { min: 512 }),
    timeout:
      timeoutRaw === undefined
        ? DEFAULT_TIMEOUT
        : parsePositiveInt('--timeout', timeoutRaw, { min: 0 }),
    ...(values.lang === undefined ? {} : { lang: requireValue('--lang', values.lang) }),
    dryRun: values['dry-run'] === true,
    names: positionals.map(parseClientSpec),
    ...(clientsRaw === undefined
      ? {}
      : { clients: parsePositiveInt('--clients', clientsRaw, { min: 1 }) }),
  };

  return { kind: 'run', args };
};
