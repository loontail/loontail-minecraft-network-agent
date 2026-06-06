// Mojang piston-meta access for the offline version-verify scripts: fetch the version
// manifest, pick the target releases, and download a version's client.txt / client.jar.

import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';

export const MANIFEST_URL = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json';

export type VersionEntry = { readonly id: string; readonly type: string; readonly url: string };

export type VersionManifest = {
  readonly latest: { readonly release: string; readonly snapshot: string };
  readonly versions: readonly VersionEntry[];
};

export type VersionMeta = {
  readonly downloads: {
    readonly client?: { readonly url: string; readonly sha1: string; readonly size: number };
    readonly client_mappings?: { readonly url: string };
  };
};

export const fetchJson = async <T>(url: string): Promise<T> => {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`GET ${url} -> ${response.status} ${response.statusText}`);
  return (await response.json()) as T;
};

export const download = async (url: string, dest: string): Promise<void> => {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`GET ${url} -> ${response.status} ${response.statusText}`);
  mkdirSync(path.dirname(dest), { recursive: true });
  writeFileSync(dest, Buffer.from(await response.arrayBuffer()));
};

export const sha1 = (file: string): string =>
  createHash('sha1').update(readFileSync(file)).digest('hex');

/**
 * Every release newer than the baseline, oldest-first for a readable report, with the
 * baseline appended last as a sanity check (mirrors the manifest's newest-first order).
 */
export const selectVerifyTargets = (manifest: VersionManifest, baseline: string): string[] => {
  const releases = manifest.versions.filter((version) => version.type === 'release');
  const newer: string[] = [];
  for (const version of releases) {
    if (version.id === baseline) break;
    newer.push(version.id);
  }
  newer.reverse();
  if (releases.some((version) => version.id === baseline)) newer.push(baseline);
  return newer;
};
