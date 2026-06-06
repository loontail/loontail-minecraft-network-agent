import assert from 'node:assert/strict';
import test from 'node:test';
import type { ClientSpec } from './args.js';
import { resolveClients } from './identities.js';

const V = '1.21.4';
const L = 'vanilla' as const;

test('no specs and no count yields the two defaults at the global version/loader', () => {
  assert.deepEqual(resolveClients([], undefined, V, L), [
    { name: 'LoontailHost', version: V, loader: L },
    { name: 'LoontailGuest', version: V, loader: L },
  ]);
});

test('--clients N yields one host + N-1 guests', () => {
  const clients = resolveClients([], 3, V, L);
  assert.deepEqual(
    clients.map((c) => c.name),
    ['LoontailHost', 'LoontailGuest1', 'LoontailGuest2'],
  );
  assert.ok(clients.every((c) => c.version === V && c.loader === L));
});

test('explicit specs win over --clients and keep their order', () => {
  const specs: ClientSpec[] = [{ name: 'A' }, { name: 'B' }];
  assert.deepEqual(
    resolveClients(specs, 5, V, L).map((c) => c.name),
    ['A', 'B'],
  );
});

test('per-client version/loader override the defaults; missing fields fall back', () => {
  const specs: ClientSpec[] = [
    { name: 'Host', version: '1.21.4', loader: 'fabric' },
    { name: 'Guest', version: '1.21.5' },
    { name: 'Op', loader: 'forge' },
    { name: 'Plain' },
  ];
  assert.deepEqual(resolveClients(specs, undefined, V, 'vanilla'), [
    { name: 'Host', version: '1.21.4', loader: 'fabric' },
    { name: 'Guest', version: '1.21.5', loader: 'vanilla' },
    { name: 'Op', version: '1.21.4', loader: 'forge' },
    { name: 'Plain', version: '1.21.4', loader: 'vanilla' },
  ]);
});

test('the global default loader applies when no per-client loader is given', () => {
  const clients = resolveClients([{ name: 'A' }, { name: 'B' }], undefined, V, 'fabric');
  assert.ok(clients.every((c) => c.loader === 'fabric'));
});
