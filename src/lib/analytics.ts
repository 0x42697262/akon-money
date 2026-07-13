// Personal spending analytics engine.
//
// Pure functions over normalized data — no I/O, no framework — so the math can
// be unit-tested on its own. Implements the tiers from the metrics spec, mapped
// onto this app's data model:
//
//   spec "super-category"    -> tag.category  (Food, Bills, Banking, Giving, …)
//   spec "detailed category" -> tag.name      (Grocery, Rent, ATM Fees, …)
//   spec "amount"            -> expense amount in MAJOR units (pesos), float
//
// An expense can carry several tags. Two representations keep the math honest:
//   • Transaction level (`Txn`): one row per expense, FULL amount. Drives counts,
//     percentiles, spending tiers, time totals, streaks, top transactions AND
//     true-spending — everything that must sum to the real total.
//   • Allocation level (`Alloc`): one row per (expense, tag). Tags are LABELS,
//     never a way to carve up money, so each tag carries the expense's FULL
//     amount (see SPLIT_EVENLY). Drives category rollups: a multi-tag expense
//     is counted under each of its tags, so category shares can exceed 100%.
// Untagged expenses become a single "Uncategorized" allocation: in totals, out
// of category rollups, per the spec.

import type { ExpenseRecord } from "./api";
import {
  cv,
  isoFromDayIndex,
  linearSlope,
  mean,
  monthOf,
  monthUniverse,
  pad,
  percentile,
  sum,
  weekdayOf,
  WEEKDAYS,
} from "./stats";

// Re-exported so existing importers of `percentile` from this module keep working.
export { percentile };

// ── Configuration ──────────────────────────────────────────────────────────

// Whether a tagged amount counts as spending is now a per-tag flag
// (`tag.is_transfer`), editable in the Tags screen — see `allocate`.

export const UNCATEGORIZED = "Uncategorized";

/**
 * Multi-tag attribution. `false` (our model) treats tags purely as labels:
 * every tag carries the expense's FULL amount, so a ₱1,000 expense with 2 tags
 * counts ₱1,000 under each ("exposure" view) — category shares can exceed 100%.
 * `true` instead splits the amount evenly across tags (₱500 each) so shares sum
 * to 100%. Flip this to switch strategies. Either way, transaction-level metrics
 * (totals, averages, percentiles, tiers, true spending) use the full amount ONCE
 * per expense, so they never double-count.
 */
const SPLIT_EVENLY = false;

/**
 * Spending tiers in MAJOR currency units (pesos), ascending. `max` is the
 * inclusive upper bound; each tier's lower bound is the previous tier's `max`
 * (exclusive). Bounds are contiguous so every amount — including fractional
 * ones like 20.50 — lands in exactly one bucket.
 */
export interface SpendingTier {
  label: string;
  max: number; // inclusive upper bound (Infinity for the open-ended top bucket)
}
export const SPENDING_TIERS: SpendingTier[] = [
  { label: "Micro", max: 20 },
  { label: "Small", max: 100 },
  { label: "Medium", max: 500 },
  { label: "Large", max: 1000 },
  { label: "Major", max: 5000 },
  { label: "Massive", max: Infinity },
];

// ── Normalized rows ─────────────────────────────────────────────────────────

export interface Txn {
  id: number;
  /** Local calendar date, YYYY-MM-DD. */
  date: string;
  /** Days since the Unix epoch (UTC-based, DST-safe) for the local date. */
  dayIndex: number;
  /** Amount in major units (pesos), float — the FULL expense amount. */
  amount: number;
  /** Detailed category (primary tag name) or "Uncategorized". */
  category: string;
  /** Super-category (primary tag category) or "Uncategorized". */
  superCategory: string;
  color: string;
  /** True spending unless any of the expense's tags is a transfer. */
  isSpending: boolean;
}

interface Alloc {
  date: string;
  dayIndex: number;
  amount: number; // this tag's share of the expense
  category: string;
  superCategory: string;
  color: string;
  isSpending: boolean;
}

function localDate(iso: string): { y: number; m: number; d: number } {
  const dt = new Date(iso);
  return { y: dt.getFullYear(), m: dt.getMonth() + 1, d: dt.getDate() };
}

/** Days since epoch for a y/m/d, computed in UTC so DST never shifts it. */
function dayIndexOf(y: number, m: number, d: number): number {
  return Math.floor(Date.UTC(y, m - 1, d) / 86_400_000);
}

