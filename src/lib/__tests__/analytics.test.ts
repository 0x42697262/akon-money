import { beforeEach, describe, expect, it } from "vitest";
import {
  analyze,
  compareTags,
  filterByDateRange,
  isSpendingExpense,
  localDateKey,
  normalize,
  percentile,
  UNCATEGORIZED,
} from "../analytics";
import { expense, expenses, resetIds, tag } from "./fixtures";

beforeEach(resetIds);

describe("percentile", () => {
  it("returns 0 for an empty list", () => {
    expect(percentile([], 50)).toBe(0);
  });

  it("returns the single value regardless of p", () => {
    expect(percentile([42], 10)).toBe(42);
    expect(percentile([42], 90)).toBe(42);
  });

  it("linearly interpolates like numpy's default", () => {
    expect(percentile([1, 2, 3, 4], 50)).toBeCloseTo(2.5, 10);
    expect(percentile([1, 2, 3, 4], 25)).toBeCloseTo(1.75, 10);
    expect(percentile([10, 20, 30], 100)).toBe(30);
    expect(percentile([10, 20, 30], 0)).toBe(10);
  });

  it("does not mutate its input", () => {
    const xs = [3, 1, 2];
    percentile(xs, 50);
    expect(xs).toEqual([3, 1, 2]);
  });
});

describe("normalize", () => {
  it("maps an expense to major units with its primary tag", () => {
    const food = tag({ name: "Grocery", category: "Food", color: "#f00" });
    const [t] = normalize([expense({ amount: 50, date: "2026-01-15", tags: [food] })]);
    expect(t.amount).toBe(50);
    expect(t.category).toBe("Grocery");
    expect(t.superCategory).toBe("Food");
    expect(t.color).toBe("#f00");
    expect(t.date).toBe("2026-01-15");
    expect(t.isSpending).toBe(true);
  });

  it("labels untagged expenses Uncategorized and treats them as spending", () => {
    const [t] = normalize([expense({ amount: 10, date: "2026-01-01" })]);
    expect(t.category).toBe(UNCATEGORIZED);
    expect(t.superCategory).toBe(UNCATEGORIZED);
    expect(t.isSpending).toBe(true);
  });

  it("is not spending as soon as any tag is a transfer", () => {
    const savings = tag({ name: "Savings", is_transfer: true });
    const grocery = tag({ name: "Grocery" });
    const allTransfer = normalize([expense({ amount: 100, date: "2026-01-01", tags: [savings] })]);
    const mixed = normalize([
      expense({ amount: 100, date: "2026-01-02", tags: [savings, grocery] }),
    ]);
    expect(allTransfer[0].isSpending).toBe(false);
    // A transfer tag excludes the transaction even alongside an ordinary tag.
    expect(mixed[0].isSpending).toBe(false);
  });

  it("sorts by day then id", () => {
    const out = normalize(
      expenses([
        { id: 2, amount: 1, date: "2026-01-05" },
        { id: 1, amount: 1, date: "2026-01-01" },
        { id: 3, amount: 1, date: "2026-01-05" },
      ])
    );
    expect(out.map((t) => t.id)).toEqual([1, 2, 3]);
  });
});

describe("isSpendingExpense", () => {
  it("counts untagged expenses as spending", () => {
    expect(isSpendingExpense(expense({ amount: 10, date: "2026-01-01" }))).toBe(true);
  });

  it("counts an expense whose tags are all ordinary as spending", () => {
    const grocery = tag({ name: "Grocery" });
    expect(isSpendingExpense(expense({ amount: 10, date: "2026-01-01", tags: [grocery] }))).toBe(true);
  });

  it("ignores an expense as soon as one tag is a transfer", () => {
    const grocery = tag({ name: "Grocery" });
    const savings = tag({ name: "Savings", is_transfer: true });
    // A single transfer tag excludes the transaction, even mixed with real tags.
    expect(
      isSpendingExpense(expense({ amount: 10, date: "2026-01-01", tags: [savings, grocery] }))
    ).toBe(false);
  });

  it("ignores an expense whose every tag is a transfer tag", () => {
    const savings = tag({ name: "Savings", is_transfer: true });
    const loss = tag({ name: "Loss", is_transfer: true });
    expect(
      isSpendingExpense(expense({ amount: 10, date: "2026-01-01", tags: [savings, loss] }))
    ).toBe(false);
  });
});

