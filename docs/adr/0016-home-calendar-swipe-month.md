# 0016. Swipe the Home calendar grid to change month (D-90)

- Status: accepted
- Recorded from: `336e8b5`, `6e41d61` (2026-11-29)

## Context

The Home calendar page shows one month. Reason for adding the gesture: not recorded.

## Decision

A horizontal swipe on the calendar grid changes the month without leaving the Home page
(`CalendarPage.kt`; pinned by `CalendarSwipeTest`).

## Consequences

- `6e41d61` moved the swipe into its own modifier to satisfy detekt; no behavior change.
