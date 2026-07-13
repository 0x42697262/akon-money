import { describe, expect, it } from "vitest";
import {
  cycleTri,
  emptyTri,
  isTriFilter,
  triActive,
  triCount,
  triMatches,
  triMatchesKey,
  triStateOf,
  type TriFilter,
} from "../tri-filter";

describe("cycleTri", () => {
  it("cycles off → include → exclude → off", () => {
    let f = emptyTri<string>();
    expect(triStateOf(f, "a")).toBe("off");
    f = cycleTri(f, "a");
    expect(triStateOf(f, "a")).toBe("include");
    expect(f.include).toEqual(["a"]);
    f = cycleTri(f, "a");
    expect(triStateOf(f, "a")).toBe("exclude");
    expect(f.include).toEqual([]);
    expect(f.exclude).toEqual(["a"]);
    f = cycleTri(f, "a");
    expect(triStateOf(f, "a")).toBe("off");
    expect(f).toEqual(emptyTri());
  });

  it("does not mutate the input", () => {
    const f = emptyTri<string>();
    const next = cycleTri(f, "a");
    expect(f).toEqual({ include: [], exclude: [] });
    expect(next).not.toBe(f);
  });

  it("tracks several keys independently", () => {
    let f = emptyTri<string>();
    f = cycleTri(f, "a"); // include a
    f = cycleTri(f, "b"); // include b
    f = cycleTri(f, "b"); // exclude b
    expect(f.include).toEqual(["a"]);
    expect(f.exclude).toEqual(["b"]);
  });

  it("works with numeric keys (tag ids)", () => {
    let f = emptyTri<number>();
    f = cycleTri(f, 7);
    expect(triStateOf(f, 7)).toBe("include");
    f = cycleTri(f, 7);
    expect(f.exclude).toEqual([7]);
  });
});

describe("triActive / triCount", () => {
  it("is inactive only when nothing is included or excluded", () => {
    expect(triActive(emptyTri())).toBe(false);
    expect(triActive({ include: ["a"], exclude: [] })).toBe(true);
    expect(triActive({ include: [], exclude: ["a"] })).toBe(true);
    expect(triCount({ include: ["a", "b"], exclude: ["c"] })).toBe(3);
  });
});

describe("triMatchesKey (single-key items)", () => {
  it("passes everything when the filter is empty", () => {
    const f = emptyTri<string>();
    expect(triMatchesKey(f, "mon")).toBe(true);
  });

  it("shows only included keys when includes are active", () => {
    const f: TriFilter = { include: ["mon", "tue"], exclude: [] };
    expect(triMatchesKey(f, "mon")).toBe(true);
    expect(triMatchesKey(f, "wed")).toBe(false);
  });

  it("hides excluded keys, showing the rest", () => {
    const f: TriFilter = { include: [], exclude: ["sun"] };
    expect(triMatchesKey(f, "sun")).toBe(false);
    expect(triMatchesKey(f, "mon")).toBe(true);
  });

  it("lets exclude win over include", () => {
    const f: TriFilter = { include: ["mon"], exclude: ["tue"] };
    expect(triMatchesKey(f, "mon")).toBe(true);
    expect(triMatchesKey(f, "tue")).toBe(false); // excluded even though not in include
    expect(triMatchesKey(f, "wed")).toBe(false); // include active, not listed
  });
});

describe("triMatches (multi-key items, e.g. an expense's tags)", () => {
  it("hides an item as soon as it carries an excluded key", () => {
    const f: TriFilter<number> = { include: [], exclude: [5] };
    expect(triMatches(f, [1, 2])).toBe(true);
    expect(triMatches(f, [1, 5])).toBe(false); // has an excluded tag
  });

  it("requires at least one included key when includes are active", () => {
    const f: TriFilter<number> = { include: [1, 2], exclude: [] };
    expect(triMatches(f, [2, 9])).toBe(true);
    expect(triMatches(f, [9])).toBe(false);
  });

  it("combines include and exclude", () => {
    const f: TriFilter<number> = { include: [1], exclude: [9] };
    expect(triMatches(f, [1])).toBe(true);
    expect(triMatches(f, [1, 9])).toBe(false); // excluded tag wins
    expect(triMatches(f, [2])).toBe(false); // no included tag
  });
});

describe("isTriFilter", () => {
  it("accepts well-formed filters and rejects junk", () => {
    expect(isTriFilter({ include: [], exclude: [] })).toBe(true);
    expect(isTriFilter({ include: ["a"], exclude: ["b"] })).toBe(true);
    expect(isTriFilter(null)).toBe(false);
    expect(isTriFilter(["a"])).toBe(false);
    expect(isTriFilter({ include: [] })).toBe(false);
  });
});
