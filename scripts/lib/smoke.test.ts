import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { deflateRawSync } from 'node:zlib';
import {
  ReadinessScanner,
  assembleCommand,
  assertAgentJarManifest,
  assertDryRunCommand,
  readJarManifest,
} from './smoke.js';

const composition = {
  javaPath: '/jre/bin/java',
  jvmArgs: ['-Xmx2048M', '-javaagent:/libs/agent.jar'],
  mainClass: 'net.minecraft.client.main.Main',
  gameArgs: ['--username', 'Alice'],
};

test('assembleCommand flattens java + jvm + main + game args in order', () => {
  assert.deepEqual(assembleCommand(composition), [
    '/jre/bin/java',
    '-Xmx2048M',
    '-javaagent:/libs/agent.jar',
    'net.minecraft.client.main.Main',
    '--username',
    'Alice',
  ]);
});

test('assertDryRunCommand passes when the -javaagent flag is present', () => {
  const argv = assertDryRunCommand(composition, '/libs/agent.jar');
  assert.ok(argv.includes('-javaagent:/libs/agent.jar'));
});

test('assertDryRunCommand throws when the agent flag is absent', () => {
  const bare = { ...composition, jvmArgs: ['-Xmx2048M'] };
  assert.throws(() => assertDryRunCommand(bare, '/libs/agent.jar'), /missing the agent flag/);
});

test('ReadinessScanner reports ready on the agent ready line', () => {
  const scanner = new ReadinessScanner();
  scanner.observe('[12:00:00] [main/INFO]: starting up');
  assert.equal(scanner.ready, false);
  scanner.observe('[12:00:01] [Render thread/INFO]: [LoontailNetwork] overlay ready');
  assert.equal(scanner.ready, true);
  assert.equal(scanner.failure, undefined);
  assert.equal(scanner.healthy, true);
});

test('ReadinessScanner flags an error/exception/crash line as a failure', () => {
  const scanner = new ReadinessScanner();
  scanner.observe('[LoontailNetwork] overlay ready');
  scanner.observe('java.lang.NullPointerException: boom');
  assert.equal(scanner.ready, true);
  assert.match(scanner.failure ?? '', /NullPointerException/);
  assert.equal(scanner.healthy, false);
});

test('ReadinessScanner keeps the first failure line', () => {
  const scanner = new ReadinessScanner();
  scanner.observe('first error here');
  scanner.observe('second exception there');
  assert.equal(scanner.failure, 'first error here');
});

const MANIFEST_BODY =
  'Manifest-Version: 1.0\r\nPremain-Class: com.loontail.network.agent.LoontailNetworkAgent\r\n\r\n';

/** Build a minimal one-entry zip (STORED or DEFLATE) so the manifest reader can be tested without a JDK. */
const buildJar = (entryName: string, body: string, deflate: boolean): Buffer => {
  const nameBytes = Buffer.from(entryName, 'utf8');
  const raw = Buffer.from(body, 'utf8');
  const data = deflate ? deflateRawSync(raw) : raw;
  const method = deflate ? 8 : 0;

  const local = Buffer.alloc(30);
  local.writeUInt32LE(0x04034b50, 0);
  local.writeUInt16LE(method, 8);
  local.writeUInt32LE(0, 14); // crc (ignored by the reader)
  local.writeUInt32LE(data.length, 18);
  local.writeUInt32LE(raw.length, 22);
  local.writeUInt16LE(nameBytes.length, 26);
  const localRecord = Buffer.concat([local, nameBytes, data]);

  const central = Buffer.alloc(46);
  central.writeUInt32LE(0x02014b50, 0);
  central.writeUInt16LE(method, 10);
  central.writeUInt32LE(data.length, 20);
  central.writeUInt32LE(raw.length, 24);
  central.writeUInt16LE(nameBytes.length, 28);
  central.writeUInt32LE(0, 42); // local header offset
  const centralRecord = Buffer.concat([central, nameBytes]);

  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(1, 8);
  eocd.writeUInt16LE(1, 10);
  eocd.writeUInt32LE(centralRecord.length, 12);
  eocd.writeUInt32LE(localRecord.length, 16);

  return Buffer.concat([localRecord, centralRecord, eocd]);
};

const withTempJar = (jar: Buffer, fn: (jarPath: string) => void): void => {
  const dir = mkdtempSync(path.join(tmpdir(), 'loontail-smoke-'));
  try {
    const jarPath = path.join(dir, 'agent.jar');
    writeFileSync(jarPath, jar);
    fn(jarPath);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
};

test('readJarManifest reads a STORED manifest entry', () => {
  withTempJar(buildJar('META-INF/MANIFEST.MF', MANIFEST_BODY, false), (jarPath) => {
    assert.match(readJarManifest(jarPath), /Premain-Class: com\.loontail/);
  });
});

test('readJarManifest inflates a DEFLATE manifest entry', () => {
  withTempJar(buildJar('META-INF/MANIFEST.MF', MANIFEST_BODY, true), (jarPath) => {
    assert.match(readJarManifest(jarPath), /Premain-Class: com\.loontail/);
  });
});

test('assertAgentJarManifest returns the Premain-Class value', () => {
  withTempJar(buildJar('META-INF/MANIFEST.MF', MANIFEST_BODY, false), (jarPath) => {
    assert.equal(
      assertAgentJarManifest(jarPath),
      'com.loontail.network.agent.LoontailNetworkAgent',
    );
  });
});

test('assertAgentJarManifest throws when Premain-Class is absent', () => {
  withTempJar(
    buildJar('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\n\r\n', false),
    (jarPath) => {
      assert.throws(() => assertAgentJarManifest(jarPath), /missing a Premain-Class/);
    },
  );
});

test('assertAgentJarManifest throws when the jar does not exist', () => {
  assert.throws(() => assertAgentJarManifest('/no/such/agent.jar'), /not found/);
});
