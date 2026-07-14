import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { installLocalStorage, type LocalStorageMock } from "./local-storage-mock";
import { expense, resetIds } from "../../lib/__tests__/fixtures";
import type { ExpenseRecord, Page } from "../../lib/api";
import { useExpensesStore } from "../expenses";

vi.mock("@tauri-apps/api/core", () => ({ invoke: vi.fn() }));
import { invoke } from "@tauri-apps/api/core";
const invokeMock = vi.mocked(invoke);

const CACHE_KEY = "akon-money:expenses:v2";

interface ListQuery {
  page: number;
  page_size: number;
}

/** Serve list_expenses pages from an in-memory dataset. */
function primeBackend(records: ExpenseRecord[]): void {
  invokeMock.mockImplementation(async (cmd, args) => {
    if (cmd === "log_event") return;
    const q = (args as { query: ListQuery }).query;
    const start = q.page * q.page_size;
    const page: Page<ExpenseRecord> = {
      items: records.slice(start, start + q.page_size),
      total: records.length,
      page: q.page,
      page_size: q.page_size,
    };
    return page;
  });
}

function listExpenseCalls(): number {
  return invokeMock.mock.calls.filter(([command]) => command === "list_expenses").length;
}

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function dataset(n: number): ExpenseRecord[] {
  return Array.from({ length: n }, (_, i) =>
    expense({ amount: i + 1, date: "2026-07-01" })
  );
}

let storage: LocalStorageMock;
beforeEach(() => {
  storage = installLocalStorage();
  setActivePinia(createPinia());
  invokeMock.mockReset();
  resetIds();
});

describe("refresh", () => {
  it("pages through the whole history (backend clamps page_size to 200)", async () => {
    const rows = dataset(250);
    primeBackend(rows);
    const store = useExpensesStore();

    await store.refresh();

    expect(store.records).toHaveLength(250);
    expect(store.records[0].id).toBe(rows[0].id);
    expect(store.records[249].id).toBe(rows[249].id);
    expect(listExpenseCalls()).toBe(2); // 200 + 50
    expect(store.loading).toBe(false);
  });

  it("writes the fetched history to the localStorage cache", async () => {
    primeBackend(dataset(3));
    const store = useExpensesStore();

    await store.refresh();

    const cached = JSON.parse(storage.dump()[CACHE_KEY]) as ExpenseRecord[];
    expect(cached).toHaveLength(3);
  });
});

describe("ensureLoaded (stale-while-revalidate)", () => {
  it("paints from the cache immediately, then revalidates", async () => {
    storage.setItem(CACHE_KEY, JSON.stringify(dataset(2)));
    const gate = deferred<Page<ExpenseRecord>>();
    invokeMock.mockReturnValue(gate.promise as Promise<unknown>);
    const store = useExpensesStore();

    const p = store.ensureLoaded();

    // Synchronous paint from cache while the network is still pending.
    expect(store.records).toHaveLength(2);
    expect(store.loading).toBe(false);

    const fresh = dataset(5);
    gate.resolve({ items: fresh, total: 5, page: 0, page_size: 200 });
    await p;
    expect(store.records).toHaveLength(5);
  });

  it("dedupes concurrent calls onto one in-flight fetch", async () => {
    const gate = deferred<Page<ExpenseRecord>>();
    invokeMock.mockReturnValue(gate.promise as Promise<unknown>);
    const store = useExpensesStore();

    const p1 = store.ensureLoaded();
    const p2 = store.ensureLoaded();

    gate.resolve({ items: dataset(1), total: 1, page: 0, page_size: 200 });
    await Promise.all([p1, p2]);
    expect(listExpenseCalls()).toBe(1);
  });

  it("skips the refetch while the in-memory copy is fresh", async () => {
    primeBackend(dataset(1));
    const store = useExpensesStore();

    await store.ensureLoaded();
    const calls = listExpenseCalls();
    await store.ensureLoaded();
    expect(listExpenseCalls()).toBe(calls); // freshness guard hit
  });

  it("treats a fetched empty history as fresh", async () => {
    primeBackend([]);
    const store = useExpensesStore();

    await store.ensureLoaded();
    await store.ensureLoaded();

    expect(listExpenseCalls()).toBe(1);
  });

  it("refetches after invalidate()", async () => {
    primeBackend(dataset(1));
    const store = useExpensesStore();

    await store.ensureLoaded();
    const calls = listExpenseCalls();
    store.invalidate();
    await store.ensureLoaded();
    expect(listExpenseCalls()).toBeGreaterThan(calls);
  });

  it("keeps showing stale records when the refetch fails", async () => {
    primeBackend(dataset(3));
    const store = useExpensesStore();
    await store.ensureLoaded();
    expect(store.records).toHaveLength(3);

    store.invalidate();
    invokeMock.mockRejectedValue(new Error("ipc down"));
    await expect(store.ensureLoaded()).rejects.toThrow("ipc down");

    expect(store.records).toHaveLength(3); // stale data survives
    expect(store.loading).toBe(false);
  });
});
