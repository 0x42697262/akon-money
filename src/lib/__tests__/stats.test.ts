import { describe, expect, it } from "vitest";
import {
  addMonths,
  cv,
  dayIndexOf,
  dayOfYear,
  daysInYear,
  groupBy,
  isoFromDayIndex,
  linearSlope,
  mean,
  median,
  monthEndDay,
  monthOf,
  monthRange,
  monthUniverse,
  percentile,
  stdPop,
  sum,
  weekdayOf,
  weightedAverage,
} from "../stats";

describe("numeric helpers", () => {
  it("sum/mean handle empty and simple inputs", () => {
    expect(sum([])).toBe(0);
    expect(sum([1, 2, 3])).toBe(6);
    expect(mean([])).toBe(0);
    expect(mean([2, 4])).toBe(3);
  });

  it("stdPop is population std (ddof 0)", () => {
    expect(stdPop([])).toBe(0);
    expect(stdPop([2, 2, 2])).toBe(0);
    expect(stdPop([2, 4, 4, 4, 5, 5, 7, 9])).toBeCloseTo(2, 10);
  });

  it("cv is std/mean, 0 for zero mean", () => {
    expect(cv([])).toBe(0);
    expect(cv([-1, 1])).toBe(0);
    expect(cv([2, 4, 4, 4, 5, 5, 7, 9])).toBeCloseTo(2 / 5, 10);
  });

  it("percentile interpolates linearly (numpy 'linear')", () => {
    expect(percentile([], 50)).toBe(0);
    expect(percentile([7], 90)).toBe(7);
    expect(percentile([1, 2, 3, 4], 50)).toBe(2.5);
    expect(percentile([1, 2, 3, 4], 25)).toBe(1.75);
    expect(median([1, 2, 3])).toBe(2);
  });

  it("linearSlope fits y over 0..n-1", () => {
    expect(linearSlope([])).toBe(0);
    expect(linearSlope([5])).toBe(0);
    expect(linearSlope([1, 2, 3, 4])).toBeCloseTo(1, 10);
    expect(linearSlope([4, 3, 2, 1])).toBeCloseTo(-1, 10);
  });

  it("weightedAverage weights recent values more", () => {
    expect(weightedAverage([])).toBe(0);
    // weights 1,2,3 → (0*1 + 0*2 + 6*3) / 6 = 3
    expect(weightedAverage([0, 0, 6])).toBe(3);
  });
});

describe("day helpers", () => {
  it("dayIndexOf and isoFromDayIndex are inverses", () => {
    const idx = dayIndexOf("2026-07-10");
    expect(isoFromDayIndex(idx)).toBe("2026-07-10");
    expect(dayIndexOf("2026-07-11") - idx).toBe(1);
  });

  it("weekdayOf is Monday-first by name", () => {
    expect(weekdayOf("2026-07-06")).toBe("Monday");
    expect(weekdayOf("2026-07-12")).toBe("Sunday");
  });
});

describe("month helpers", () => {
  it("monthOf slices the key", () => {
    expect(monthOf("2026-07-10")).toBe("2026-07");
  });

  it("addMonths crosses year boundaries", () => {
    expect(addMonths("2026-11", 3)).toBe("2027-02");
    expect(addMonths("2026-01", -1)).toBe("2025-12");
  });

  it("monthRange is inclusive and contiguous", () => {
    expect(monthRange("2025-11", "2026-02")).toEqual([
      "2025-11",
      "2025-12",
      "2026-01",
      "2026-02",
    ]);
  });

  it("monthUniverse spans first to last row month", () => {
    expect(monthUniverse([])).toEqual([]);
    expect(
      monthUniverse([{ date: "2025-12-25" }, { date: "2026-02-01" }])
    ).toEqual(["2025-12", "2026-01", "2026-02"]);
  });
});

describe("year helpers", () => {
  it("knows leap years and month ends", () => {
    expect(daysInYear(2024)).toBe(366);
    expect(daysInYear(2026)).toBe(365);
    expect(monthEndDay(2024, 2)).toBe(29);
    expect(monthEndDay(2026, 2)).toBe(28);
  });

  it("dayOfYear is 1-based", () => {
    expect(dayOfYear("2026-01-01")).toBe(1);
    expect(dayOfYear("2026-12-31")).toBe(365);
  });
});

describe("groupBy", () => {
  it("groups by key preserving first-seen order", () => {
    const rows = [
      { k: "b", v: 1 },
      { k: "a", v: 2 },
      { k: "b", v: 3 },
    ];
    const grouped = groupBy(rows, (r) => r.k);
    expect([...grouped.keys()]).toEqual(["b", "a"]);
    expect(grouped.get("b")!.map((r) => r.v)).toEqual([1, 3]);
  });
});
