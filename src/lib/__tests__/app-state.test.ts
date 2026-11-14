import { beforeEach, describe, expect, it, vi } from "vitest";
import { invoke } from "@tauri-apps/api/core";
import { installLocalStorage, type LocalStorageMock } from "../../stores/__tests__/local-storage-mock";
import {
  EXPENSES_CACHE_KEY,
  isMirroredKey,
  mirrorAllToAppState,
  mirrorToAppState,
  writeStoredItem,
} from "../app-state";

vi.mock("@tauri-apps/api/core", () => ({ invoke: vi.fn() }));
const invokeMock = vi.mocked(invoke);

function putCalls(): Array<{ key: string; value: string }> {
  return invokeMock.mock.calls
    .filter(([command]) => command === "put_app_state")
    .map(([, args]) => args as { key: string; value: string });
}

let storage: LocalStorageMock;
beforeEach(() => {
  invokeMock.mockReset();
  invokeMock.mockResolvedValue(undefined);
  storage = installLocalStorage();
});

describe("isMirroredKey", () => {
  it("mirrors akon-money keys in both historical naming styles", () => {
    expect(isMirroredKey("akon-money.categories")).toBe(true);
    expect(isMirroredKey("akon-money:income:v1")).toBe(true);
  });

  it("never mirrors the expense cache or foreign keys", () => {
    expect(isMirroredKey(EXPENSES_CACHE_KEY)).toBe(false);
    expect(isMirroredKey("other-app:thing")).toBe(false);
  });
});

describe("mirrorToAppState", () => {
  it("sends the exact stored string", () => {
    mirrorToAppState("akon-money:metrics:projection-method:v1", "trailing");
    expect(putCalls()).toEqual([
      { key: "akon-money:metrics:projection-method:v1", value: "trailing" },
    ]);
  });

  it("sends nothing for the expense cache", () => {
    mirrorToAppState(EXPENSES_CACHE_KEY, "[]");
    expect(putCalls()).toEqual([]);
  });

  it("does not throw when the backend rejects", async () => {
    invokeMock.mockRejectedValue({ kind: "storage", message: "locked" });
    expect(() => mirrorToAppState("akon-money.categories", "[]")).not.toThrow();
    await Promise.resolve();
  });
});

describe("writeStoredItem", () => {
  it("writes localStorage and mirrors the same string", () => {
    writeStoredItem("akon-money:income:v1", '{"before":"1","now":"2"}');
    expect(storage.getItem("akon-money:income:v1")).toBe('{"before":"1","now":"2"}');
    expect(putCalls()).toEqual([
      { key: "akon-money:income:v1", value: '{"before":"1","now":"2"}' },
    ]);
  });

  it("still mirrors when localStorage refuses the write", () => {
    storage.failWrites = true;
    writeStoredItem("akon-money.showTransactionIds", "1");
    expect(putCalls()).toEqual([{ key: "akon-money.showTransactionIds", value: "1" }]);
  });
});

describe("mirrorAllToAppState", () => {
  it("copies every akon-money key except the cache, byte for byte", () => {
    storage.setItem("akon-money.categories", '["Food","Bills"]');
    storage.setItem("akon-money.modifiableTagIds", "0");
    storage.setItem(EXPENSES_CACHE_KEY, "[{}]");
    storage.setItem("unrelated", "x");

    const count = mirrorAllToAppState();

    expect(count).toBe(2);
    expect(putCalls()).toEqual([
      { key: "akon-money.categories", value: '["Food","Bills"]' },
      { key: "akon-money.modifiableTagIds", value: "0" },
    ]);
  });
});
