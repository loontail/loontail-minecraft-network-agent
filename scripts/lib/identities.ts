const DEFAULT_NAMES = ['LoontailHost', 'LoontailGuest'];

/**
 * Resolve the client usernames to launch. Explicit positional names win; otherwise
 * `--clients N` yields one host + (N-1) guests; otherwise the two defaults.
 * Each distinct username maps to a stable offline UUID inside minecraft-kit, so
 * identities (and their friendships) persist across runs.
 */
export const resolveClientNames = (positional: readonly string[], count?: number): string[] => {
  if (positional.length > 0) return [...positional];
  if (count !== undefined && count > 0) {
    return Array.from({ length: count }, (_, index) =>
      index === 0 ? 'LoontailHost' : `LoontailGuest${index}`,
    );
  }
  return [...DEFAULT_NAMES];
};
