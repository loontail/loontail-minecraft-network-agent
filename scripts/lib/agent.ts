import { existsSync, readdirSync, statSync } from 'node:fs';
import path from 'node:path';

const AGENT_JAR_PATTERN = /^loontail-minecraft-network-agent-(.+)\.jar$/;

const libsDirFor = (agentDir: string): string => path.join(agentDir, 'build', 'libs');

type SemverKey = readonly [number, number, number];

/** Numeric-semver tuple parsed from a jar's trailing version, or all-zero when unparsable. */
const semverKey = (file: string): SemverKey => {
  const version = AGENT_JAR_PATTERN.exec(file)?.[1] ?? '';
  const parts = version.split('.', 3).map((part) => Number.parseInt(part, 10));
  return [parts[0] ?? 0, parts[1] ?? 0, parts[2] ?? 0];
};

const compareSemver = (a: SemverKey, b: SemverKey): number =>
  a[0] - b[0] || a[1] - b[1] || a[2] - b[2];

/**
 * Pick the freshest agent jar: newest mtime wins, ties broken by numeric semver so a
 * rebuild of `…-0.10.0.jar` is never shadowed by the lexically-later `…-0.9.0.jar`.
 */
export const pickAgentJar = (
  files: readonly string[],
  mtimeMs: (file: string) => number,
): string | undefined => {
  let best: string | undefined;
  for (const file of files) {
    if (!AGENT_JAR_PATTERN.test(file)) continue;
    if (best === undefined) {
      best = file;
      continue;
    }
    const byTime = mtimeMs(file) - mtimeMs(best);
    if (byTime > 0 || (byTime === 0 && compareSemver(semverKey(file), semverKey(best)) > 0)) {
      best = file;
    }
  }
  return best;
};

/** Freshest agent jar under `<agentDir>/build/libs`, or throw with a build hint. */
export const findAgentJar = (agentDir: string): string => {
  const libsDir = libsDirFor(agentDir);
  if (!existsSync(libsDir)) {
    throw new Error(`Agent jar not found in ${libsDir}. Build it first: npm run build:agent`);
  }
  const jar = pickAgentJar(
    readdirSync(libsDir),
    (file) => statSync(path.join(libsDir, file)).mtimeMs,
  );
  if (jar === undefined) {
    throw new Error(`No agent jar in ${libsDir}. Build it first: npm run build:agent`);
  }
  return path.join(libsDir, jar);
};

export type AgentJvmArgsOptions = {
  readonly jar: string;
  readonly serviceUrl: string;
  readonly devMode: boolean;
  readonly debug: boolean;
  readonly lang?: string;
};

/** The `-javaagent`/`-D…` flags that attach and configure the network agent. */
export const agentJvmArgs = (options: AgentJvmArgsOptions): string[] => {
  const args = [`-javaagent:${options.jar}`, `-Dloontail.network.serviceUrl=${options.serviceUrl}`];
  if (options.devMode) args.push('-Dloontail.network.devMode=true');
  if (options.debug) args.push('-Dloontail.network.debug=true');
  if (options.lang) args.push(`-Dloontail.network.lang=${options.lang}`);
  return args;
};
