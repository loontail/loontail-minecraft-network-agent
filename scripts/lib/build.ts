// Shared build tooling for the npm-driven scripts (build-agent, verify-versions,
// verify-nextgen-jar, gradle). Resolves a JDK, compiles Java, and locates the
// vendored libs — the cross-platform replacement for the retired *.ps1 helpers.

import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const EXE = process.platform === 'win32' ? '.exe' : '';
const KNOWN_JDK = 'C:\\Program Files\\Eclipse Adoptium\\jdk-25.0.1.8-hotspot';

const LIB_DIR = path.dirname(fileURLToPath(import.meta.url));
export const AGENT_DIR = path.resolve(LIB_DIR, '..', '..');
export const LIBS_DIR = path.join(AGENT_DIR, 'libs');

/** First `<prefix>*.jar` under libs/, so a dependency bump needs no script edit. */
const findLib = (prefix: string): string => {
  const match = existsSync(LIBS_DIR)
    ? readdirSync(LIBS_DIR).find((file) => file.startsWith(prefix) && file.endsWith('.jar'))
    : undefined;
  if (match === undefined) throw new Error(`missing ${prefix}*.jar in ${LIBS_DIR}`);
  return path.join(LIBS_DIR, match);
};

export const GSON_JAR = findLib('gson-');
export const ASM_JAR = findLib('asm-');
export const CLASSPATH = `${GSON_JAR}${path.delimiter}${ASM_JAR}`;

export type Jdk = {
  readonly home: string;
  readonly javac: string;
  readonly java: string;
  readonly jar: string;
};

const tool = (home: string, name: string): string => path.join(home, 'bin', `${name}${EXE}`);

const jdkAt = (home: string): Jdk => ({
  home,
  javac: tool(home, 'javac'),
  java: tool(home, 'java'),
  jar: tool(home, 'jar'),
});

const javacOnPath = (): string | undefined => {
  for (const dir of (process.env.PATH ?? '').split(path.delimiter)) {
    if (dir === '') continue;
    const candidate = path.join(dir, `javac${EXE}`);
    if (existsSync(candidate)) return candidate;
  }
  return undefined;
};

/** Resolve a JDK (21+): JAVA_HOME, then PATH, then a known Adoptium install. */
export const resolveJdk = (): Jdk => {
  const javaHome = process.env.JAVA_HOME;
  if (javaHome && existsSync(tool(javaHome, 'javac'))) return jdkAt(javaHome);
  const onPath = javacOnPath();
  if (onPath) return jdkAt(path.dirname(path.dirname(onPath)));
  if (existsSync(tool(KNOWN_JDK, 'javac'))) return jdkAt(KNOWN_JDK);
  throw new Error('No JDK found: set JAVA_HOME or put javac on PATH (JDK 21+ required).');
};

export type RunOptions = { readonly cwd?: string; readonly shell?: boolean };

/** Spawn a process inheriting stdio; throw on a non-zero exit. */
export const run = (cmd: string, args: readonly string[], options: RunOptions = {}): void => {
  const result = spawnSync(cmd, args, {
    stdio: 'inherit',
    cwd: options.cwd,
    shell: options.shell ?? false,
  });
  if (result.error) throw result.error;
  if (result.status !== 0) {
    const why = result.status === null ? `signal ${result.signal}` : `exit ${result.status}`;
    throw new Error(`${path.basename(cmd)} failed (${why})`);
  }
};

/** Every file under `dir`, recursively (empty when the dir is absent). */
export const walkFiles = (dir: string): string[] => {
  if (!existsSync(dir)) return [];
  const out: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walkFiles(full));
    else out.push(full);
  }
  return out;
};

export const javaSources = (dirs: readonly string[]): string[] =>
  dirs.flatMap(walkFiles).filter((file) => file.endsWith('.java'));

/** javac argfiles treat backslash as an escape character, so emit forward slashes. */
export const writeArgfile = (file: string, sources: readonly string[]): void => {
  mkdirSync(path.dirname(file), { recursive: true });
  const body = sources.map((source) => `"${source.replace(/\\/g, '/')}"`).join('\n');
  writeFileSync(file, body, 'ascii');
};

export type CompileSpec = {
  readonly jdk: Jdk;
  readonly sources: readonly string[];
  readonly classpath: string;
  readonly out: string;
  readonly argfile: string;
  readonly lint?: boolean;
};

/** Reset the output dir and compile `sources` against `classpath` at --release 21. */
export const compileJava = (spec: CompileSpec): void => {
  rmSync(spec.out, { recursive: true, force: true });
  mkdirSync(spec.out, { recursive: true });
  writeArgfile(spec.argfile, spec.sources);
  const args = ['--release', '21', '-encoding', 'UTF-8'];
  if (spec.lint) args.push('-Xlint:all');
  args.push('-cp', spec.classpath, '-d', spec.out, `@${spec.argfile}`);
  run(spec.jdk.javac, args);
};

export const readAgentVersion = (): string => {
  const props = readFileSync(path.join(AGENT_DIR, 'gradle.properties'), 'utf8');
  return props.match(/^\s*agent_version\s*=\s*(.+?)\s*$/m)?.[1]?.trim() || '0.0.0';
};

export const gradleWrapper = (): string =>
  path.join(AGENT_DIR, process.platform === 'win32' ? 'gradlew.bat' : 'gradlew');
