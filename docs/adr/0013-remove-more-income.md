# 0013. Remove More → Income (D-85)

- Status: accepted
- Recorded from: `f987271` (2026-11-17), `8a340a1`, `7c296f9`, `8b2ff17` (2026-11-18)

## Context

More → Income stored a "before" and "now" monthly income for a future lifestyle inflation report,
and was hidden until that report shipped (`f987271`). The Lifestyle inflation report then shipped
under Insights → Reports with its own dated income steps editor (`8a340a1`, `7c296f9`).

## Decision

Remove the More → Income screen, its route, test tags and strings, because income steps now live
in the Lifestyle inflation report (`8b2ff17` subject).

## Consequences

- Income is entered only as dated steps (`akon-money:income-steps:v1`).
- The older `akon-money:income:v1` key is still read by `:data`; it is not deleted (ADR 0003).
