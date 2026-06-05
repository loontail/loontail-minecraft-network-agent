// Remove the generated launcher state (tests/clients + tests/base).
//
// Client dirs hold Windows directory junctions into the shared base install, and a
// naive recursive delete can follow a junction and wipe the base's real files. So every
// junction is detached first (rmdir on the reparse point removes only the link), and the
// walk never recurses into a junction.

import { existsSync, lstatSync, readdirSync, rmSync, rmdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const AGENT_DIR = path.resolve(SCRIPT_DIR, '..');
const CLIENTS_DIR = path.join(AGENT_DIR, 'tests', 'clients');
const BASE_DIR = path.join(AGENT_DIR, 'tests', 'base');

const detachJunctions = (dir: string): void => {
  if (!existsSync(dir)) return;
  for (const entry of readdirSync(dir)) {
    const child = path.join(dir, entry);
    const stat = lstatSync(child);
    if (stat.isSymbolicLink()) {
      rmdirSync(child);
    } else if (stat.isDirectory()) {
      detachJunctions(child);
    }
  }
};

detachJunctions(CLIENTS_DIR);
rmSync(CLIENTS_DIR, { recursive: true, force: true });
rmSync(BASE_DIR, { recursive: true, force: true });
console.log('Removed tests/clients and tests/base.');
