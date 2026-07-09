import { beforeEach, describe, expect, it } from "vitest";
import {
  applyScenario,
  extendedMetrics,
  type ScenarioCategory,
} from "../extended-metrics";
import { expense, expenses, resetIds, series, tag } from "./fixtures";

beforeEach(resetIds);

describe("extendedMetrics — scope & true spending", () => {
  it("returns empty reports for no records", () => {
    const r = extendedMetrics([]);
    expect(r.transactions).toEqual([]);
    expect(r.yearEnd).toBeNull();
    expect(r.scenarios.categories).toEqual([]);
    expect(r.projection.forecast).toEqual([]);
    expect(r.insights).toEqual([]);
  });

  it("excludes transfer-only expenses from every metric", () => {
    const savings = tag({ name: "Savings", is_transfer: true });
    const r = extendedMetrics([
      expense({ amount: 100, date: "2026-01-01", tags: [savings] }),
      expense({ amount: 100, date: "2026-01-02", tags: [savings] }),
    ]);
    expect(r.transactions).toEqual([]);
  });
});

describe("z-score anomalies", () => {
  it("flags an outlier in a category with enough history", () => {
    const coffee = tag({ name: "Coffee", category: "Food" });
    const records = series("2026-01-01", [100, 100, 100, 100, 100, 100, 5000], coffee);
    const { zScore } = extendedMetrics(records);
    expect(zScore.anomalies).toHaveLength(1);
    const a = zScore.anomalies[0];
    expect(a.amount).toBe(5000);
    expect(a.category).toBe("Coffee");
    expect(a.z).toBeGreaterThan(2);
    expect(a.badge).toBe("Notable"); // 2 < z < 3
    expect(a.median).toBe(100);
    expect(a.multipleOfMedian).toBe(50);
  });

  it("never flags a category with fewer than three transactions", () => {
    const rare = tag({ name: "Rare", category: "Misc" });
    const records = expenses([
      { amount: 10, date: "2026-01-01", tags: [rare] },
      { amount: 9000, date: "2026-01-02", tags: [rare] },
    ]);
    const { zScore } = extendedMetrics(records);
    expect(zScore.anomalies).toHaveLength(0);
  });
});

describe("rolling-baseline anomalies", () => {
  it("labels a return after a 30+ day gap a Fresh return", () => {
    const gym = tag({ name: "Gym", category: "Health" });
    const records = expenses([
      { amount: 100, date: "2026-01-01", tags: [gym] },
      { amount: 100, date: "2026-02-15", tags: [gym] }, // 45 days later
    ]);
    const { rolling } = extendedMetrics(records);
    const flagged = rolling.anomalies.find((a) => a.category === "Gym");
    expect(flagged?.label).toBe("Fresh return");
    expect(flagged?.gapDays).toBe(45);
    const lane = rolling.reactivations.find((l) => l.category === "Gym");
    expect(lane?.marks).toHaveLength(1);
  });

  it("labels a 3x jump over the recent median a Spike", () => {
    const lunch = tag({ name: "Lunch", category: "Food" });
    const records = series("2026-01-01", [100, 100, 100, 100, 100, 500], lunch);
    const { rolling } = extendedMetrics(records);
    const spike = rolling.anomalies.find((a) => a.amount === 500);
    expect(spike?.label).toBe("Spike");
    expect(spike?.gapDays).toBe(1);
  });
});

describe("impulse score", () => {
  const snacks = tag({ name: "Snacks", category: "Food" });

  it("counts transactions at or below the threshold in active categories", () => {
    const records = expenses([
      { amount: 50, date: "2026-01-05", tags: [snacks] },
      { amount: 80, date: "2026-01-06", tags: [snacks] },
      { amount: 300, date: "2026-01-07", tags: [snacks] }, // above threshold
    ]);
    const { impulse } = extendedMetrics(records, { impulseThreshold: 200 });
    expect(impulse.threshold).toBe(200);
    expect(impulse.count).toBe(2);
    expect(impulse.total).toBe(130);
    expect(impulse.average).toBe(65);
    expect(impulse.rate).toBeCloseTo((2 / 3) * 100, 6);
  });

  it("marks essential categories as not discretionary by default", () => {
    const rent = tag({ name: "Rent", category: "Bills" });
    const records = series("2026-01-01", [1000, 1000, 1000], rent);
    const { impulse } = extendedMetrics(records);
    const cat = impulse.availableCategories.find((c) => c.category === "Rent");
    expect(cat?.defaultIncluded).toBe(false);
  });
});

describe("spending momentum", () => {
  it("is a neutral spender with no large purchases", () => {
    const shop = tag({ name: "Shopping", category: "Wants" });
    const records = series("2026-01-01", [100, 100, 100, 100, 100], shop);
    const { momentum } = extendedMetrics(records);
    expect(momentum.events).toEqual([]);
    expect(momentum.averageRatio).toBe(1);
    expect(momentum.label).toBe("neutral spender");
  });

  it("captures a large purchase and its surrounding weeks", () => {
    const shop = tag({ name: "Shopping", category: "Wants" });
    const records = [
      ...series("2026-01-01", [100, 100, 100, 100, 100, 100, 100], shop),
      expense({ amount: 5000, date: "2026-01-08", tags: [shop] }),
      ...series("2026-01-09", [100, 100, 100, 100, 100, 100, 100], shop),
    ];
    const { momentum } = extendedMetrics(records);
    expect(momentum.largeThreshold).toBe(2000);
    expect(momentum.events).toHaveLength(1);
    const e = momentum.events[0];
    expect(e.amount).toBe(5000);
    expect(e.preTotal).toBe(700);
    expect(e.postTotal).toBe(700);
    expect(e.ratio).toBeCloseTo(700 / ((6400 / 15) * 7), 6);
  });
});

