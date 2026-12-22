# 0010. Delete only on a long deliberate swipe, and only in History (D-73, D-75)

- Status: accepted
- Recorded from: `092fdc2` (2026-11-17), `4f434fc` (2026-11-17)

## Context

Swipe to delete works in one configurable direction (left, right or off, `092fdc2`). Reason for
tightening it: not recorded.

## Decision

From the `4f434fc` commit body:

- D-73: the row swipe deletes only past half the row width. Flings below that settle back, and
  drags that are not clearly horizontal stay with the list.
- D-75: Home, Calendar, Insights drill-down and Months day rows can no longer be swiped, tapped or
  long-pressed. Home loses its delete and undo path. Insights top transactions open History for
  that day instead of the editor.

## Consequences

- Deleting and undoing happen only in History.
- The Robolectric Home undo test now checks that a Home swipe deletes nothing; the Home delete test
  was removed with the feature.
