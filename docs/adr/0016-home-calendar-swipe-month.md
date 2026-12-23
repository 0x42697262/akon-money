# 0016. Swipe the Home calendar grid to change month (D-90, D-94)

- Status: accepted
- Recorded from: `336e8b5`, `6e41d61`, `1eeb91c`, `f3ae57f` (2026-11-29)

## Context

The Home calendar page shows one month. Reason for adding the gesture: not recorded.

## Decision

A horizontal swipe on the calendar grid changes the month without leaving the Home page
(`CalendarPage.kt`; pinned by `CalendarSwipeTest`).

## Consequences

- `6e41d61` moved the swipe into its own modifier to satisfy detekt; no behavior change.
- D-94 (`1eeb91c`, `f3ae57f`): the grid follows the finger with both neighbor month grids beside it
  and springs to the neighbor month or back (`CalendarSwipe.kt`; `CalendarDragTest`,
  `d94-home-calendar-mid-drag.png`). Reason not recorded.
