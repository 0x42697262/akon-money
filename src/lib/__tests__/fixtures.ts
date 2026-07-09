// Test fixtures for the analytics engines.
//
// Timestamps are built as *local* wall-clock strings with no timezone suffix
// (e.g. "2026-01-15T12:00:00"), so `new Date(...)` resolves to that local date
// on any machine. Noon is used so no realistic timezone offset can push an
// expense onto a neighbouring calendar day — that keeps `normalize`'s
// local-date derivation, and therefore every test, deterministic regardless of
// the runner's TZ.

import type { ExpenseRecord, Tag } from "../api";

let nextId = 1;

/** Reset the shared auto-increment id counter (call in `beforeEach`). */
export function resetIds(): void {
  nextId = 1;
}

export function tag(partial: Partial<Tag> & { name: string }): Tag {
  return {
    id: partial.id ?? nextId++,
    name: partial.name,
    color: partial.color ?? "#123456",
    category: partial.category ?? "General",
    is_transfer: partial.is_transfer ?? false,
  };
}

export interface ExpenseSpec {
  id?: number;
  /** Amount in MAJOR units (pesos). */
  amount: number;
  /** Local calendar date, YYYY-MM-DD. */
  date: string;
  /** Local wall-clock time HH:MM:SS; defaults to noon. */
  time?: string;
  tags?: Tag[];
  notes?: string;
}

export function expense(spec: ExpenseSpec): ExpenseRecord {
  const spentAt = `${spec.date}T${spec.time ?? "12:00:00"}`;
  return {
    id: spec.id ?? nextId++,
    amount_minor: Math.round(spec.amount * 100),
    currency_code: "PHP",
    currency_exponent: 2,
    notes: spec.notes ?? "",
    spent_at: spentAt,
    created_at: spentAt,
    updated_at: spentAt,
    tags: spec.tags ?? [],
    amount_display: `₱${spec.amount.toFixed(2)}`,
  };
}

export function expenses(specs: ExpenseSpec[]): ExpenseRecord[] {
  return specs.map(expense);
}

/** N expenses of the same amount on consecutive days from `start`, one tag. */
export function series(
  start: string,
  amounts: number[],
  t: Tag,
  stepDays = 1
): ExpenseRecord[] {
  const [y, m, d] = start.split("-").map(Number);
  return amounts.map((amount, i) => {
    const dt = new Date(Date.UTC(y, m - 1, d + i * stepDays));
    const date = dt.toISOString().slice(0, 10);
    return expense({ amount, date, tags: [t] });
  });
}
