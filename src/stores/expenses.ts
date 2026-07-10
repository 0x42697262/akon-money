// Shared expense-history store (stale-while-revalidate).
//
// The full history is cached in localStorage so analytics screens (Dashboard,
// Insight breakdowns) paint instantly on cold start, then revalidate from the
// backend. This cache is separate from the exportable SQLite DB, so it never
// travels with a backup/export.

import { defineStore } from "pinia";
import { ref } from "vue";
import { api, type ExpenseRecord } from "../lib/api";

// v2: tags gained is_transfer; drop older cache so stale rows never mispaint.
const CACHE_KEY = "akon-money:expenses:v2";

// Freshness guard: the full history is expensive to page in (dozens of IPC
// calls for 10k+ rows) and rebuild. Skip refetching if we loaded recently —
// navigating Dashboard ↔ Insight reuses the in-memory copy.
const FRESH_MS = 60_000;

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

// Setup store on purpose: lastLoaded/inFlight live in the closure, NOT in
// reactive state — the in-flight promise must keep its identity for dedupe.
export const useExpensesStore = defineStore("expenses", () => {
  const records = ref<ExpenseRecord[]>([]);
  const loading = ref(true);

  let lastLoaded = 0;
  let inFlight: Promise<void> | null = null;

  /** Refetch everything; keeps showing stale data if the fetch fails. */
  async function refresh(): Promise<void> {
    try {
      const fresh = await api.allExpenses();
      records.value = fresh;
      lastLoaded = Date.now();
      writeCache(fresh);
    } finally {
      loading.value = false;
    }
  }

  /**
   * Instant paint from cache, then revalidate — unless the in-memory copy is
   * still fresh (recent load), in which case reuse it. Call from onMounted.
   */
  function ensureLoaded(force = false): Promise<void> {
    if (records.value.length === 0) {
      const cached = readCache();
      if (cached) {
        records.value = cached;
        loading.value = false;
      }
    }
    if (!force && records.value.length > 0 && Date.now() - lastLoaded < FRESH_MS) {
      return Promise.resolve();
    }
    if (inFlight) return inFlight;
    inFlight = refresh().finally(() => {
      inFlight = null;
    });
    return inFlight;
  }

  /** Mark the cache stale so the next ensureLoaded refetches (after a mutation). */
  function invalidate(): void {
    lastLoaded = 0;
  }

  return { records, loading, refresh, ensureLoaded, invalidate };
});
