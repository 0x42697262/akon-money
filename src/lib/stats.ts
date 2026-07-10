// Shared pure helpers for the analytics engines.
//
// No I/O, no framework — just numeric and calendar math over primitives and
// YYYY-MM-DD strings, so it can be unit-tested in isolation and imported by both
// analytics.ts and extended-metrics.ts without either re-implementing it.

export const DAY_MS = 86_400_000;

/** Weekday names, Monday-first (matches (getUTCDay() + 6) % 7). */
export const WEEKDAYS = [
  "Monday",
  "Tuesday",
  "Wednesday",
  "Thursday",
  "Friday",
  "Saturday",
  "Sunday",
] as const;

// ── Numeric ──────────────────────────────────────────────────────────────────

export const sum = (xs: readonly number[]): number => xs.reduce((a, b) => a + b, 0);

export const mean = (xs: readonly number[]): number => (xs.length ? sum(xs) / xs.length : 0);

/** Population standard deviation (ddof = 0), matching numpy's default. */
export function stdPop(xs: readonly number[]): number {
  if (xs.length === 0) return 0;
  const mu = mean(xs);
  return Math.sqrt(mean(xs.map((x) => (x - mu) ** 2)));
}

/** Coefficient of variation = std / mean. 0 when the mean is 0. */
export function cv(xs: readonly number[]): number {
  const mu = mean(xs);
  return mu === 0 ? 0 : stdPop(xs) / mu;
}

/** Percentile with linear interpolation (numpy "linear" method). p in [0,100]. */
export function percentile(values: readonly number[], p: number): number {
  if (values.length === 0) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  if (sorted.length === 1) return sorted[0];
  const rank = (p / 100) * (sorted.length - 1);
  const lo = Math.floor(rank);
  const hi = Math.ceil(rank);
  if (lo === hi) return sorted[lo];
  return sorted[lo] * (hi - rank) + sorted[hi] * (rank - lo);
}

export const median = (xs: readonly number[]): number => percentile(xs, 50);

/** Least-squares slope of y over x = 0..n-1. */
export function linearSlope(y: readonly number[]): number {
  const n = y.length;
  if (n < 2) return 0;
  const xbar = (n - 1) / 2;
  const ybar = mean(y);
  let num = 0;
  let den = 0;
  for (let i = 0; i < n; i++) {
    num += (i - xbar) * (y[i] - ybar);
    den += (i - xbar) ** 2;
  }
  return den === 0 ? 0 : num / den;
}

/** Recency-weighted mean: the i-th (oldest→newest) value gets weight i + 1. */
export function weightedAverage(values: readonly number[]): number {
  let num = 0;
  let den = 0;
  for (let i = 0; i < values.length; i++) {
    num += values[i] * (i + 1);
    den += i + 1;
  }
  return den ? num / den : 0;
}

// ── Day helpers (over local YYYY-MM-DD strings) ──────────────────────────────

export const pad = (n: number): string => String(n).padStart(2, "0");

/** Days since the Unix epoch for a local YYYY-MM-DD (UTC-based, so DST-safe). */
export function dayIndexOf(date: string): number {
  const [y, m, d] = date.split("-").map(Number);
  return Math.floor(Date.UTC(y, m - 1, d) / DAY_MS);
}

/** Inverse of dayIndexOf: the YYYY-MM-DD for a given day index. */
export function isoFromDayIndex(idx: number): string {
  const dt = new Date(idx * DAY_MS);
  return `${dt.getUTCFullYear()}-${pad(dt.getUTCMonth() + 1)}-${pad(dt.getUTCDate())}`;
}

/** Weekday name (Monday-first) for a local YYYY-MM-DD. */
export function weekdayOf(date: string): string {
  const [y, m, d] = date.split("-").map(Number);
  return WEEKDAYS[(new Date(Date.UTC(y, m - 1, d)).getUTCDay() + 6) % 7];
}

// ── Month-key helpers (YYYY-MM) ──────────────────────────────────────────────

/** The YYYY-MM month key of a YYYY-MM-DD date. */
export const monthOf = (date: string): string => date.slice(0, 7);

/** Absolute month number (year * 12 + monthIndex) for a YYYY-MM key. */
export function monthIndex(key: string): number {
  const [y, m] = key.split("-").map(Number);
  return y * 12 + (m - 1);
}

/** Inverse of monthIndex. */
export function monthFromIndex(idx: number): string {
  return `${Math.floor(idx / 12)}-${pad((idx % 12) + 1)}`;
}

export const addMonths = (key: string, n: number): string => monthFromIndex(monthIndex(key) + n);

/** Contiguous YYYY-MM keys from firstKey to lastKey, inclusive. */
export function monthRange(firstKey: string, lastKey: string): string[] {
  const start = monthIndex(firstKey);
  const end = monthIndex(lastKey);
  const out: string[] = [];
  for (let i = start; i <= end; i++) out.push(monthFromIndex(i));
  return out;
}

/**
 * Contiguous YYYY-MM keys spanning the first to the last row's month.
 * Rows must be date-sorted (both engines' normalized rows are).
 */
export function monthUniverse(rows: readonly { date: string }[]): string[] {
  if (rows.length === 0) return [];
  return monthRange(monthOf(rows[0].date), monthOf(rows[rows.length - 1].date));
}

/** Group rows by a string key, preserving first-seen key order. */
export function groupBy<T>(rows: readonly T[], keyOf: (row: T) => string): Map<string, T[]> {
  const out = new Map<string, T[]>();
  for (const row of rows) {
    const key = keyOf(row);
    const list = out.get(key);
    if (list) list.push(row);
    else out.set(key, [row]);
  }
  return out;
}

// ── Year helpers ─────────────────────────────────────────────────────────────

export function daysInYear(year: number): number {
  return (Date.UTC(year + 1, 0, 1) - Date.UTC(year, 0, 1)) / DAY_MS === 366 ? 366 : 365;
}

/** 1-based ordinal day of the year for a local YYYY-MM-DD. */
export function dayOfYear(date: string): number {
  const [y, m, d] = date.split("-").map(Number);
  return Math.floor((Date.UTC(y, m - 1, d) - Date.UTC(y, 0, 1)) / DAY_MS) + 1;
}

/** Number of days in a month (1-based month, e.g. 2 → Feb). */
export function monthEndDay(year: number, month: number): number {
  return new Date(year, month, 0).getDate();
}
