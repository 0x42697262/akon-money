import { beforeEach, describe, expect, it } from "vitest";
import { nextTick } from "vue";
import {
  installLocalStorage,
  type LocalStorageMock,
} from "../../stores/__tests__/local-storage-mock";
import { boolCodec, useLocalStorageRef } from "../useLocalStorageRef";

let storage: LocalStorageMock;
beforeEach(() => {
  storage = installLocalStorage();
});

describe("useLocalStorageRef (JSON codec)", () => {
  it("starts from the default when nothing is stored", () => {
    const v = useLocalStorageRef("k", 42);
    expect(v.value).toBe(42);
  });

  it("reads an existing JSON value", () => {
    storage.setItem("k", JSON.stringify([1, 2, 3]));
    const v = useLocalStorageRef<number[]>("k", []);
    expect(v.value).toEqual([1, 2, 3]);
  });

  it("persists changes (deep) as JSON", async () => {
    const v = useLocalStorageRef<{ n: number }>("k", { n: 1 });
    v.value.n = 2; // deep mutation, not replacement
    await nextTick();
    expect(storage.getItem("k")).toBe(JSON.stringify({ n: 2 }));
  });

  it("falls back to the default on malformed JSON", () => {
    storage.setItem("k", "{not json");
    const v = useLocalStorageRef("k", "fallback");
    expect(v.value).toBe("fallback");
  });

  it("rejects stored values that fail validation", () => {
    storage.setItem("k", JSON.stringify("not-an-array"));
    const v = useLocalStorageRef<string[]>("k", ["default"], {
      validate: (x) => Array.isArray(x),
    });
    expect(v.value).toEqual(["default"]);
  });

  it("keeps working when writes fail (best-effort persistence)", async () => {
    const v = useLocalStorageRef("k", 1);
    storage.failWrites = true;
    v.value = 2;
    await nextTick();
    expect(v.value).toBe(2); // the ref itself is unaffected
  });
});

describe("useLocalStorageRef (custom codecs)", () => {
  it("boolCodec keeps the historical '1'/'0' format", async () => {
    storage.setItem("flag", "1");
    const v = useLocalStorageRef("flag", false, { codec: boolCodec });
    expect(v.value).toBe(true);

    v.value = false;
    await nextTick();
    expect(storage.getItem("flag")).toBe("0");
  });

  it("a raw-string codec can reject unknown stored values", () => {
    storage.setItem("method", "bogus");
    const v = useLocalStorageRef<"a" | "b">("method", "a", {
      codec: {
        read: (raw) => (raw === "a" || raw === "b" ? raw : undefined),
        write: (x) => x,
      },
    });
    expect(v.value).toBe("a");
  });
});
