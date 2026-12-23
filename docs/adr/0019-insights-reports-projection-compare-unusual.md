# 0019. Insights → Reports: Projection and year-end, Compare tags, Unusual spending (D-93)

- Status: accepted
- Recorded from: `1c102ce`, `953f662`, `741d226`, `1a66b8b`, `7c9420c`, `d8f54b2`, `c69a2cd`,
  `2675223`, `ec33cb7`, `f5909f4`, `2f508fa` (2026-11-29), merged in `50abd57`

## Context

The old app had Projection, Compare tags and Unusual spending reports, and saved their state under
`akon-money:metrics:projection-method:v1`, `akon-money:metrics:projection-store:v1` and
`akon-money:metrics:compare-tags:v1`. Reason for adding them to Insights → Reports: not recorded.

## Decision

- Insights → Reports gets three entries, each a pushed screen (`Route.Projection`,
  `Route.CompareTags`, `Route.UnusualSpending`) with its own Screen, Content and ViewModel in
  `ui/feature/insights/{projection,compare,unusual}`.
- Projection and Unusual spending read `Store::extended_metrics`; Compare tags reads the new
  `Store::compare_tags` (`analytics::drill::compare_tags`). Every money field crosses the FFI as
  `i64` minor units, and every call takes the device's IANA zone ID and leaves out rows that need a
  date.
- The old keys keep their old formats (ADR 0003): the method as a raw string, the compare tags as
  a JSON id array, the recorded projections as the old JSON with major-unit numbers written the
  way `JSON.stringify` writes them. The Compare tags period is a new key,
  `akon-money:compare-period:v1`, in the Insights period format.
- New Canvas charts in `ui/core/components/chart`: forecast line and grouped bar (Projection),
  scrubbable multi-line (Compare tags), heat grid and lane timeline (Unusual spending).

## Consequences

- Recorded projections stay readable by the old app. Rust converts their major-unit numbers to and
  from minor units (`legacy_major_to_minor`, `minor_to_legacy_major`), so Kotlin does no money
  math; an entry already saved keeps its bytes when a new one is recorded.
- Recording refuses a malformed saved value with `StoredValueMalformed` instead of overwriting it
  (added in the merge, `1fe2860`).