/** Local YYYY-MM-DD of an expense's spent_at. */
export function localDateKey(iso: string): string {
  const { y, m, d } = localDate(iso);
  return `${y}-${pad(m)}-${pad(d)}`;
}

/**
 * Clip records to an inclusive local-date range. Empty/undefined bounds are
 * open-ended, so ("", "") is "All".
 */
export function filterByDateRange(
  records: ExpenseRecord[],
  from: string,
  to: string
): ExpenseRecord[] {
  if (!from && !to) return records;
  return records.filter((e) => {
    const d = localDateKey(e.spent_at);
    return (!from || d >= from) && (!to || d <= to);
  });
}

/**
 * Whether an expense counts as spending. An expense is ignored as soon as ANY of
 * its tags is a transfer/ignore tag (`is_transfer`, e.g. Savings) — a transfer
 * tag excludes the whole transaction even when combined with ordinary tags.
 * Untagged expenses, and expenses whose tags are all ordinary, count as spending.
 * This is the single source of truth for the "ignore" rule used across the app.
 */
export function isSpendingExpense(e: ExpenseRecord): boolean {
  return e.tags.every((t) => !t.is_transfer);
}

/** One transaction per expense, at the FULL amount (primary tag for display). */
export function normalize(records: ExpenseRecord[]): Txn[] {
  return records
    .map((e) => {
      const { y, m, d } = localDate(e.spent_at);
      const primary = e.tags[0];
      return {
        id: e.id,
        date: `${y}-${pad(m)}-${pad(d)}`,
        dayIndex: dayIndexOf(y, m, d),
        amount: e.amount_minor / 10 ** e.currency_exponent,
        category: primary?.name?.trim() || UNCATEGORIZED,
        superCategory: primary?.category?.trim() || UNCATEGORIZED,
        color: primary?.color || "#8E8E93",
        // Counted as spending unless any tag is a transfer (untagged counts).
        isSpending: isSpendingExpense(e),
      };
    })
    .sort((a, b) => a.dayIndex - b.dayIndex || a.id - b.id);
}

/** One allocation per (expense, tag), amount split per SPLIT_EVENLY. */
function allocate(records: ExpenseRecord[]): Alloc[] {
  const out: Alloc[] = [];
  for (const e of records) {
    const { y, m, d } = localDate(e.spent_at);
    const date = `${y}-${pad(m)}-${pad(d)}`;
    const dayIndex = dayIndexOf(y, m, d);
    const full = e.amount_minor / 10 ** e.currency_exponent;
    if (e.tags.length === 0) {
      out.push({ date, dayIndex, amount: full, category: UNCATEGORIZED, superCategory: UNCATEGORIZED, color: "#8E8E93", isSpending: true });
      continue;
    }
    const share = SPLIT_EVENLY ? full / e.tags.length : full;
    for (const tag of e.tags) {
      const superCategory = tag.category?.trim() || UNCATEGORIZED;
      const category = tag.name?.trim() || UNCATEGORIZED;
      out.push({
        date,
        dayIndex,
        amount: share,
        category,
        superCategory,
        color: tag.color || "#8E8E93",
        // A transfer tag (Savings, moving money to yourself) is not spending.
        isSpending: !tag.is_transfer,
      });
    }
  }
  return out.sort((a, b) => a.dayIndex - b.dayIndex);
}

// Small numeric helpers (sum, mean, stdPop, cv, percentile, linearSlope) live in
// ./stats and are shared with extended-metrics.ts.

// ── Time-key helpers (operate on anything with a YYYY-MM-DD `date`) ──────────

type Dated = { date: string };
const monthKey = (x: Dated): string => monthOf(x.date); // YYYY-MM

function quarterKey(x: Dated): string {
  const [y, m] = x.date.split("-").map(Number);
  return `${y}-Q${Math.floor((m - 1) / 3) + 1}`;
}

/** ISO-8601 week key, YYYY-Www. */
function isoWeekKey(x: Dated): string {
  const [y, m, d] = x.date.split("-").map(Number);
  const date = new Date(Date.UTC(y, m - 1, d));
  const dayNum = (date.getUTCDay() + 6) % 7; // Mon = 0
  date.setUTCDate(date.getUTCDate() - dayNum + 3); // move to Thursday of this week
  const firstThursday = new Date(Date.UTC(date.getUTCFullYear(), 0, 4));
  const firstDayNum = (firstThursday.getUTCDay() + 6) % 7;
  firstThursday.setUTCDate(firstThursday.getUTCDate() - firstDayNum + 3);
  const week =
    1 + Math.round((date.getTime() - firstThursday.getTime()) / (7 * 86_400_000));
  return `${date.getUTCFullYear()}-W${pad(week)}`;
}

