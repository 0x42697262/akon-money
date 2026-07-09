import { describe, expect, it } from "vitest";
import { applyTagEdit, needsTagEdit } from "../tag-edit";

describe("applyTagEdit — add (force union)", () => {
  it("appends new tags, preserving existing order", () => {
    expect(applyTagEdit([1, 2], [3], "add")).toEqual([1, 2, 3]);
  });

  it("is idempotent when the tag is already present", () => {
    expect(applyTagEdit([1, 2], [2], "add")).toEqual([1, 2]);
  });

  it("de-duplicates picked tags", () => {
    expect(applyTagEdit([1], [2, 2, 3], "add")).toEqual([1, 2, 3]);
  });
});

describe("applyTagEdit — remove (force difference)", () => {
  it("drops the picked tags", () => {
    expect(applyTagEdit([1, 2, 3], [2], "remove")).toEqual([1, 3]);
  });

  it("is idempotent when the tag is already absent", () => {
    expect(applyTagEdit([1, 3], [2], "remove")).toEqual([1, 3]);
  });

  it("can clear every tag", () => {
    expect(applyTagEdit([1, 2], [1, 2], "remove")).toEqual([]);
  });
});

describe("needsTagEdit", () => {
  it("add: true only when some picked tag is missing", () => {
    expect(needsTagEdit([1, 2], [3], "add")).toBe(true);
    expect(needsTagEdit([1, 2], [2], "add")).toBe(false);
    expect(needsTagEdit([1, 2], [1, 3], "add")).toBe(true);
  });

  it("remove: true only when some picked tag is present", () => {
    expect(needsTagEdit([1, 2], [2], "remove")).toBe(true);
    expect(needsTagEdit([1, 2], [3], "remove")).toBe(false);
  });
});
