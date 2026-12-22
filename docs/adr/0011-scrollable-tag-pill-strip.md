# 0011. Overflowing tag pills scroll sideways without starting a row swipe (D-74)

- Status: accepted
- Recorded from: `096723b` (2026-11-17), `75ce159` (2026-11-18)

## Context

Tags-first rows show the expense's tags as a pill strip, and History rows also swipe to delete
(ADR 0010). Reason for the decision beyond the gesture conflict: not recorded.

## Decision

- The pill strip scrolls horizontally when it overflows, with a fade while more pills follow.
- A drag that starts on the strip scrolls the pills; a drag elsewhere on a History row still
  swipes (`096723b`).
- Drags and flings on an overflowing strip stay inside the strip (`75ce159`, no decision ID
  cited).

## Consequences

- Pills past the row edge, which used to be clipped, can now be scrolled into view.
