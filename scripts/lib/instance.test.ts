import assert from 'node:assert/strict';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { Loaders } from '@loontail/minecraft-kit';
import {
  baseDirFor,
  clientDirFor,
  ensureMappingsCached,
  loaderInput,
  runtimeRootFor,
} from './instance.js';

const ROOT = path.join('C', 'agent');

const withTempBase = async (fn: (baseDir: string) => Promise<void>): Promise<void> => {
  const dir = mkdtempSync(path.join(tmpdir(), 'loontail-base-'));
  try {
    await fn(dir);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
};

test('base + client dirs are keyed by both version and loader', () => {
  assert.equal(
    baseDirFor(ROOT, '1.21.4', 'fabric'),
    path.join(ROOT, 'tests', 'base', '1.21.4-fabric'),
  );
  assert.equal(
    clientDirFor(ROOT, '1.21.5', 'vanilla', 'Alice'),
    path.join(ROOT, 'tests', 'clients', '1.21.5-vanilla', 'Alice'),
  );
});

test('same version with different loaders maps to different bases (no junction collision)', () => {
  const fabric = baseDirFor(ROOT, '1.21.4', 'fabric');
  const vanilla = baseDirFor(ROOT, '1.21.4', 'vanilla');
  assert.notEqual(fabric, vanilla);
});

test('the runtime root lives under the base dir', () => {
  const base = baseDirFor(ROOT, '1.21.4', 'forge');
  assert.equal(runtimeRootFor(base), path.join(base, 'runtime'));
});

test('loaderInput maps each loader to the kit spec', () => {
  assert.deepEqual(loaderInput('vanilla'), { type: Loaders.VANILLA });
  assert.equal(loaderInput('fabric').type, Loaders.FABRIC);
  assert.equal(loaderInput('forge').type, Loaders.FORGE);
});

test('ensureMappingsCached is a no-op (no network) when client.txt is already cached', async () => {
  await withTempBase(async (base) => {
    const versionDir = path.join(base, 'versions', '1.21.4');
    mkdirSync(versionDir, { recursive: true });
    writeFileSync(path.join(versionDir, 'client.txt'), 'cached');
    await ensureMappingsCached(base, '1.21.4');
    assert.equal(readFileSync(path.join(versionDir, 'client.txt'), 'utf8'), 'cached');
  });
});

test('ensureMappingsCached is a no-op when the version metadata is absent', async () => {
  await withTempBase(async (base) => {
    await ensureMappingsCached(base, '1.21.4');
    assert.ok(!existsSync(path.join(base, 'versions', '1.21.4', 'client.txt')));
  });
});

test('ensureMappingsCached skips a version that ships no client_mappings (identity era)', async () => {
  await withTempBase(async (base) => {
    const versionDir = path.join(base, 'versions', '26.1');
    mkdirSync(versionDir, { recursive: true });
    writeFileSync(path.join(versionDir, '26.1.json'), JSON.stringify({ downloads: {} }));
    await ensureMappingsCached(base, '26.1');
    assert.ok(!existsSync(path.join(versionDir, 'client.txt')));
  });
});
