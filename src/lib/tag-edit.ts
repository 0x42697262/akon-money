// Pure tag-set math for History's bulk edit. `update_expense` replaces an
// expense's whole tag set, so bulk "add"/"remove" is expressed as recomputing
// each row's tag ids. Both operations are idempotent ("force" set/unset): adding
// a tag that's already present, or removing one that's absent, is a no-op.

export type TagEditMode = "add" | "remove";

/**
 * Whether applying `mode` with `picked` would actually change `existing` — used
 * to skip rewriting transactions that are already in the target state.
 */
export function needsTagEdit(
  existing: readonly number[],
  picked: readonly number[],
  mode: TagEditMode
): boolean {
  const have = new Set(existing);
  return mode === "add"
    ? !picked.every((id) => have.has(id)) // some picked tag is missing
    : picked.some((id) => have.has(id)); // some picked tag is present
}

/**
 * The new tag ids after force-adding (union) or force-removing (difference)
 * `picked` from `existing`. Existing order is preserved; added ids append; the
 * result is de-duplicated.
 */
export function applyTagEdit(
  existing: readonly number[],
  picked: readonly number[],
  mode: TagEditMode
): number[] {
  if (mode === "add") return [...new Set([...existing, ...picked])];
  const drop = new Set(picked);
  return existing.filter((id) => !drop.has(id));
}
