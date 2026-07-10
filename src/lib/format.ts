// Shared display formatting: peso amounts, percentages, dates, byte sizes.
// One home for the helpers every screen needs — pages must not re-implement
// these.

export const CURRENCY_SYMBOL = "₱";

/** Rounded whole-peso display: 1234.56 → "₱1,235". */
export const money = (n: number): string =>
  `${CURRENCY_SYMBOL}${Math.round(n).toLocaleString("en-US")}`;

export const pct = (n: number, digits = 1): string => `${n.toFixed(digits)}%`;

export const signedPct = (n: number): string => `${n >= 0 ? "+" : ""}${n.toFixed(1)}%`;

/** Local Date for a YYYY-MM-DD string (no timezone surprises). */
export function asLocal(iso: string): Date {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(y, m - 1, d);
}

/** "Jan 5, 2026" — used where the year must be explicit. */
export function fullDate(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}

/** "Mon, Jan 5, 2026" — fullDate plus the weekday. */
export function longDate(iso: string): string {
  return asLocal(iso).toLocaleDateString(undefined, {
    weekday: "short",
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}

/** "January 2026" for a YYYY-MM key. */
export function monthTitle(key: string): string {
  const [y, m] = key.split("-").map(Number);
  return new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "long", year: "numeric" });
}

/** "Jan" for a YYYY-MM key, with 'YY appended on Januarys to mark the year. */
export function monthShort(key: string): string {
  const [y, m] = key.split("-").map(Number);
  const label = new Date(y, m - 1, 1).toLocaleDateString(undefined, { month: "short" });
  return m === 1 ? `${label} '${String(y).slice(2)}` : label;
}

/** Local YYYY-MM-DD of a Date. */
export function isoDay(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(
    d.getDate()
  ).padStart(2, "0")}`;
}

export function formatBytes(n: number): string {
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  return `${(n / (1024 * 1024)).toFixed(2)} MB`;
}

/** An expense's amount in major units (pesos), from integer minor units. */
export const amountOf = (e: { amount_minor: number; currency_exponent: number }): number =>
  e.amount_minor / 10 ** e.currency_exponent;

// ── Amount input parsing (mirrors crates/store/src/money.rs) ────────────────
// Money is always integer minor units; never floats in storage.

/** Parse a user-typed decimal peso string into integer minor units. */
export function pesoToMinor(input: string, exponent = 2): number {
  const cleaned = input.replace(/[^0-9.]/g, "");
  if (!cleaned) return 0;
  const [intPart, fracPart = ""] = cleaned.split(".");
  const frac = (fracPart + "0".repeat(exponent)).slice(0, exponent);
  return parseInt(intPart || "0", 10) * 10 ** exponent + parseInt(frac || "0", 10);
}

/** Minor units -> a plain decimal string for an input field (no symbol/grouping). */
export function minorToInput(amountMinor: number, exponent = 2): string {
  const divisor = 10 ** exponent;
  const intPart = Math.floor(amountMinor / divisor);
  const frac = amountMinor % divisor;
  return exponent === 0
    ? String(intPart)
    : `${intPart}.${String(frac).padStart(exponent, "0")}`;
}
