import assert from 'node:assert/strict';
import test from 'node:test';
import { type VersionManifest, selectVerifyTargets } from './mojang.js';

const manifest = (ids: ReadonlyArray<[string, string]>): VersionManifest => ({
  latest: { release: '', snapshot: '' },
  versions: ids.map(([id, type]) => ({ id, type, url: `https://example/${id}.json` })),
});

test('targets are releases newer than the baseline, oldest-first, baseline last', () => {
  const result = selectVerifyTargets(
    manifest([
      ['1.21.6', 'release'],
      ['1.21.6-rc1', 'snapshot'],
      ['1.21.5', 'release'],
      ['1.21.4', 'release'],
      ['1.21.3', 'release'],
    ]),
    '1.21.4',
  );
  assert.deepEqual(result, ['1.21.5', '1.21.6', '1.21.4']);
});

test('snapshots are excluded from the targets', () => {
  const result = selectVerifyTargets(
    manifest([
      ['26w01a', 'snapshot'],
      ['1.21.4', 'release'],
    ]),
    '1.21.4',
  );
  assert.deepEqual(result, ['1.21.4']);
});

test('only the baseline when nothing is newer', () => {
  const result = selectVerifyTargets(manifest([['1.21.4', 'release']]), '1.21.4');
  assert.deepEqual(result, ['1.21.4']);
});

test('the baseline (always present in a real manifest) is the loop stop marker', () => {
  // Releases are scanned newest-first up to the baseline, so a baseline that is genuinely
  // present bounds the set; an (unreal) absent baseline simply never trips the stop.
  const result = selectVerifyTargets(
    manifest([
      ['1.21.5', 'release'],
      ['1.21.4', 'release'],
      ['1.21.3', 'release'],
    ]),
    '1.21.4',
  );
  assert.deepEqual(result, ['1.21.5', '1.21.4']);
});
