# 0015. Group spending by tags by default, chosen in Settings (D-89, D-95)

- Status: accepted
- Recorded from: `819c648`, `d5564e7` (2026-11-29)

## Context

The Home **Breakdown** page had a toggle between tags and categories that saved its choice. D-89
called this grouping "Where it went". Reason for the change: not recorded.

## Decision

- The Breakdown page groups by tags by default (`Preferences.breakdownGroupBy = GroupBy.Tag`).
- Settings → General gets "Breakdown groups by: Tags / Categories" (renamed from Where it went
  groups by in `0775c38`) (`akon-money:breakdown-group:v1`, unchanged by the rename);
  it sets the Breakdown page's saved grouping (`HomeViewModel.groupBy`).
- The Breakdown page toggle still switches the view but no longer saves.
- The "Where it went" card on the Home Pace page is not affected: it always groups by category
  (`HomeViewModel.categoryOverview`, `GroupBy.Category`). Superseded by D-95 below.

## Consequences

- The saved grouping changes only in Settings.
- The Settings label first said "Where it went" while the setting drives the Breakdown page. The
  owner chose to rename the label to "Breakdown groups by"; the key stays
  `akon-money:breakdown-group:v1`, so saved values keep working (ADR 0003).
- `d5564e7` moved the grouping row into its own builder to satisfy detekt; no behavior change.
- D-95 (`171b9ad`) widened the setting to the Pace page's "Where it went" card, which now groups
  like the Breakdown page (`HomeViewModel.groupedOverview`), and the owner relabeled the setting
  "Group spending by"; the key `akon-money:breakdown-group:v1` and its values are unchanged.