const weekdayKey = (x: Dated): string => weekdayOf(x.date);

// ── Tier 1: baseline summary ────────────────────────────────────────────────

export interface Baseline {
  total_outflows: number;
  true_spending: number;
  true_spending_pct: number;
  num_transactions: number;
  date_range_days: number;
  active_spending_days: number;
  spending_frequency_pct: number;
  avg_per_transaction: number;
  avg_per_active_day: number;
  avg_daily_over_range: number;
  median: number;
  p25: number;
  p75: number;
  p90: number;
  p95: number;
}

function baseline(txns: Txn[]): Baseline {
  const amounts = txns.map((t) => t.amount);
  const total = sum(amounts);
  // True spending is transaction-level (full amount, once): an expense counts
  // unless it's wholly a transfer, so trueSpend can never exceed total_outflows.
  const trueSpend = sum(txns.filter((t) => t.isSpending).map((t) => t.amount));
  const activeDays = new Set(txns.map((t) => t.date)).size;
  const rangeDays = txns.length === 0 ? 0 : txns[txns.length - 1].dayIndex - txns[0].dayIndex + 1;
  return {
    total_outflows: total,
    true_spending: trueSpend,
    true_spending_pct: total === 0 ? 0 : (trueSpend / total) * 100,
    num_transactions: txns.length,
    date_range_days: rangeDays,
    active_spending_days: activeDays,
    spending_frequency_pct: rangeDays === 0 ? 0 : (activeDays / rangeDays) * 100,
    avg_per_transaction: txns.length === 0 ? 0 : total / txns.length,
    avg_per_active_day: activeDays === 0 ? 0 : total / activeDays,
    avg_daily_over_range: rangeDays === 0 ? 0 : total / rangeDays,
    median: percentile(amounts, 50),
    p25: percentile(amounts, 25),
    p75: percentile(amounts, 75),
    p90: percentile(amounts, 90),
    p95: percentile(amounts, 95),
  };
}

// ── Tier 2: time aggregations ───────────────────────────────────────────────

export interface Bucket {
  key: string;
  total: number;
  count: number;
  active_days: number;
  avg_per_tx: number;
  avg_per_day: number;
}

function bucketBy(txns: readonly Txn[], keyOf: (t: Txn) => string): Bucket[] {
  const map = new Map<string, { total: number; count: number; days: Set<string> }>();
  for (const t of txns) {
    const k = keyOf(t);
    let b = map.get(k);
    if (!b) map.set(k, (b = { total: 0, count: 0, days: new Set() }));
    b.total += t.amount;
    b.count += 1;
    b.days.add(t.date);
  }
  return [...map.entries()]
    .map(([key, b]) => ({
      key,
      total: b.total,
      count: b.count,
      active_days: b.days.size,
      avg_per_tx: b.count ? b.total / b.count : 0,
      avg_per_day: b.days.size ? b.total / b.days.size : 0,
    }))
    .sort((a, b) => a.key.localeCompare(b.key));
}

export interface MonthChange {
  abs_change: number;
  change_pct: number | null; // null when there's no prior month
}

function monthOverMonth(monthly: Bucket[]): MonthChange {
  if (monthly.length < 2) return { abs_change: 0, change_pct: null };
  const curr = monthly[monthly.length - 1].total;
  const prev = monthly[monthly.length - 2].total;
  return {
    abs_change: curr - prev,
    change_pct: prev === 0 ? null : ((curr - prev) / prev) * 100,
  };
}

// ── Tier 3: category analytics (allocation-based) ───────────────────────────

export interface CategoryTotal {
  name: string;
  total: number;
  count: number;
  pct_of_total: number;
  avg_per_tx: number;
  color: string;
}

