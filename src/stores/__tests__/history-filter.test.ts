import { beforeEach, describe, expect, it } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { expense, tag, resetIds } from "../../lib/__tests__/fixtures";
import { useHistoryFilterStore } from "../history-filter";

beforeEach(() => {
  setActivePinia(createPinia());
  resetIds();
});

const food = () => tag({ name: "Daily Food", id: 1 });
const rent = () => tag({ name: "Rent", id: 2 });

describe("matches", () => {
  it("matches everything with no filters set", () => {
    const store = useHistoryFilterStore();
    expect(store.matches(expense({ amount: 10, date: "2026-07-01" }))).toBe(true);
  });

  it("searches notes and tag names, case-insensitively", () => {
    const store = useHistoryFilterStore();
    const e = expense({ amount: 10, date: "2026-07-01", notes: "Sinigang", tags: [food()] });

    store.search = "sinigang";
    expect(store.matches(e)).toBe(true);
    store.search = "daily";
    expect(store.matches(e)).toBe(true);
    store.search = "jeepney";
    expect(store.matches(e)).toBe(false);
    // q-input clearable sets the model to null — must not crash
    store.search = null;
    expect(store.matches(e)).toBe(true);
  });

  it("filters by selected tag ids (any-of)", () => {
    const store = useHistoryFilterStore();
    const tagged = expense({ amount: 10, date: "2026-07-01", tags: [food()] });
    const untagged = expense({ amount: 10, date: "2026-07-01" });

    store.tagTri = { include: [1, 99], exclude: [] };
    expect(store.matches(tagged)).toBe(true);
    expect(store.matches(untagged)).toBe(false);
    expect(store.matches(expense({ amount: 5, date: "2026-07-01", tags: [rent()] }))).toBe(false);
  });

  it("excludes rows carrying an excluded tag", () => {
    const store = useHistoryFilterStore();
    store.tagTri = { include: [], exclude: [1] };
    expect(store.matches(expense({ amount: 10, date: "2026-07-01", tags: [food()] }))).toBe(false);
    expect(store.matches(expense({ amount: 10, date: "2026-07-01", tags: [rent()] }))).toBe(true);
    expect(store.matches(expense({ amount: 10, date: "2026-07-01" }))).toBe(true);
  });

  it("lets exclude win over include on the same expense", () => {
    const store = useHistoryFilterStore();
    store.tagTri = { include: [1], exclude: [2] };
    const both = expense({ amount: 10, date: "2026-07-01", tags: [food(), rent()] });
    expect(store.matches(both)).toBe(false);
  });

  it("filters by inclusive date range", () => {
    const store = useHistoryFilterStore();
    store.fromDate = "2026-07-01";
    store.toDate = "2026-07-31";

    expect(store.matches(expense({ amount: 1, date: "2026-07-01" }))).toBe(true);
    expect(store.matches(expense({ amount: 1, date: "2026-07-31" }))).toBe(true);
    expect(store.matches(expense({ amount: 1, date: "2026-06-30" }))).toBe(false);
    expect(store.matches(expense({ amount: 1, date: "2026-08-01" }))).toBe(false);
  });

  it("combines search, tags and range with AND", () => {
    const store = useHistoryFilterStore();
    store.search = "sinigang";
    store.tagTri = { include: [1], exclude: [] };
    store.fromDate = "2026-07-01";

    const hit = expense({ amount: 10, date: "2026-07-02", notes: "Sinigang", tags: [food()] });
    const wrongDate = expense({ amount: 10, date: "2026-06-02", notes: "Sinigang", tags: [food()] });
    expect(store.matches(hit)).toBe(true);
    expect(store.matches(wrongDate)).toBe(false);
  });
});

describe("reset", () => {
  it("clears filters and pagination but not scroll/drill state", () => {
    const store = useHistoryFilterStore();
    store.search = "x";
    store.sort = "highest_amount";
    store.tagTri = { include: [1], exclude: [] };
    store.fromDate = "2026-07-01";
    store.toDate = "2026-07-31";
    store.page = 4;
    store.scrollY = 250;

    store.reset();

    expect(store.search).toBe("");
    expect(store.sort).toBe("newest");
    expect(store.selectedTagIds).toEqual([]);
    expect(store.fromDate).toBe("");
    expect(store.toDate).toBe("");
    expect(store.page).toBe(1);
    // scroll restore is orthogonal to filter reset
    expect(store.scrollY).toBe(250);
  });
});
