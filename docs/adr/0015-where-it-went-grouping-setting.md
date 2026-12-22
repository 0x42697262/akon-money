# 0015. Where it went groups by tags by default, chosen in Settings (D-89)

- Status: accepted
- Recorded from: `819c648`, `d5564e7` (2026-11-29)

## Context

The Where it went card on the Home Pace page had a toggle between tags and categories that saved
its choice. Reason for the change: not recorded.

## Decision

- Where it went groups by tags by default.
- Settings → General gets "Where it went groups by: Tags / Categories"
  (`akon-money:breakdown-group:v1`).
- The page toggle still switches the view but no longer saves.

## Consequences

- The saved grouping changes only in Settings.
- `d5564e7` moved the grouping row into its own builder to satisfy detekt; no behavior change.
