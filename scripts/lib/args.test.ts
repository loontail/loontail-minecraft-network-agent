import assert from 'node:assert/strict';
import test from 'node:test';
import { ArgError, parseLaunchArgs, parsePositiveInt } from './args.js';

const run = (argv: readonly string[]) => {
  const result = parseLaunchArgs(argv);
  assert.equal(result.kind, 'run', `expected a run result for ${JSON.stringify(argv)}`);
  if (result.kind !== 'run') throw new Error('unreachable');
  return result.args;
};

test('defaults apply when no flags are given', () => {
  const args = run([]);
  assert.equal(args.version, '1.21.4');
  assert.equal(args.mem, 2048);
  assert.equal(args.timeout, 0);
  assert.equal(args.dryRun, false);
  assert.deepEqual(args.names, []);
  assert.equal(args.clients, undefined);
});

test('positionals become client names', () => {
  const args = run(['Alice', 'Bob']);
  assert.deepEqual(args.names, ['Alice', 'Bob']);
});

test('valid numeric flags parse to integers', () => {
  const args = run(['--mem', '1024', '--clients', '3', '--timeout', '30']);
  assert.equal(args.mem, 1024);
  assert.equal(args.clients, 3);
  assert.equal(args.timeout, 30);
});

test('--mc is an alias for --version', () => {
  assert.equal(run(['--mc', '26.1']).version, '26.1');
  assert.equal(run(['--version', '1.21.4']).version, '1.21.4');
});

test('--mc and --version agree when both given', () => {
  assert.equal(run(['--version', '1.21.4', '--mc', '1.21.4']).version, '1.21.4');
});

test('conflicting --mc and --version is rejected', () => {
  assert.throws(() => parseLaunchArgs(['--version', '1.21.4', '--mc', '26.1']), ArgError);
});

test('--dry-run is a boolean flag', () => {
  assert.equal(run(['--dry-run']).dryRun, true);
});

test('--help short-circuits to a help result', () => {
  assert.equal(parseLaunchArgs(['--help']).kind, 'help');
  assert.equal(parseLaunchArgs(['-h']).kind, 'help');
});

test('timeout=0 is accepted (min 0)', () => {
  assert.equal(run(['--timeout', '0']).timeout, 0);
});

test('--mem below 512 is rejected', () => {
  assert.throws(() => parseLaunchArgs(['--mem', '256']), ArgError);
});

test('--clients below 1 is rejected', () => {
  assert.throws(() => parseLaunchArgs(['--clients', '0']), ArgError);
});

test('non-integer numeric flags are rejected', () => {
  assert.throws(() => parseLaunchArgs(['--mem', 'foo']), ArgError);
  assert.throws(() => parseLaunchArgs(['--clients', '1.5']), ArgError);
  assert.throws(() => parseLaunchArgs(['--timeout', '']), ArgError);
});

test('negative numeric flags are rejected', () => {
  assert.throws(() => parseLaunchArgs(['--mem', '-512']), ArgError);
});

test('unknown flags are rejected', () => {
  assert.throws(() => parseLaunchArgs(['--bogus']), ArgError);
});

test('a value-flag followed by another flag is rejected', () => {
  assert.throws(() => parseLaunchArgs(['--mem', '--dry-run']), ArgError);
  assert.throws(() => parseLaunchArgs(['--mem=--1024']), ArgError);
  assert.throws(() => parseLaunchArgs(['--service', '--clients', '2']), ArgError);
});

test('parsePositiveInt enforces the min bound', () => {
  assert.equal(parsePositiveInt('--mem', '512', { min: 512 }), 512);
  assert.throws(() => parsePositiveInt('--mem', '511', { min: 512 }), ArgError);
  assert.throws(() => parsePositiveInt('--mem', '12.0', { min: 0 }), ArgError);
  assert.throws(() => parsePositiveInt('--mem', 'NaN', { min: 0 }), ArgError);
});
