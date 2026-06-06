// Offline cross-version compatibility check. For every release after the baseline,
// downloads only that version's client.txt (Mojang mappings — no game install) and runs
// VersionVerify, which resolves the profile's bindings/hooks against it. Prints, per version,
// which feature groups bind (the predicted capability report) and regenerates the committed
// support matrix config/minecraft-versions.json — so we can see exactly where a newer version
// drifts, without launching Minecraft.
//
//   npm run verify:versions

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
  selectVerifyTargets,
} from './lib/mojang.js';

const BASELINE = '1.21.4';

const main = async (): Promise<void> => {
  const jdk = resolveJdk();
  const src = path.join(AGENT_DIR, 'src', 'main', 'java');
  // Only the standalone, JUnit-free verifier package — the rest of src/test/java is the
  // JUnit suite (run via `npm run test:gradle`), which needs the Gradle test classpath.
  const verifiers = path.join(AGENT_DIR, 'src/test/java/com/loontail/network/agent/test');
  const out = path.join(AGENT_DIR, 'build', 'test-classes-verify');
  const cacheDir = path.join(AGENT_DIR, '.mappings'); // persistent, git-ignored mapping cache

  // 1. Compile main + verifiers.
  compileJava({
    jdk,
    sources: javaSources([src, verifiers]),
    classpath: CLASSPATH,
    out,
    argfile: path.join(AGENT_DIR, 'build', 'test-sources-verify.txt'),
  });

  // 2. Determine the target versions: every release newer than the baseline + baseline.
  const manifest = await fetchJson<VersionManifest>(MANIFEST_URL);
  const targets = selectVerifyTargets(manifest, BASELINE);
  const metaUrlById = new Map(manifest.versions.map((version) => [version.id, version.url]));

  // 3. Download each version's client.txt into the gameDir layout (cached).
  for (const id of targets) {
    const clientTxt = path.join(cacheDir, 'versions', id, 'client.txt');
    if (existsSync(clientTxt)) continue;
    const metaUrl = metaUrlById.get(id);
    if (metaUrl === undefined) continue;
    const mapUrl = (await fetchJson<VersionMeta>(metaUrl)).downloads.client_mappings?.url;
    if (mapUrl === undefined) {
      console.log(`  (${id}) no client_mappings - skipping`);
      continue;
    }
    console.log(`downloading client.txt for ${id}...`);
    await download(mapUrl, clientTxt);
  }

  // 4. Run the verifier across all versions in one JVM.
  console.log('');
  run(jdk.java, [
    '-cp',
    `${out}${path.delimiter}${CLASSPATH}`,
    `-Dloontail.repoRoot=${AGENT_DIR}`,
    'com.loontail.network.agent.test.VersionVerify',
    cacheDir,
    ...targets,
  ]);
};

main().catch((error: unknown) => {
  console.error(error instanceof Error ? error.message : error);
  process.exit(1);
});
