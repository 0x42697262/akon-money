# 0018. Keep every digit of breakdown and tier amounts (D-92)

- Status: accepted
- Recorded from: `c82cee5` (2026-11-29)

## Context

Large amounts in the Home breakdown and the Insights tiers could be cut off. Reason recorded only
in the commit subject.

## Decision

Breakdown and tier rows keep every digit of the amount and shrink the label first
(`BreakdownPage.kt`, `InsightsComponents.kt`).

## Consequences

- Pinned by `BreakdownAmountsTest` and `AmountsNeverCutTest`, with screenshots
  `t092-home-breakdown-big-amount.png`, `t092-days-big-tiers.png`, `t092-overview-big-amount.png`.
