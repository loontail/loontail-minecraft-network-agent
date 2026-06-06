// Forward arguments to the committed Gradle wrapper (gradlew.bat on Windows, ./gradlew
// elsewhere), so Gradle tasks are reachable through npm without a shell-specific script.
//
//   npm run build:gradle      -> gradlew shadowJar (the canonical, relocated build)
//   npm run test:gradle       -> gradlew --offline --console=plain test

import process from 'node:process';
import { gradleWrapper, run } from './lib/build.js';

try {
  run(gradleWrapper(), process.argv.slice(2), { shell: process.platform === 'win32' });
} catch (error) {
  console.error(error instanceof Error ? error.message : error);
  process.exit(1);
}