function categoryTotals(
  allocs: Alloc[],
  keyOf: (a: Alloc) => string,
  grandTotal: number
): CategoryTotal[] {
  const map = new Map<string, { total: number; count: number; color: string }>();
  for (const a of allocs) {
    const k = keyOf(a);
    if (k === UNCATEGORIZED) continue; // excluded from category rollups
    let c = map.get(k);
    if (!c) map.set(k, (c = { total: 0, count: 0, color: a.color }));
    c.total += a.amount;
    c.count += 1;
  }
  return [...map.entries()]
    .map(([name, c]) => ({
      name,
      total: c.total,
      count: c.count,
      pct_of_total: grandTotal === 0 ? 0 : (c.total / grandTotal) * 100,
      avg_per_tx: c.count ? c.total / c.count : 0,
      color: c.color,
    }))
    .sort((a, b) => b.total - a.total);
}

/** monthly_totals[month][series] = sum, for stacked bars. */
export interface StackedMonthly {
  months: string[];
  /** Series names, largest total first ("Other" always last when present). */
  series: string[];
  colorOf: Record<string, string>;
  matrix: Record<string, Record<string, number>>; // month -> series -> total
}

export const OTHER_SERIES = "Other";
const OTHER_COLOR = "#8E8E93";
/** Max distinct stacked series before the tail folds into "Other". */
const MAX_STACK_SERIES = 8;

function stackedMonthly(
  allocs: Alloc[],
  months: string[],
  keyOf: (a: Alloc) => string
): StackedMonthly {
  const colorOf: Record<string, string> = {};
  const matrix: Record<string, Record<string, number>> = {};
  for (const mth of months) matrix[mth] = {};
  const totals = new Map<string, number>();
  for (const a of allocs) {
    const s = keyOf(a);
    colorOf[s] = colorOf[s] || a.color;
    const row = matrix[monthKey(a)];
    if (row) row[s] = (row[s] || 0) + a.amount;
    totals.set(s, (totals.get(s) || 0) + a.amount);
  }
  let series = [...totals.entries()].sort((a, b) => b[1] - a[1]).map(([s]) => s);
  // Past MAX_STACK_SERIES distinct hues the chart stops being readable — fold
  // the tail into a neutral "Other" instead of cycling colors.
  if (series.length > MAX_STACK_SERIES) {
    const keep = new Set(series.slice(0, MAX_STACK_SERIES - 1));
    for (const row of Object.values(matrix)) {
      for (const s of Object.keys(row)) {
        if (keep.has(s)) continue;
        row[OTHER_SERIES] = (row[OTHER_SERIES] || 0) + row[s];
        delete row[s];
      }
    }
    series = [...keep, OTHER_SERIES];
    colorOf[OTHER_SERIES] = OTHER_COLOR;
  }
  return { months, series, colorOf, matrix };
}

// ── Tier 4: spending tiers (transaction-based) ──────────────────────────────

export interface TierBucket {
  label: string;
  total: number;
  count: number;
  pct_of_total: number;
}

function spendingTiers(txns: Txn[]): TierBucket[] {
  const grand = sum(txns.map((t) => t.amount));
  const buckets = SPENDING_TIERS.map((tier) => ({ label: tier.label, total: 0, count: 0 }));
  for (const t of txns) {
    let idx = SPENDING_TIERS.findIndex((tier) => t.amount <= tier.max);
    if (idx === -1) idx = SPENDING_TIERS.length - 1;
    buckets[idx].total += t.amount;
    buckets[idx].count += 1;
  }
  return buckets.map((b) => ({
    ...b,
    pct_of_total: grand === 0 ? 0 : (b.total / grand) * 100,
  }));
}

// ── Tier 5: streaks & gaps ──────────────────────────────────────────────────

export interface Streak {
  length: number;
  start: string;
  end: string;
}
export interface Gap {
  days: number; // distance between the two active dates
  from: string;
  to: string;
}

function streaksAndGaps(txns: Txn[]): { streaks: Streak[]; gaps: Gap[] } {
  const days = [...new Set(txns.map((t) => t.dayIndex))].sort((a, b) => a - b);
  const streaks: Streak[] = [];
  const gaps: Gap[] = [];
  if (days.length === 0) return { streaks, gaps };
  let runStart = days[0];
  let prev = days[0];
  const pushStreak = (start: number, end: number) =>
    streaks.push({ length: end - start + 1, start: isoFromDayIndex(start), end: isoFromDayIndex(end) });
  for (let i = 1; i < days.length; i++) {
    const diff = days[i] - prev;
    if (diff > 1) {
      pushStreak(runStart, prev);
      gaps.push({ days: diff, from: isoFromDayIndex(prev), to: isoFromDayIndex(days[i]) });
      runStart = days[i];
    }
    prev = days[i];
  }
  pushStreak(runStart, prev);
  streaks.sort((a, b) => b.length - a.length);
  gaps.sort((a, b) => b.days - a.days);
  return { streaks, gaps };
}

