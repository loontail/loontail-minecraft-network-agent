// DEPRECATED — offline fallback only; does NOT produce the shipped jar.
//
// The shipped artifact is built exclusively by `npm run build:gradle` (gradlew shadowJar),
// which applies relocation (gson -> com.loontail.network.agent.shaded.gson, asm -> …shaded.asm)
// and reproducible-archive settings. This script does NOT relocate, so its output differs
// structurally from the Gradle jar and must not be distributed as the agent. Use it only when
// Gradle is unavailable (no network to fetch the wrapper, no cached distribution).
//
// CI parity job compares the Gradle jar entry list against docs/build/jar-entries.golden.txt;
// this script is NOT part of that gate.
//
//   npm run build:agent

import { cpSync, mkdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import {
  AGENT_DIR,
  ASM_JAR,
  CLASSPATH,
  GSON_JAR,
  compileJava,
  javaSources,
  readAgentVersion,
  resolveJdk,
  run,
  walkFiles,
} from './lib/build.js';

const jdk = resolveJdk();
const src = path.join(AGENT_DIR, 'src', 'main', 'java');
const res = path.join(AGENT_DIR, 'src', 'main', 'resources');
const classes = path.join(AGENT_DIR, 'build', 'agent-classes');
const stage = path.join(AGENT_DIR, 'build', 'agent-stage');
const outDir = path.join(AGENT_DIR, 'build', 'libs');
const version = readAgentVersion();
const outJar = path.join(outDir, `loontail-minecraft-network-agent-${version}.jar`);

// 1. Compile.
compileJava({
  jdk,
  sources: javaSources([src]),
  classpath: CLASSPATH,
  out: classes,
  argfile: path.join(AGENT_DIR, 'build', 'sources.txt'),
  lint: true,
});

// 2. Stage own classes + resources.
rmSync(stage, { recursive: true, force: true });
mkdirSync(stage, { recursive: true });
cpSync(classes, stage, { recursive: true });
cpSync(res, stage, { recursive: true });

// 3. Merge vendored dependency class trees (gson + asm), without their META-INF / module-info.
run(jdk.jar, ['--extract', '--file', GSON_JAR], { cwd: stage });
run(jdk.jar, ['--extract', '--file', ASM_JAR], { cwd: stage });
rmSync(path.join(stage, 'META-INF'), { recursive: true, force: true });
for (const file of walkFiles(stage)) {
  if (path.basename(file) === 'module-info.class') rmSync(file);
}

// 4. Manifest + jar (Java Agent contract: premain, self-contained classpath).
const manifest = path.join(AGENT_DIR, 'build', 'agent-manifest.mf');
writeFileSync(
  manifest,
  `Manifest-Version: 1.0
Premain-Class: com.loontail.network.agent.LoontailNetworkAgent
Can-Redefine-Classes: false
Can-Retransform-Classes: false
Implementation-Title: Loontail Minecraft Network Agent
Implementation-Version: ${version}

`,
  'ascii',
);

mkdirSync(outDir, { recursive: true });
run(jdk.jar, ['--create', '--file', outJar, '--manifest', manifest, '-C', stage, '.']);

console.log(`Built: ${outJar}`);
console.log(`Size: ${(statSync(outJar).size / (1024 * 1024)).toFixed(2)} MB`);
