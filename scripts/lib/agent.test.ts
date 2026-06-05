import assert from 'node:assert/strict';
import test from 'node:test';
import { agentJvmArgs, pickAgentJar } from './agent.js';

const jar = (version: string): string => `loontail-minecraft-network-agent-${version}.jar`;

test('on equal mtime, numeric semver wins (0.10.0 over 0.9.0)', () => {
  const files = [jar('0.9.0'), jar('0.10.0')];
  const mtime = () => 1000;
  assert.equal(pickAgentJar(files, mtime), jar('0.10.0'));
  // order-independent
  assert.equal(pickAgentJar([...files].reverse(), mtime), jar('0.10.0'));
});

test('newest mtime wins even when its version sorts lower', () => {
  const files = [jar('0.10.0'), jar('0.9.0')];
  const mtimes: Record<string, number> = { [jar('0.10.0')]: 1000, [jar('0.9.0')]: 2000 };
  assert.equal(
    pickAgentJar(files, (file) => mtimes[file] ?? 0),
    jar('0.9.0'),
  );
});

test('lexical sort would pick the wrong jar — the picker must not', () => {
  // String sort puts "0.10.0" before "0.9.0"; the old `.sort().pop()` would return 0.9.0.
  const files = [jar('0.9.0'), jar('0.10.0')];
  const lexical = [...files].sort().pop();
  assert.equal(lexical, jar('0.9.0'));
  assert.notEqual(
    pickAgentJar(files, () => 0),
    lexical,
  );
});

test('non-agent files are ignored', () => {
  const files = ['README.md', 'some-other.jar', jar('1.2.3')];
  assert.equal(
    pickAgentJar(files, () => 0),
    jar('1.2.3'),
  );
});

test('no matching jar yields undefined', () => {
  assert.equal(
    pickAgentJar([], () => 0),
    undefined,
  );
  assert.equal(
    pickAgentJar(['unrelated.jar'], () => 0),
    undefined,
  );
});

test('agentJvmArgs assembles the -javaagent and -D flags', () => {
  const args = agentJvmArgs({
    jar: '/libs/agent.jar',
    serviceUrl: 'http://localhost:8080',
    devMode: true,
    debug: true,
    lang: 'ru_ru',
  });
  assert.ok(args.includes('-javaagent:/libs/agent.jar'));
  assert.ok(args.includes('-Dloontail.network.serviceUrl=http://localhost:8080'));
  assert.ok(args.includes('-Dloontail.network.devMode=true'));
  assert.ok(args.includes('-Dloontail.network.debug=true'));
  assert.ok(args.includes('-Dloontail.network.lang=ru_ru'));
});

test('agentJvmArgs omits optional flags when disabled', () => {
  const args = agentJvmArgs({
    jar: '/libs/agent.jar',
    serviceUrl: 'http://localhost:8080',
    devMode: false,
    debug: false,
  });
  assert.ok(!args.some((arg) => arg.startsWith('-Dloontail.network.devMode')));
  assert.ok(!args.some((arg) => arg.startsWith('-Dloontail.network.debug')));
  assert.ok(!args.some((arg) => arg.startsWith('-Dloontail.network.lang')));
});
