# 0024. Insights → Reports: Momentum, on its own Rust path with saved settings

- Status: accepted
- Recorded from: the owner-approved Momentum plan and interactive mockup (local planning notes,
  `docs/planning/kotlin-rewrite/momentum/`, gitignored) and the lane `feat/momentum` (target 0.5.0)

## Context

Momentum answers "after a big purchase, do I keep spending or hold back?". The old app's engine
was ported to Rust as `analytics::extended::momentum` and crosses the FFI inside
`Store::extended_metrics` as `MomentumReportOut`. Its goldens are the frozen TypeScript outputs
(`tests/fixtures/goldens/extended-*.json`). The port has rules the owner did not want in the new
screen: the 7-day windows stop at the selected period, another big purchase inside a week after
is counted as ordinary spending, the normal week includes the big purchases it is compared with,
a purchase made yesterday counts with an almost empty week after, any number of events gives a
verdict, and the ratio bins cross as English labels (`"<0.5x"`). There was also no way to set
the big-purchase line or to leave out bills the owner pays anyway (rent).

## Decision

A new path computes only Momentum: `analytics::momentum::report` and
`Store::momentum(from, to, options, zone_id)` (`MomentumOptionsInput { threshold_minor,
excluded_tag_ids }`, `MomentumOut`). Its rules:

1. **Big purchase.** Auto is max(2,000 major units of the main currency, the 90th percentile of
   the period's amounts), the formula the port uses. The percentile leaves out expenses with a
   left-out tag (as the approved mockup does), and the line is the percentile rounded to the
   nearest whole minor unit (`round_minor`), so float noise never adds a minor unit (402,000.0000001
   is ₱4,020, not ₱4,020.01) and, with no tags left out, the events are the port's events
   (`crates/analytics/tests/momentum.rs`). A custom amount in minor units replaces
   Auto; an amount of 0 or less is refused with `AmountNotPositive`.
2. **Left-out tags.** An expense with any left-out tag is never an event, but it still counts in
   the daily totals and in the normal week.
3. **Windows.** The 7 days before and after an event read every spending expense, also outside
   the selected period.
4. **Other big purchases.** Another big purchase (any spending expense at or above the line that
   has no left-out tag, also outside the period) inside an event's week after is left out of that
   week's total and returned on its own (`others`, `others_total_minor`, and `other_big_minor` on
   its day), so the strip and the sheet can mark it.
5. **Normal week.** (period total − the period's big purchases) ÷ the days from the period's first
   to last spending day × 7, so both sides of the ratio leave out big purchases. Left-out-tag
   expenses stay in. If it is 0, the ratio falls back to the week before, then to one major unit,
   as in the port.
6. **Still counting.** An event with fewer than 7 days after it, counted from today in the device
   zone, is returned with `still_counting` and `days_elapsed`; days after today are `future` and
   count 0. It is left out of the average, the bins and the categories. Only `crates/ffi` reads the
   clock (`Utc::now()`, clippy `disallowed_methods`); `analytics` takes `today` as an argument.
7. **Not enough.** Fewer than 4 counted events give the verdict `NotEnough`.
8. **Verdict codes.** `Busier` (average ≥ 1.15), `Quieter` (≤ 0.85), `Same`, `NotEnough`. Kotlin
   writes neutral copy ("Your week after a big buy is usually busier / quieter / about the same");
   no sentence comes from Rust.
9. **Bins.** Six bins cross as numeric bounds `min_ratio` / `max_ratio` with `null` open ends
   (lower bound inclusive, upper exclusive); Kotlin formats the labels.

The report also returns the rules it used (`MomentumRulesOut`: the Auto floor in minor units at
the report exponent, the top percent, the Busier and Quieter thresholds, the minimum counted
events and the window length), so Kotlin keeps no copy of them: the tones, the gauge zones, the
"needs N" text and the Auto note read these values.

Money is integer minor units at the report exponent end to end, rounded once in Rust
(`analytics::money::round_minor`, half away from zero) for the normal week, the normal day and
each baseline; ratios stay `f64`. Events are newest first, and every event is returned (no cap).

**Why a new path.** The port reproduces the old app's numbers and is pinned by frozen goldens
that also feed `extended_metrics`' insights. Changing its rules would mean editing goldens the
README calls frozen, and `extended_metrics` computes every report (z-score, rolling, impulse,
projection, scenarios) to read one. The new method computes Momentum alone, so the screen and
the Reports row pay only for it. `extended_metrics`' Momentum and its goldens are unchanged.

**Settings.** A new `app_state` key `akon-money:momentum:settings:v1` (no existing key changes,
ADR 0003) holds exact JSON:

```json
{"threshold_minor":250000,"currency":"PHP","excluded_tag_ids":[3,10]}
```

- Default: `{"threshold_minor":null,"currency":null,"excluded_tag_ids":[]}` (Auto, no tags).
- `threshold_minor` is a positive integer in minor units of `currency`, the main currency when it
  was saved. It applies only while the main currency is still `currency`; after a main-currency
  change the report is Auto again, because the amount was never converted.
- Left-out tags are stored by **tag id**, sorted and distinct, as `akon-money:tag-order:v1` and
  `akon-money:tag-icons:v1` already do. An id survives a rename (a name would silently stop
  matching) and a `.db` backup restore (the backup carries `tags` and `app_state` together, so the
  ids still name the same tags; checked in
  `momentum_settings_and_their_tag_ids_survive_a_rename_and_a_backup_restore`). SQLite reuses
  ids (`tags.id INTEGER PRIMARY KEY`, no AUTOINCREMENT), and the tag editor can renumber a tag,
  so a dead id is never kept: the tag editor moves the id when it renumbers a tag and removes it
  when it deletes one (as it does for the tag icon), and every reader (the report, the Reports
  row, the Adjust draft, the save and the Settings summary) keeps only ids of tags that exist.
  A tag created later with a deleted tag's id is therefore not left out. A CSV import carries no
  `app_state`.
- A malformed value reads as the defaults and is reported once by the stored-value audit like
  the other keys.

**Screens.** `Route.Momentum(adjust)` opens the report (period picker, verdict card with gauge,
the event list with 15-day strips, bins, by tag, the event sheet with "Open expense", and
the empty, loading and error states). The Adjust sheet (⚙, the "Adjust" link, and Settings →
General → Reports → Momentum, which opens it with `adjust = true`) sets Auto or a custom amount
and the left-out tags, chosen with the shared tag picker and shown with its selected-tag chips.
Insights → Reports shows Momentum live, with its own summary and Retry; it loads only once the
Reports tab opens, so the other tabs never wait for it.

## Consequences

- The ported `extended_metrics` Momentum stays for its insights and goldens; the screen never
  reads it. Two Momentum engines exist until the insights move to the new one.
- "Still counting" depends on the device clock and zone at the time of the call; a screen kept
  open across midnight shows yesterday's counts until it reloads.
- A custom amount needs re-entering after a main-currency change.
