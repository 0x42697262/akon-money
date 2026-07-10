import { beforeEach, describe, expect, it } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { nextTick } from "vue";
import { installLocalStorage, type LocalStorageMock } from "./local-storage-mock";
import { DEFAULT_CATEGORIES, useCategoriesStore } from "../categories";

let storage: LocalStorageMock;
beforeEach(() => {
  storage = installLocalStorage();
  setActivePinia(createPinia());
});

describe("categories store", () => {
  it("starts from the seed categories", () => {
    const store = useCategoriesStore();
    expect(store.categories).toEqual(DEFAULT_CATEGORIES);
  });

  it("loads a persisted list from the historical key", () => {
    storage.setItem("akon-money.categories", JSON.stringify(["Food", "Custom"]));
    const store = useCategoriesStore();
    expect(store.categories).toEqual(["Food", "Custom"]);
  });

  it("rejects malformed persisted values", () => {
    storage.setItem("akon-money.categories", JSON.stringify([1, 2]));
    const store = useCategoriesStore();
    expect(store.categories).toEqual(DEFAULT_CATEGORIES);
  });

  it("add trims, dedupes case-insensitively, and persists", async () => {
    const store = useCategoriesStore();
    expect(store.add("  Travel  ")).toBe(true);
    expect(store.categories).toContain("Travel");
    expect(store.add("travel")).toBe(false);
    expect(store.add("   ")).toBe(false);

    await nextTick();
    expect(JSON.parse(storage.dump()["akon-money.categories"])).toContain("Travel");
  });

  it("rename replaces in place and blocks collisions", () => {
    const store = useCategoriesStore();
    expect(store.rename("Food", "Groceries")).toBe(true);
    expect(store.categories).toContain("Groceries");
    expect(store.categories).not.toContain("Food");
    // renaming onto an existing (other) name is refused
    expect(store.rename("Bills", "groceries")).toBe(false);
  });

  it("remove drops the category", () => {
    const store = useCategoriesStore();
    store.remove("Other");
    expect(store.categories).not.toContain("Other");
  });

  it("ordered unions in unknown tag categories at the end", () => {
    const store = useCategoriesStore();
    const out = store.ordered(["Imported", "Food", ""]);
    expect(out.slice(0, DEFAULT_CATEGORIES.length)).toEqual(DEFAULT_CATEGORIES);
    expect(out[out.length - 1]).toBe("Imported");
    expect(out.filter((c) => c === "Food")).toHaveLength(1); // no duplicate
    expect(out).not.toContain(""); // blanks dropped
  });
});