describe("compareTags", () => {
  const food = tag({ name: "Grocery", color: "#f00", id: 1 });
  const coffee = tag({ name: "Coffee", color: "#0f0", id: 2 });
  const records = [
    expense({ amount: 100, date: "2026-01-05", tags: [food] }),
    expense({ amount: 300, date: "2026-02-10", tags: [food, coffee] }), // counts under both
    expense({ amount: 50, date: "2026-02-20", tags: [coffee] }),
    expense({ amount: 20, date: "2026-02-25" }), // untagged
  ];

  it("totals each tag by full expense amount (exposure) and counts txns", () => {
    const { rows } = compareTags(records, [
      { id: 1, name: "Grocery", color: "#f00" },
      { id: 2, name: "Coffee", color: "#0f0" },
    ]);
    const [grocery, coffeeRow] = rows;
    expect(grocery.total).toBe(400); // 100 + 300 (the shared expense counts fully)
    expect(grocery.count).toBe(2);
    expect(grocery.avg).toBe(200);
    expect(coffeeRow.total).toBe(350); // 300 + 50
    expect(coffeeRow.count).toBe(2);
  });

  it("computes share against total outflows (each expense counted once)", () => {
    const { rows, grandTotal } = compareTags(records, [{ id: 1, name: "Grocery", color: "#f00" }]);
    expect(grandTotal).toBe(470); // 100 + 300 + 50 + 20
    expect(rows[0].share).toBeCloseTo((400 / 470) * 100, 10);
  });

  it("aligns monthly series to a shared contiguous month axis", () => {
    const { months, rows } = compareTags(records, [
      { id: 1, name: "Grocery", color: "#f00" },
      { id: 2, name: "Coffee", color: "#0f0" },
    ]);
    expect(months).toEqual(["2026-01", "2026-02"]);
    expect(rows[0].values).toEqual([100, 300]); // grocery: Jan 100, Feb 300
    expect(rows[1].values).toEqual([0, 350]); // coffee: none in Jan, 350 in Feb
  });

  it("returns zeroed rows for a tag with no matching expenses", () => {
    const { rows } = compareTags(records, [{ id: 99, name: "Unused", color: "#00f" }]);
    expect(rows[0].total).toBe(0);
    expect(rows[0].count).toBe(0);
    expect(rows[0].avg).toBe(0);
    expect(rows[0].share).toBe(0);
  });

  it("handles no records", () => {
    const c = compareTags([], [{ id: 1, name: "Grocery", color: "#f00" }]);
    expect(c.months).toEqual([]);
    expect(c.grandTotal).toBe(0);
    expect(c.rows[0].total).toBe(0);
  });
});

describe("filterByDateRange", () => {
  const rows = expenses([
    { amount: 1, date: "2026-01-01" },
    { amount: 1, date: "2026-02-15" },
    { amount: 1, date: "2026-03-31" },
  ]);

  it("returns everything for an empty range", () => {
    expect(filterByDateRange(rows, "", "")).toHaveLength(3);
  });

  it("clips inclusively on both bounds", () => {
    expect(filterByDateRange(rows, "2026-02-01", "2026-03-31")).toHaveLength(2);
    expect(filterByDateRange(rows, "2026-02-15", "2026-02-15")).toHaveLength(1);
  });

  it("supports open-ended bounds", () => {
    expect(filterByDateRange(rows, "2026-02-01", "")).toHaveLength(2);
    expect(filterByDateRange(rows, "", "2026-01-31")).toHaveLength(1);
  });
});

describe("localDateKey", () => {
  it("formats a local wall-clock timestamp as YYYY-MM-DD", () => {
    expect(localDateKey("2026-07-09T12:00:00")).toBe("2026-07-09");
  });
});

describe("analyze", () => {
  const food = tag({ name: "Grocery", category: "Food" });
  const bills = tag({ name: "Rent", category: "Bills" });
  const records = expenses([
    { amount: 100, date: "2026-01-05", tags: [food] },
    { amount: 200, date: "2026-01-05", tags: [bills] },
    { amount: 50, date: "2026-01-06", tags: [food] },
  ]);

  it("computes baseline totals and averages", () => {
    const r = analyze(records);
    expect(r.baseline.total_outflows).toBe(350);
    expect(r.baseline.num_transactions).toBe(3);
    expect(r.baseline.active_spending_days).toBe(2);
    expect(r.baseline.avg_per_transaction).toBeCloseTo(350 / 3, 10);
  });

  it("rolls up categories by tag, excluding Uncategorized", () => {
    const r = analyze(records);
    const grocery = r.categories.find((c) => c.name === "Grocery");
    expect(grocery?.total).toBe(150);
    expect(grocery?.count).toBe(2);
    expect(r.categories.some((c) => c.name === UNCATEGORIZED)).toBe(false);
  });

  it("partitions every transaction into exactly one spending tier", () => {
    const r = analyze(records);
    const tierTotal = r.tiers.reduce((s, t) => s + t.total, 0);
    const tierCount = r.tiers.reduce((s, t) => s + t.count, 0);
    expect(tierTotal).toBeCloseTo(350, 10);
    expect(tierCount).toBe(3);
  });

  it("reports no history for a single-month dataset", () => {
    expect(analyze(records).hasEnoughHistory).toBe(false);
    expect(analyze([]).monthCount).toBe(0);
  });
});
