# 0017. History months show the running total against the normal month (D-91)

- Status: accepted
- Recorded from: `725e3b1`, `333b8ab`, `e86e28d`, `760c8f7`, `8b495f2` (2026-11-29)

## Context

History's Months view showed day bars per month. "S29a" in the commit subject is the plan's
screen ID for the chart (not recoverable). Reason for the change: not recorded.

## Decision

- `crates/analytics/src/month_curves.rs` computes, per month, daily and cumulative spending, the
  "normal" month (median and a low/high band from earlier months) and a projection for the current
  month scaled by pace (`725e3b1`).
- The normal uses at most 12 earlier months and needs at least 3; the projection pace is clamped
  to 0.5–2.0 (`crates/analytics/src/constants.rs`).
- The FFI `month_curves` call applies the History filter but drops its date bounds when building
  the normal, so the whole history counts (`333b8ab`).
- Each History month card shows the running total against the normal month, with per-day, median
  day and biggest stats (`760c8f7`).

## Consequences

- With fewer than 3 earlier months there is no normal (`NORMAL_MIN_MONTHS`); the screenshot
  `t091-history-months-not-enough-history.png` pins that state.
- `8b495f2` split the chart selection row out for detekt; no behavior change.