// ── Tier 6: consistency (per category, allocation-based) ────────────────────

export interface Consistency {
  name: string;
  presence_pct: number;
  monthly_avg_all: number;
  monthly_avg_active: number;
  cv_all_months: number;
  cv_active_only: number;
  total: number;
  color: string;
}

const MIN_MONTHS = 4; // spec: a category needs ≥4 months of activity to be meaningful

function seriesByCategory(
  allocs: Alloc[],
  months: string[]
): Map<string, { series: number[]; color: string }> {
  const monthIdx = new Map(months.map((m, i) => [m, i]));
  const byCat = new Map<string, { series: number[]; color: string }>();
  for (const a of allocs) {
    if (a.category === UNCATEGORIZED) continue;
    let c = byCat.get(a.category);
    if (!c) byCat.set(a.category, (c = { series: new Array(months.length).fill(0), color: a.color }));
    const i = monthIdx.get(monthKey(a));
    if (i !== undefined) c.series[i] += a.amount;
  }
  return byCat;
}

function consistency(allocs: Alloc[], months: string[]): Consistency[] {
  if (months.length === 0) return [];
  const out: Consistency[] = [];
  for (const [name, { series, color }] of seriesByCategory(allocs, months)) {
    const active = series.filter((v) => v > 0);
    if (active.length < MIN_MONTHS) continue;
    out.push({
      name,
      presence_pct: (active.length / months.length) * 100,
      monthly_avg_all: mean(series),
      monthly_avg_active: mean(active),
      cv_all_months: cv(series),
      cv_active_only: cv(active),
      total: sum(series),
      color,
    });
  }
  // Combined ranking: most present first, then steadiest (lowest CV).
  return out.sort((a, b) => b.presence_pct - a.presence_pct || a.cv_all_months - b.cv_all_months);
}

// ── Tier 7: growth / inflation (allocation-based) ───────────────────────────

export interface Growth {
  name: string;
  first_half_avg: number;
  second_half_avg: number;
  growth_pct: number | null; // null = "new category" (no first-half spend)
  slope_per_month: number;
  slope_pct_of_mean: number;
  total: number;
  color: string;
}

function halfAverages(series: number[]): { first: number; second: number } {
  const mid = Math.floor(series.length / 2);
  return { first: mean(series.slice(0, mid)), second: mean(series.slice(mid)) };
}

function growth(allocs: Alloc[], months: string[]): Growth[] {
  if (months.length < MIN_MONTHS) return [];
  const out: Growth[] = [];
  for (const [name, { series, color }] of seriesByCategory(allocs, months)) {
    if (series.filter((v) => v > 0).length < MIN_MONTHS) continue;
    const { first, second } = halfAverages(series);
    const s = linearSlope(series);
    const mu = mean(series);
    out.push({
      name,
      first_half_avg: first,
      second_half_avg: second,
      growth_pct: first === 0 ? null : ((second - first) / first) * 100,
      slope_per_month: s,
      slope_pct_of_mean: mu === 0 ? 0 : (s / mu) * 100,
      total: sum(series),
      color,
    });
  }
  return out.sort((a, b) => {
    if (a.growth_pct === null && b.growth_pct === null) return b.second_half_avg - a.second_half_avg;
    if (a.growth_pct === null) return -1;
    if (b.growth_pct === null) return 1;
    return b.growth_pct - a.growth_pct;
  });
}

// ── Tier 8: lifestyle inflation ─────────────────────────────────────────────

export type InflationTier = "Excellent" | "Good" | "Moderate" | "High creep" | "Overshoot";

export interface LifestyleInflation {
  spending_multiplier: number;
  income_multiplier: number;
  inflation_ratio: number;
  tier: InflationTier;
}

