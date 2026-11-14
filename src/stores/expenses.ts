// Shared expense-history store (stale-while-revalidate).
//
// The full history is cached in localStorage so analytics screens (Dashboard,
// Insight breakdowns) paint instantly on cold start, then revalidate from the
// backend. This cache is separate from the exportable SQLite DB, so it never
// travels with a backup/export.

import { defineStore } from "pinia";
import { ref } from "vue";
import { api, type ExpenseRecord } from "../lib/api";
import { EXPENSES_CACHE_KEY } from "../lib/app-state";
import { debugErrorKind, debugLog } from "../lib/debug-log";

// v2: tags gained is_transfer; drop older cache so stale rows never mispaint.
const CACHE_KEY = EXPENSES_CACHE_KEY;

// Freshness guard: the full history is expensive to page in (dozens of IPC
// calls for 10k+ rows) and rebuild. Skip refetching if we loaded recently —
// navigating Dashboard ↔ Insight reuses the in-memory copy.
const FRESH_MS = 60_000;

function readCache(): ExpenseRecord[] | null {
  const raw = localStorage.getItem(CACHE_KEY);
  if (raw === null) return null;
  try {
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) {
      debugLog("WARN", "cache", "expense_cache_rejected", { reason: "invalid_shape" });
      return null;
    }
    debugLog("DEBUG", "cache", "expense_cache_hydrated", { rows: parsed.length });
    return parsed;
  } catch {
    debugLog("WARN", "cache", "expense_cache_rejected", { reason: "invalid_json" });
    return null;
  }
}

function writeCache(data: ExpenseRecord[]): boolean {
  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify(data));
    return true;
  } catch {
    debugLog("WARN", "cache", "expense_cache_write_failed", { rows: data.length });
    return false;
  }
}

// Setup store on purpose: lastLoaded/inFlight live in the closure, NOT in
// reactive state — the in-flight promise must keep its identity for dedupe.
export const useExpensesStore = defineStore("expenses", () => {
  const records = ref<ExpenseRecord[]>([]);
  const loading = ref(true);

  let lastLoaded = 0;
  let inFlight: Promise<void> | null = null;
  let initialized = false;

  /** Refetch everything; keeps showing stale data if the fetch fails. */
  async function refresh(): Promise<void> {
    try {
      const fresh = await api.allExpenses();
      records.value = fresh;
      lastLoaded = Date.now();
      initialized = true;
      const cacheWritten = writeCache(fresh);
      debugLog("DEBUG", "cache", "expense_history_ready", {
        rows: fresh.length,
        pages: Math.ceil(fresh.length / 200),
        cache_written: cacheWritten,
      });
    } catch (error) {
      if (records.value.length > 0) {
        debugLog("WARN", "cache", "expense_history_stale_fallback", {
          rows: records.value.length,
          error_kind: debugErrorKind(error),
        });
      }
      throw error;
    } finally {
      loading.value = false;
    }
  }

  /**
   * Instant paint from cache, then revalidate — unless the in-memory copy is
   * still fresh (recent load), in which case reuse it. Call from onMounted.
   */
  function ensureLoaded(force = false): Promise<void> {
    if (!initialized) {
      const cached = readCache();
      if (cached) {
        records.value = cached;
        loading.value = false;
        initialized = true;
      }
    }
    if (!force && initialized && lastLoaded > 0 && Date.now() - lastLoaded < FRESH_MS) {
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
