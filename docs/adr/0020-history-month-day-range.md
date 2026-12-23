# 0020. Select a day range on the History month chart (D-96)

- Status: accepted
- Recorded from: `32a719d` (2026-11-29), merged in `50abd57`

## Context

Main had given every bar chart, the History month chart included, multi-select or include /
exclude bar taps (`695d767`). Reason for the change on the History month chart: not recorded.

## Decision

- The History month chart selects one contiguous day range, marked by a band: a tap picks one
  day, a drag selects a range (never future days), a knob moves one end, and a tap outside the
  band clears it (`MonthsPage.kt`, `RangeGestures.kt`; `MonthRangeTest`).
- The month card shows the range total and its expenses; the range lives in saved state
  (`HistoryConstants.DAY_RANGE_STATE_KEY`).
- The range ignores the Chart bar taps setting (`d96-history-months-range-tri-mode.png`).

## Consequences

- The `t070-*` include / exclude goldens of the History month chart were removed; the other bar
  charts keep multi-select and include / exclude.