/** Compare true-spending growth against a user-supplied income multiplier. */
export function lifestyleInflation(
  records: ExpenseRecord[],
  incomeMultiplier: number
): LifestyleInflation | null {
  const txns = normalize(records);
  const months = monthUniverse(txns);
  if (months.length < MIN_MONTHS || incomeMultiplier <= 0) return null;
  const monthIdx = new Map(months.map((m, i) => [m, i]));
  const series = new Array(months.length).fill(0);
  for (const t of txns) {
    if (!t.isSpending) continue; // true spending only, full amount once
    const i = monthIdx.get(monthKey(t));
    if (i !== undefined) series[i] += t.amount;
  }
  const { first, second } = halfAverages(series);
  if (first === 0) return null;
  const spendingMult = second / first;
  const ratio = spendingMult / incomeMultiplier;
  let tier: InflationTier;
  if (ratio < 0.33) tier = "Excellent";
  else if (ratio < 0.5) tier = "Good";
  else if (ratio < 0.8) tier = "Moderate";
  else if (ratio <= 1) tier = "High creep";
  else tier = "Overshoot";
  return { spending_multiplier: spendingMult, income_multiplier: incomeMultiplier, inflation_ratio: ratio, tier };
}

// ── Tier 9: top-N rankings ──────────────────────────────────────────────────

export interface DayTotal {
  date: string;
  total: number;
  count: number;
}
export interface TopTxn {
  id: number;
  date: string;
  amount: number;
  category: string;
  color: string;
}

function topSpendingDays(daily: Bucket[], n: number): DayTotal[] {
  return [...daily]
    .sort((a, b) => b.total - a.total)
    .slice(0, n)
    .map((b) => ({ date: b.key, total: b.total, count: b.count }));
}

function topTransactions(txns: Txn[], n: number): TopTxn[] {
  return [...txns]
    .sort((a, b) => b.amount - a.amount)
    .slice(0, n)
    .map((t) => ({ id: t.id, date: t.date, amount: t.amount, category: t.category, color: t.color }));
}

// ── Rolling averages on the daily series ────────────────────────────────────

export interface DailyPoint {
  date: string;
  total: number;
  avg7: number;
  avg30: number;
}

/** Daily totals over the contiguous date range (missing days = 0) + rolling means. */
function dailySeries(txns: Txn[]): DailyPoint[] {
  if (txns.length === 0) return [];
  const start = txns[0].dayIndex;
  const end = txns[txns.length - 1].dayIndex;
  const totals = new Array(end - start + 1).fill(0);
  for (const t of txns) totals[t.dayIndex - start] += t.amount;
  const rolling = (i: number, w: number) => mean(totals.slice(Math.max(0, i - w + 1), i + 1));
  return totals.map((total, i) => ({
    date: isoFromDayIndex(start + i),
    total,
    avg7: rolling(i, 7),
    avg30: rolling(i, 30),
  }));
}

// ── Single-category drill-down ──────────────────────────────────────────────

export interface CategorySeries {
  months: string[]; // contiguous months spanning this category's activity
  values: number[]; // allocated total per month
  total: number; // allocated total across the range
  txnCount: number; // transactions carrying the tag (full transactions)
  presence_pct: number;
  cv_all_months: number;
  monthly_avg_active: number;
}

/** Monthly allocated series + summary stats for one detailed category (tag). */
export function categorySeries(records: ExpenseRecord[], name: string): CategorySeries {
  const allocs = allocate(records).filter((a) => a.category === name);
  const months = monthUniverse(allocs);
  const idx = new Map(months.map((m, i) => [m, i]));
  const values = new Array(months.length).fill(0);
  for (const a of allocs) {
    const i = idx.get(monthKey(a));
    if (i !== undefined) values[i] += a.amount;
  }
  const active = values.filter((v) => v > 0);
  return {
    months,
    values,
    total: sum(values),
    txnCount: records.filter((e) => e.tags.some((t) => (t.name?.trim() || "") === name)).length,
    presence_pct: months.length ? (active.length / months.length) * 100 : 0,
    cv_all_months: cv(values),
    monthly_avg_active: mean(active),
  };
}

// ── Multi-tag comparison ─────────────────────────────────────────────────────

/** A tag to compare, with the display metadata the engine echoes back. */
export interface CompareTag {
  id: number;
  name: string;
  color: string;
}

export interface TagComparisonRow {
  id: number;
  name: string;
  color: string;
  total: number; // full amount of every expense carrying this tag (exposure)
  count: number; // transactions carrying the tag
  avg: number; // total / count
  share: number; // % of total outflows in range (each expense counted once)
  values: number[]; // monthly totals aligned to `months`
}

