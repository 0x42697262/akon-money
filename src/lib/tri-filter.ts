// Tri-state filter model shared by the app's list filters (History tags, the
// Insight breakdown bars, the debug-log service/level chips). Every key a filter
// knows about is in one of three states:
//   • off      — no effect
//   • include  — while ANY key is on include, only items matching an included
//                key are shown
//   • exclude  — items matching an excluded key are hidden (wins over include)
// Include and exclude combine: an item passes iff it satisfies the include rule
// AND matches no excluded key. Tapping a key cycles off → include → exclude → off.
//
// Pure functions over plain data (JSON-serializable) so the math is unit-tested
// on its own and the model can be persisted as-is.

export type TriState = "off" | "include" | "exclude";

export interface TriFilter<K = string> {
  include: K[];
  exclude: K[];
}

export function emptyTri<K = string>(): TriFilter<K> {
  return { include: [], exclude: [] };
}

/** Whether `v` is a well-formed TriFilter — used to validate persisted state. */
export function isTriFilter(v: unknown): v is TriFilter {
  return (
    !!v &&
    typeof v === "object" &&
    Array.isArray((v as TriFilter).include) &&
    Array.isArray((v as TriFilter).exclude)
  );
}

export function triStateOf<K>(f: TriFilter<K>, key: K): TriState {
  if (f.include.includes(key)) return "include";
  if (f.exclude.includes(key)) return "exclude";
  return "off";
}

/** off → include → exclude → off. Returns a new filter; never mutates `f`. */
export function cycleTri<K>(f: TriFilter<K>, key: K): TriFilter<K> {
  const state = triStateOf(f, key);
  const include = f.include.filter((k) => k !== key);
  const exclude = f.exclude.filter((k) => k !== key);
  if (state === "off") include.push(key);
  else if (state === "include") exclude.push(key);
  // "exclude" → off: already removed from both above.
  return { include, exclude };
}

/** Any key on include or exclude (i.e. the filter changes the result set). */
export function triActive<K>(f: TriFilter<K>): boolean {
  return f.include.length > 0 || f.exclude.length > 0;
}

export function triCount<K>(f: TriFilter<K>): number {
  return f.include.length + f.exclude.length;
}

/**
 * Whether an item carrying `keys` passes the filter. Single-key items (a bar, a
 * log row) pass one key; multi-key items (an expense's tags) pass several. An
 * item is hidden if it carries any excluded key; otherwise, when includes are
 * active, it must carry at least one included key.
 */
export function triMatches<K>(f: TriFilter<K>, keys: Iterable<K>): boolean {
  const set = keys instanceof Set ? (keys as Set<K>) : new Set(keys);
  if (f.exclude.some((k) => set.has(k))) return false;
  if (f.include.length > 0 && !f.include.some((k) => set.has(k))) return false;
  return true;
}

/** Convenience for items that carry exactly one key. */
export function triMatchesKey<K>(f: TriFilter<K>, key: K): boolean {
  if (f.exclude.includes(key)) return false;
  if (f.include.length > 0 && !f.include.includes(key)) return false;
  return true;
}
