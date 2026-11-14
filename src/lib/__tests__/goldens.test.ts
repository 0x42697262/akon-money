import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { describe, expect, it } from "vitest";
import type { ExpenseRecord, Tag } from "../api";
import {
  analyze,
  categorySeries,
  compareTags,
  filterByDateRange,
  lifestyleInflation,
} from "../analytics";
import { extendedMetrics, type ExtendedMetricsReport } from "../extended-metrics";

const FIXTURE_TIME_ZONE = "Asia/Manila";
const MANILA_OFFSET_MINUTES = -480;
process.env.TZ = FIXTURE_TIME_ZONE;

const UPDATE_FLAG = "UPDATE_GOLDENS";
const FIXTURES_DIR = resolve(process.cwd(), "tests/fixtures");
const GOLDENS_DIR = join(FIXTURES_DIR, "goldens");
const EXPENSES_FILE = "synthetic-expenses.json";
const TAGS_FILE = "synthetic-tags.json";
const JSON_INDENT = 1;

const LAST_DAY = "2026-11-14";
const THIS_MONTH = { from: "2026-11-01", to: LAST_DAY };
const LAST_90_DAYS = { from: "2026-08-17", to: LAST_DAY };
const YEAR_2025 = { from: "2025-01-01", to: "2025-12-31" };
const INCOME_BEFORE = 45_000;
const INCOME_NOW = 52_000;
const IMPULSE_THRESHOLD = 500;
const IMPULSE_CATEGORIES = ["Daily Food", "Coffee", "Snacks"];
const COMPARED_TAG_NAMES = ["Daily Food", "Coffee", "Grocery"];

const records = JSON.parse(readFileSync(join(FIXTURES_DIR, EXPENSES_FILE), "utf8")) as ExpenseRecord[];
const tags = JSON.parse(readFileSync(join(FIXTURES_DIR, TAGS_FILE), "utf8")) as Tag[];
const within = (range: { from: string; to: string }) => filterByDateRange(records, range.from, range.to);
const comparedTags = COMPARED_TAG_NAMES.map((name) => {
  const tag = tags.find((candidate) => candidate.name === name);
  if (!tag) throw new Error(`fixture tag missing: ${name}`);
  return { id: tag.id, name: tag.name, color: tag.color };
});

const projectionSections = (report: ExtendedMetricsReport) => ({
  projection: report.projection,
  scenarios: report.scenarios,
  insights: report.insights,
});
const impulseSections = (report: ExtendedMetricsReport) => ({
  impulse: report.impulse,
  insights: report.insights,
});

const CASES: ReadonlyArray<readonly [string, () => unknown]> = [
  ["analyze-all", () => analyze(records)],
  ["analyze-this-month", () => analyze(within(THIS_MONTH))],
  ["analyze-last-90-days", () => analyze(within(LAST_90_DAYS))],
  ["analyze-2025", () => analyze(within(YEAR_2025))],
  ["extended-weighted", () => extendedMetrics(records)],
  ["extended-trailing", () => projectionSections(extendedMetrics(records, { projectionMethod: "trailing" }))],
  ["extended-linear", () => projectionSections(extendedMetrics(records, { projectionMethod: "linear" }))],
  ["extended-last-90-days", () => extendedMetrics(records, LAST_90_DAYS)],
  [
    "extended-impulse-food-500",
    () =>
      impulseSections(
        extendedMetrics(records, {
          impulseThreshold: IMPULSE_THRESHOLD,
          impulseCategories: IMPULSE_CATEGORIES,
        })
      ),
  ],
  ["lifestyle-inflation-all", () => lifestyleInflation(records, INCOME_NOW / INCOME_BEFORE)],
  ["lifestyle-inflation-2025", () => lifestyleInflation(within(YEAR_2025), INCOME_NOW / INCOME_BEFORE)],
  ["category-series-daily-food", () => categorySeries(records, "Daily Food")],
  ["category-series-coffee", () => categorySeries(records, "Coffee")],
  ["compare-tags-all", () => compareTags(records, comparedTags)],
  ["compare-tags-2025", () => compareTags(within(YEAR_2025), comparedTags)],
];

function encodeNonFinite(_key: string, value: unknown): unknown {
  return typeof value === "number" && !Number.isFinite(value) ? String(value) : value;
}

function serialize(value: unknown): string {
  return `${JSON.stringify(value, encodeNonFinite, JSON_INDENT)}\n`;
}

const updating = process.env[UPDATE_FLAG] === "1";

describe("analytics goldens (judges for the Rust port)", () => {
  it(`runs in ${FIXTURE_TIME_ZONE}`, () => {
    expect(new Date(`${LAST_DAY}T00:00:00Z`).getTimezoneOffset()).toBe(MANILA_OFFSET_MINUTES);
  });

  it.each(CASES)("%s matches its golden", (name, compute) => {
    const file = join(GOLDENS_DIR, `${name}.json`);
    const actual = serialize(compute());
    if (updating) {
      mkdirSync(GOLDENS_DIR, { recursive: true });
      writeFileSync(file, actual);
    }
    expect(existsSync(file), `missing ${file}; run \`pnpm goldens\``).toBe(true);
    expect(actual === readFileSync(file, "utf8"), `${name} differs from its golden`).toBe(true);
  });
});