export interface TagComparison {
  months: string[]; // shared, contiguous month axis across the range
  rows: TagComparisonRow[];
  grandTotal: number; // total outflows in range (each expense counted once)
}

/**
 * Compare several tags side by side over `records` (already clipped to the
 * chosen range). Each tag carries the FULL amount of every expense it's on
 * (exposure view, matching the category rollups — a multi-tag expense counts
 * under each of its tags), so per-tag shares can collectively exceed 100%.
 * Transfer tags are compared like any other; the caller decides the record set.
 */
export function compareTags(records: ExpenseRecord[], tags: CompareTag[]): TagComparison {
  const months = monthUniverse(records.map((e) => ({ date: localDateKey(e.spent_at) })));
  const monthIdx = new Map(months.map((m, i) => [m, i]));
  const prepared = records.map((e) => ({
    amount: e.amount_minor / 10 ** e.currency_exponent,
    month: monthOf(localDateKey(e.spent_at)),
    ids: new Set(e.tags.map((t) => t.id)),
  }));
  const grandTotal = sum(prepared.map((p) => p.amount));
  const rows = tags.map((tag) => {
    const values = new Array(months.length).fill(0);
    let total = 0;
    let count = 0;
    for (const p of prepared) {
      if (!p.ids.has(tag.id)) continue;
      total += p.amount;
      count += 1;
      const i = monthIdx.get(p.month);
      if (i !== undefined) values[i] += p.amount;
    }
    return {
      id: tag.id,
      name: tag.name,
      color: tag.color,
      total,
      count,
      avg: count ? total / count : 0,
      share: grandTotal ? (total / grandTotal) * 100 : 0,
      values,
    };
  });
  return { months, rows, grandTotal };
}

// ── Top-level report ────────────────────────────────────────────────────────

export interface AnalyticsReport {
  baseline: Baseline;
  monthly: Bucket[];
  weekly: Bucket[];
  quarterly: Bucket[];
  daily: Bucket[];
  dayOfWeek: Bucket[];
  monthChange: MonthChange;
  categories: CategoryTotal[]; // detailed (per tag)
  superCategories: CategoryTotal[];
  stacked: StackedMonthly; // by super-category
  stackedTags: StackedMonthly; // by tag, top series + "Other"
  tiers: TierBucket[];
  streaks: Streak[];
  gaps: Gap[];
  consistency: Consistency[];
  growth: Growth[];
  topDays: DayTotal[];
  topTransactions: TopTxn[];
  dailyPoints: DailyPoint[];
  monthCount: number;
  hasEnoughHistory: boolean; // ≥ MIN_MONTHS of data
}


/** Compute the full analytics report from raw expense records. */
export function analyze(records: ExpenseRecord[]): AnalyticsReport {
  const txns = normalize(records);
  const allocs = allocate(records);
  const months = monthUniverse(txns);
  const grand = sum(txns.map((t) => t.amount));

  const monthly = bucketBy(txns, monthKey);
  const daily = bucketBy(txns, (t) => t.date);
  const dayOfWeekRaw = bucketBy(txns, weekdayKey);
  // Keep day-of-week in calendar order rather than alphabetical.
  const dayOfWeek = WEEKDAYS.map(
    (d) =>
      dayOfWeekRaw.find((b) => b.key === d) ?? {
        key: d,
        total: 0,
        count: 0,
        active_days: 0,
        avg_per_tx: 0,
        avg_per_day: 0,
      }
  );
  const { streaks, gaps } = streaksAndGaps(txns);
  return {
    baseline: baseline(txns),
    monthly,
    weekly: bucketBy(txns, isoWeekKey),
    quarterly: bucketBy(txns, quarterKey),
    daily,
    dayOfWeek,
    monthChange: monthOverMonth(monthly),
    categories: categoryTotals(allocs, (a) => a.category, grand),
    superCategories: categoryTotals(allocs, (a) => a.superCategory, grand),
    stacked: stackedMonthly(allocs, months, (a) => a.superCategory),
    stackedTags: stackedMonthly(allocs, months, (a) => a.category),
    tiers: spendingTiers(txns),
    streaks,
    gaps,
    consistency: consistency(allocs, months),
    growth: growth(allocs, months),
    topDays: topSpendingDays(daily, 5),
    topTransactions: topTransactions(txns, 5),
    dailyPoints: dailySeries(txns),
    monthCount: months.length,
    hasEnoughHistory: months.length >= MIN_MONTHS,
  };
}
