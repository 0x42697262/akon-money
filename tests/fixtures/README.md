# Test fixtures

Synthetic data only (no real user data; D-24, see `docs/adr/0007-synthetic-fixtures-only.md`).
Everything here is generated and byte-reproducible; never edit these files by hand.

## Files

| File | What | Made by |
|---|---|---|
| `synthetic-v7.db` | Current-schema database: 2,169 expenses (2024-11-01 → 2026-11-14 local), 41 tags (seed + custom `Coffee` id 102), 6 `app_state` rows | `cargo run -p fixtures` |
| `synthetic-v6.db` | Same data at schema v6 (no multi-currency columns, no `exchange_rates`), for restore/upgrade tests | same |
| `synthetic-v5.db` | Same data at schema v5 (no `app_state`), for restore/upgrade tests | same |
| `synthetic-expenses.json` | `ExpenseRecord[]` exactly as the app loads them (`list_expenses`, sort oldest, all pages), one record per line | same |
| `synthetic-tags.json` | `Tag[]` as `list_tags` returns them | same |
| `goldens/*.json` | Outputs of the original TypeScript analytics engines over `synthetic-expenses.json` (frozen; the TS app was removed) | generated before e03f012 |

## What the dataset contains on purpose

- All three `spent_at` formats the app has written: UTC `…Z` with milliseconds (UI), `+08:00`
  offsets, and bare `YYYY-MM-DD` dates (CSV import).
- UTC timestamps whose UTC date differs from the Manila date (early mornings, midnight bills).
- Centavo amounts, untagged expenses, multi-tag expenses, transfer tags, and transfer tags mixed
  with spending tags.
- Monthly bills, weekly groceries with growth, a growing coffee habit, summer electricity, December
  spikes, three large gadget purchases, and two vacation gaps.

The rules live in `crates/fixtures/src/dataset.rs`; `crates/fixtures/tests/committed.rs` checks the
committed files against a fresh generation, checks every shape above is present, and checks this
README lists every committed file.

## Goldens

- Run in time zone `Asia/Manila` (the test sets `TZ` itself and asserts the offset).
- The engines read no clock; "now" is the latest expense, so outputs depend only on the data.
- Non-finite numbers are written as the strings `"Infinity"`, `"-Infinity"`, `"NaN"`.
- `extended-trailing`, `extended-linear` keep only `projection`, `scenarios`, `insights`;
  `extended-impulse-food-500` keeps only `impulse`, `insights`. Every other golden is the full
  return value.
- `crates/analytics/tests/goldens.rs` compares the Rust engines against these files. They are
  frozen reference outputs; change them only for an intended engine change, by hand, with a review.
- Money fields are compared exactly: the engine's integer minor value must equal the golden's
  decimal value rounded half away from zero at exponent 2 (`analytics::money`). Ratios keep a
  1e-9 relative check.

### Changes since the TypeScript originals

When the engines moved to exact integer sums (owner decision, round 2 of `feat/money-in-rust`),
14 values that held float artifacts changed; every other byte is the original.
`crates/analytics/tests/golden_changes.rs` compares each golden with commit `c6f357c` and allows
only these changes.

| File | Path | Old | New | Reason |
|---|---|---|---|---|
| `analyze-all` | `daily[34].avg_per_tx` (2024-12-06) | 570.8449999999999 | 570.845 | exact half: 342507 / 6 = 57084.5 minor → 57085 |
| `analyze-all` | `daily[182].avg_per_tx` (2025-05-09) | 81.41499999999999 | 81.415 | exact half: 16283 / 2 = 8141.5 → 8142 |
| `analyze-all` | `dailyPoints[603].avg30` (2026-06-27) | 2940.2549999999997 | 2940.255 | exact half: 8820765 / 30 = 294025.5 → 294026 |
| `analyze-all` | `dailyPoints[696].avg30` (2026-09-28) | 1586.8349999999998 | 1586.835 | exact half: 4760505 / 30 = 158683.5 → 158684 |
| `analyze-2025` | `daily[122].avg_per_tx` (2025-05-09) | 81.41499999999999 | 81.415 | exact half, as above |
| `analyze-last-90-days` | `dailyPoints[42].avg30` (2026-09-28) | 1586.8349999999998 | 1586.835 | exact half, as above |
| `analyze-all` | `growth[12].first_half_avg` | 549 | 5000 | exact tie, stable order (below) |
| `analyze-all` | `growth[12].second_half_avg` | 506.7692307692308 | 4615.384615384615 | exact tie, stable order |
| `analyze-all` | `growth[12].slope_per_month` | -5.067692307692307 | -46.15384615384615 | exact tie, stable order |
| `analyze-all` | `growth[12].total` | 13176 | 120000 | exact tie, stable order |
| `analyze-all` | `growth[13].first_half_avg` | 5000 | 549 | exact tie, stable order |
| `analyze-all` | `growth[13].second_half_avg` | 4615.384615384615 | 506.7692307692308 | exact tie, stable order |
| `analyze-all` | `growth[13].slope_per_month` | -46.15384615384615 | -5.067692307692307 | exact tie, stable order |
| `analyze-all` | `growth[13].total` | 120000 | 13176 | exact tie, stable order |

Exact halves: the golden now holds the exact average; the one rounding rule rounds it away from
zero. Exact tie: "Subscriptions" and "Savings" both have `growth_pct` = −1/13. The old float
engine ordered them by float noise; with exact integer totals they tie, and growth rows that tie
keep input order (the order their tag first appears in the date-sorted expenses), which puts
Savings first. The two row objects swap places, so their `name`, `color` and `growth_pct` move
with them.

## Regenerate

```sh
cargo run -p fixtures   # databases + JSON
```
