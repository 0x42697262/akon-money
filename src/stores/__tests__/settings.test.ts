import { beforeEach, describe, expect, it } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { nextTick } from "vue";
import { installLocalStorage, type LocalStorageMock } from "./local-storage-mock";
import { useSettingsStore } from "../settings";

let storage: LocalStorageMock;
beforeEach(() => {
  storage = installLocalStorage();
  setActivePinia(createPinia());
});

// The keys and the "1"/"0" value format are what's already on users' devices —
// these tests pin that compatibility.
describe("settings store", () => {
  it("defaults to false when nothing is stored", () => {
    const store = useSettingsStore();
    expect(store.showTransactionIds).toBe(false);
    expect(store.modifiableTagIds).toBe(false);
  });

  it("reads the historical '1' format", () => {
    storage.setItem("akon-money.showTransactionIds", "1");
    storage.setItem("akon-money.modifiableTagIds", "0");
    const store = useSettingsStore();
    expect(store.showTransactionIds).toBe(true);
    expect(store.modifiableTagIds).toBe(false);
  });

  it("writes back in the same '1'/'0' format", async () => {
    const store = useSettingsStore();
    store.modifiableTagIds = true;
    await nextTick();
    expect(storage.dump()["akon-money.modifiableTagIds"]).toBe("1");

    store.modifiableTagIds = false;
    await nextTick();
    expect(storage.dump()["akon-money.modifiableTagIds"]).toBe("0");
  });
});
