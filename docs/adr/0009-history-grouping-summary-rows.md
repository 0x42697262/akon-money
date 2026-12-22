# 0009. History groups by month, week or day as summary rows (D-72)

- Status: accepted
- Recorded from: `4d3ea7b` (2026-11-17), `c358d06` (2026-11-18)

## Context

History first grouped by day, week or month with tappable date headers (`4d3ea7b`). Reason for the
change: not recorded.

## Decision

From the `c358d06` commit body:

- The Group control offers None (the day-headed timeline, the default), Month, Week and Day.
- Month, Week and Day show summary rows (label, expense and day counts, a bar against the largest
  in view, total, chevron) built from `day_summaries`, so search, tag and amount filters apply and
  transfers stay out of totals. A card on top shows the filtered total.
- Tapping a row adds a date chip and steps down Month → Week → Day → that day's expenses. Back or
  the chip's x undoes one step.
- The stored group keeps its key; the old value `day` now reads as None; new values are `none`,
  `days`, `week`, `month`.
- A Months card still opens that month's expenses.

## Consequences

- The earlier header-tap tests and screenshots (task T058) were replaced by summary-row ones.
- Old saved values keep working without a migration (ADR 0003).
