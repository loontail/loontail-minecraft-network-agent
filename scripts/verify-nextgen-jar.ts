// Verifies NextGen26Profile against a REAL deobfuscated calendar (26.x) client.jar. The 26.x
// era ships no client_mappings, so the offline verify:versions can only resolve 26.x against an
// identity table (a tautology). This downloads the actual client.jar (which carries the real
// Mojmap names) and runs Nextgen26JarVerify, which reads each binding's owner class straight out
// of the jar with ASM and checks the member the profile names actually exists. No game is launched.
//
//   npm run verify:nextgen [-- <version>]   (default: latest release, e.g. 26.1.2)

import { existsSync } from 'node:fs';
import path from 'node:path';
import process from 'node:process';
import { AGENT_DIR, CLASSPATH, compileJava, javaSources, resolveJdk, run } from './lib/build.js';
import {
  MANIFEST_URL,
  type VersionManifest,
  type VersionMeta,
  download,
  fetchJson,
  sha1,
} from './lib/mojang.js';

const main = async (): Promise<void> => {
  const jdk = resolveJdk();
  const src = path.join(AGENT_DIR, 'src', 'main', 'java');
  // Only the standalone, JUnit-free verifier package — the rest of src/test/java is the
  // JUnit suite (run via `npm run test:gradle`), which needs the Gradle test classpath.
  const verifiers = path.join(AGENT_DIR, 'src/test/java/com/loontail/network/agent/test');
  const out = path.join(AGENT_DIR, 'build', 'test-classes-verify');

  // 1. Resolve the target version (default: latest release) and its client.jar.
  const manifest = await fetchJson<VersionManifest>(MANIFEST_URL);
  const version = process.argv[2] ?? manifest.latest.release;
  const entry = manifest.versions.find((candidate) => candidate.id === version);
  if (entry === undefined) throw new Error(`version ${version} not found in manifest`);
  const meta = await fetchJson<VersionMeta>(entry.url);
  if (meta.downloads.client_mappings !== undefined) {
    console.log(
      `NOTE: ${version} ships client_mappings (obfuscated) - use verify:versions for it.`,
    );
  }
  const client = meta.downloads.client;
  if (client === undefined) throw new Error(`version ${version} has no client download`);

  const jarPath = path.join(AGENT_DIR, '.mappings', 'jars', version, 'client.jar'); // git-ignored cache
  if (!existsSync(jarPath)) {
    console.log(
      `downloading ${version} client.jar (${(client.size / (1024 * 1024)).toFixed(1)} MB)...`,
    );
    await download(client.url, jarPath);
  }
  const got = sha1(jarPath);
  if (got !== client.sha1) throw new Error(`client.jar sha1 mismatch: ${got} != ${client.sha1}`);

  // 2. Compile main + verifiers, then run the jar verifier.
  compileJava({
    jdk,
    sources: javaSources([src, verifiers]),
    classpath: CLASSPATH,
    out,
    argfile: path.join(AGENT_DIR, 'build', 'verify-sources.txt'),
  });

  console.log('');
  run(jdk.java, [
    '-cp',
    `${out}${path.delimiter}${CLASSPATH}`,
    'com.loontail.network.agent.test.Nextgen26JarVerify',
    jarPath,
  ]);
};

main().catch((error: unknown) => {
  console.error(error instanceof Error ? error.message : error);
  process.exit(1);
});
