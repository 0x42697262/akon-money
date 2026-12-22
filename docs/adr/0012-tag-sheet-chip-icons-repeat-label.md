# 0012. Searchable tag sheet, tag icons on chips and the repeat label (D-79 to D-82)

- Status: accepted
- Recorded from: `48ea604`, `ff94348` (2026-11-18)

## Context

Add and Edit picked tags in a dialog of grouped tag chips (`TagPickerDialog`). Reason for the redesign: not recorded. "S23a" in later
commits is the plan's screen ID for this sheet (not recoverable).

## Decision

From the commit bodies:

- D-79: Add and Edit open a tag sheet with search over tag and category names, category chips
  (only categories with tags), sections with icon circles and check circles, and the picked tags
  pinned on top in picking order. Done applies; closing keeps the earlier selection.
- D-80: most-used, pinned and Edit tag chips show the tag icon in its color, or a dot when Tag
  icons is Off.
- D-81: repeat chips show the first tag's icon, name and amount (note + amount for Note or
  untagged, using the empty-note text). Settings → General gets "Repeat shows: First tag / Note",
  stored under the new key `akon-money:repeat-label:v1` as `tag`/`note`; missing or unknown values
  read as First tag.
- D-82: a test locks the icon circle and amount column to the row's center.

## Consequences

- The Add sheet, Edit form and General settings screenshots were re-recorded.
- The sheet later moved to `:ui:core` so History can share it (ADR 0014).
