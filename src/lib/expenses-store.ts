// Shared expense-history store (stale-while-revalidate).
//
// The full history is cached in localStorage so analytics screens (Dashboard,
// Insight breakdowns) paint instantly on cold start, then revalidate from the
// backend. This cache is a separate store from the exportable expenses SQLite
// DB, so it never travels with a backup/export. Module-level refs = one shared
// copy across all pages.

import { ref } from "vue";
import { api, type ExpenseRecord } from "./api";

const CACHE_KEY = "akon-money:expenses:v1";

export const records = ref<ExpenseRecord[]>([]);
export const loading = ref(true);

function readCache(): ExpenseRecord[] | null {
  try {
    const parsed = JSON.parse(localStorage.getItem(CACHE_KEY) || "null");
    return Array.isArray(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

function writeCache(data: ExpenseRecord[]): void {
  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify(data));
  } catch {
    /* storage full or disabled — best-effort */
  }
}

/** Refetch everything; keeps showing stale data if the fetch fails. */
export async function refresh(): Promise<void> {
  try {
    const fresh = await api.allExpenses();
    records.value = fresh;
    writeCache(fresh);
  } finally {
    loading.value = false;
  }
}

/** Instant paint from cache, then revalidate. Call from onMounted. */
export function ensureLoaded(): Promise<void> {
  const cached = readCache();
  if (cached) {
    records.value = cached;
    loading.value = false;
  }
  return refresh();
}
