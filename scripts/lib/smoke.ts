import { existsSync, readFileSync } from 'node:fs';
import { inflateRawSync } from 'node:zlib';

export type LaunchCommand = {
  readonly javaPath: string;
  readonly jvmArgs: readonly string[];
  readonly mainClass: string;
  readonly gameArgs: readonly string[];
};

/** Flatten a composition into the argv a launch would spawn. */
export const assembleCommand = (command: LaunchCommand): string[] => [
  command.javaPath,
  ...command.jvmArgs,
  command.mainClass,
  ...command.gameArgs,
];

/**
 * Dry-run command-assembly check: the assembled argv must actually carry the agent
 * `-javaagent:<jar>` flag, so `--dry-run` is a real preflight of the attach, not just an echo.
 */
export const assertDryRunCommand = (command: LaunchCommand, agentJar: string): string[] => {
  const argv = assembleCommand(command);
  const flag = `-javaagent:${agentJar}`;
  if (!argv.includes(flag)) {
    throw new Error(`dry-run command is missing the agent flag "${flag}"`);
  }
  return argv;
};

const FAILURE_PATTERN = /error|exception|crash/i;
const READY_PATTERN = /\[LoontailNetwork\].*\bready\b/i;

/**
 * Scans a client's stdout/stderr lines for the agent's readiness signal while flagging any
 * error/exception/crash line. Stateful and single-client: feed every launch line via {@link observe}.
 */
export class ReadinessScanner {
  private sawReady = false;
  private failureLine: string | undefined;

  observe(line: string): void {
    if (this.failureLine === undefined && FAILURE_PATTERN.test(line)) {
      this.failureLine = line.trim();
    }
    if (!this.sawReady && READY_PATTERN.test(line)) {
      this.sawReady = true;
    }
  }

  get ready(): boolean {
    return this.sawReady;
  }

  get failure(): string | undefined {
    return this.failureLine;
  }

  /** True only when the agent reported ready and no error/exception/crash line was seen. */
  get healthy(): boolean {
    return this.sawReady && this.failureLine === undefined;
  }
}

const EOCD_SIGNATURE = 0x06054b50;
const CENTRAL_SIGNATURE = 0x02014b50;
const MANIFEST_NAME = 'META-INF/MANIFEST.MF';

/** Extract a single STORED/DEFLATE zip entry by name, reading the central directory. */
const readZipEntry = (zip: Buffer, name: string): Buffer | undefined => {
  let eocd = zip.length - 22;
  while (eocd >= 0 && zip.readUInt32LE(eocd) !== EOCD_SIGNATURE) eocd--;
  if (eocd < 0) throw new Error('not a zip archive (no end-of-central-directory record)');

  const entryCount = zip.readUInt16LE(eocd + 10);
  let offset = zip.readUInt32LE(eocd + 16);
  for (let i = 0; i < entryCount; i++) {
    if (zip.readUInt32LE(offset) !== CENTRAL_SIGNATURE) break;
    const method = zip.readUInt16LE(offset + 10);
    const compressedSize = zip.readUInt32LE(offset + 20);
    const nameLength = zip.readUInt16LE(offset + 28);
    const extraLength = zip.readUInt16LE(offset + 30);
    const commentLength = zip.readUInt16LE(offset + 32);
    const localOffset = zip.readUInt32LE(offset + 42);
    const entryName = zip.toString('utf8', offset + 46, offset + 46 + nameLength);
    if (entryName === name) {
      const localNameLength = zip.readUInt16LE(localOffset + 26);
      const localExtraLength = zip.readUInt16LE(localOffset + 28);
      const dataStart = localOffset + 30 + localNameLength + localExtraLength;
      const data = zip.subarray(dataStart, dataStart + compressedSize);
      return method === 0 ? data : inflateRawSync(data);
    }
    offset += 46 + nameLength + extraLength + commentLength;
  }
  return undefined;
};

export const readJarManifest = (jarPath: string): string => {
  const manifest = readZipEntry(readFileSync(jarPath), MANIFEST_NAME);
  if (manifest === undefined) throw new Error(`${jarPath} has no ${MANIFEST_NAME}`);
  return manifest.toString('utf8');
};

/**
 * Pre-launch gate: the freshly built shadow jar must exist and carry a `Premain-Class`
 * header — otherwise `-javaagent` attaches nothing and every client launches bare.
 */
export const assertAgentJarManifest = (jarPath: string): string => {
  if (!existsSync(jarPath)) {
    throw new Error(`agent jar not found: ${jarPath}. Build it first: npm run build:agent`);
  }
  const manifest = readJarManifest(jarPath);
  const match = manifest.match(/^Premain-Class:\s*(\S+)\s*$/m);
  if (match === null) {
    throw new Error(`agent jar ${jarPath} is missing a Premain-Class manifest header`);
  }
  return match[1] ?? '';
};