describe("next-month projection", () => {
  it("forecasts three months from the weighted recent average", () => {
    const shop = tag({ name: "Shopping", category: "Wants" });
    const records = expenses([
      { amount: 100, date: "2026-01-15", tags: [shop] },
      { amount: 200, date: "2026-02-15", tags: [shop] },
      { amount: 300, date: "2026-03-15", tags: [shop] },
      { amount: 400, date: "2026-04-15", tags: [shop] },
    ]);
    const { projection } = extendedMetrics(records); // default method = weighted
    expect(projection.method).toBe("weighted");
    expect(projection.forecast).toHaveLength(3);
    expect(projection.nextMonth?.month).toBe("2026-05");
    expect(projection.nextMonth?.central).toBeCloseTo(300, 6); // weighted avg of 100..400
    expect(projection.threeMonthAverage).toBeCloseTo(300, 6);
    expect(projection.directionPct).toBeCloseTo(0, 6);
  });
});

describe("year-end forecast", () => {
  it("projects the annual total and compares to the prior year", () => {
    const shop = tag({ name: "Shopping", category: "Wants" });
    const prior = series("2025-01-15", Array(12).fill(1000), shop, 30); // 12 * 1000
    const current = series("2026-01-15", Array(6).fill(1000), shop, 30); // Jan..Jun 2026
    const { yearEnd } = extendedMetrics([...prior, ...current]);
    expect(yearEnd).not.toBeNull();
    expect(yearEnd?.year).toBe(2026);
    expect(yearEnd?.ytd).toBe(6000);
    expect(yearEnd?.priorYearAnnual).toBe(12000);
    // 6 months of ₱1000, extrapolated across a 365-day year.
    const asOfDay = yearEnd?.asOfDay ?? 0;
    expect(yearEnd?.projectedAnnual).toBeCloseTo((6000 / asOfDay) * 365, 4);
  });
});

describe("range scoping", () => {
  const shop = tag({ name: "Shopping", category: "Wants" });
  const dataset = (): ReturnType<typeof series> => [
    ...series("2025-01-15", Array(12).fill(1000), shop, 30), // 12k across all of 2025
    ...series("2026-01-15", Array(6).fill(1000), shop, 30), // Jan–Jun 2026
  ];

  it("clips the range-scoped metrics to the window", () => {
    const r = extendedMetrics(dataset(), { from: "2026-01-01", to: "2026-12-31" });
    expect(r.transactions).toHaveLength(6); // only 2026 rows
    expect(r.projection.actual.every((m) => m.month.startsWith("2026"))).toBe(true);
  });

  it("keeps prior-year context for year-end even under a clip", () => {
    const r = extendedMetrics(dataset(), { from: "2026-01-01", to: "2026-12-31" });
    // The 2025 rows fall outside the window but must still anchor the comparison,
    // otherwise a filtered dashboard shows a meaningless ₱0 prior year.
    expect(r.yearEnd?.year).toBe(2026);
    expect(r.yearEnd?.priorYearAnnual).toBe(12000);
  });

  it("returns everything when no window is given", () => {
    const r = extendedMetrics(dataset());
    expect(r.transactions).toHaveLength(18);
  });
});

describe("applyScenario", () => {
  const cats: ScenarioCategory[] = [
    {
      category: "Shopping",
      color: "#f00",
      baselineMonthly: 1000,
      baselineAnnual: 12000,
      medianMonthly: 800,
      priorAnnual: 10000,
    },
  ];

  it("halves annual spend with a multiplier rule", () => {
    const impact = applyScenario(cats, [{ category: "Shopping", type: "multiplier", value: 0.5 }]);
    expect(impact.scenarioAnnual).toBe(6000);
    expect(impact.savings).toBe(6000);
  });

  it("caps annual spend at a monthly ceiling", () => {
    const impact = applyScenario(cats, [{ category: "Shopping", type: "cap-monthly", value: 500 }]);
    expect(impact.scenarioAnnual).toBe(6000); // 500 * 12
    expect(impact.savings).toBe(6000);
  });

  it("zeroes out a number of months", () => {
    const impact = applyScenario(cats, [{ category: "Shopping", type: "zero-months", value: 3 }]);
    expect(impact.scenarioAnnual).toBe(9000); // 1000 * (12 - 3)
    expect(impact.savings).toBe(3000);
  });

  it("compounds savings at 6% for the horizon years", () => {
    const impact = applyScenario(cats, [{ category: "Shopping", type: "multiplier", value: 0.5 }]);
    const y1 = impact.compound.find((c) => c.year === 1);
    const y5 = impact.compound.find((c) => c.year === 5);
    expect(y1?.value).toBe(6000);
    expect(y5?.value).toBeCloseTo(6000 * (((1.06) ** 5 - 1) / 0.06), 4);
  });

  it("never reports negative savings when spend increases", () => {
    const impact = applyScenario(cats, [{ category: "Shopping", type: "multiplier", value: 2 }]);
    expect(impact.savings).toBe(0);
    expect(impact.scenarioAnnual).toBe(24000);
  });
});
