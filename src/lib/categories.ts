// User-managed tag categories.
//
// A category is just a string stored on each tag (tag.category) in the DB. The
// *set* of categories the user can pick from — and their display order — lives
// here, persisted in localStorage so the user can add/delete their own instead
// of being stuck with a hardcoded list.

import { ref, watch } from "vue";

const KEY = "akon-money.categories";

/** Seed categories, matching the ones the seed tags ship under. */
export const DEFAULT_CATEGORIES = [
  "Food", "Bills", "Shopping", "Investment", "Health", "Banking", "Giving", "Other", "Custom",
];

function read(): string[] {
  try {
    const parsed = JSON.parse(localStorage.getItem(KEY) || "null");
    if (Array.isArray(parsed) && parsed.length && parsed.every((c) => typeof c === "string")) {
      return parsed;
    }
  } catch {
    /* fall through to defaults */
  }
  return [...DEFAULT_CATEGORIES];
}

export const categories = ref<string[]>(read());

watch(categories, (val) => {
  localStorage.setItem(KEY, JSON.stringify(val));
});

export function addCategory(name: string): boolean {
  const n = name.trim();
  if (!n) return false;
  if (categories.value.some((c) => c.toLowerCase() === n.toLowerCase())) return false;
  categories.value = [...categories.value, n];
  return true;
}

export function renameCategory(oldName: string, newName: string): boolean {
  const old = oldName.trim();
  const n = newName.trim();
  if (!old || !n) return false;
  if (categories.value.some((c) => c !== old && c.toLowerCase() === n.toLowerCase())) return false;

  let renamed = false;
  const next = categories.value.map((c) => {
    if (c !== old) return c;
    renamed = true;
    return n;
  });
  categories.value = renamed ? next : [...categories.value, n];
  return true;
}

export function removeCategory(name: string): void {
  categories.value = categories.value.filter((c) => c !== name);
}

/**
 * Managed categories plus any category already present on a tag (so a tag whose
 * category isn't in the managed list — e.g. after an import — is never orphaned),
 * in managed order with the extras appended.
 */
export function orderedCategories(tagCategories: Iterable<string>): string[] {
  const out = [...categories.value];
  for (const c of tagCategories) if (c && !out.includes(c)) out.push(c);
  return out;
}
