# 0025. Insights → Reports: Impulse, on its own Rust path with saved settings

- Status: accepted
- Recorded from: the owner-approved Impulse plan and interactive mockup (local planning notes,
  `docs/planning/kotlin-rewrite/impulse/`, gitignored, decisions 1–6) and the lane `feat/impulse`
  (target 0.6.0)

## Context

Impulse answers "how many of my purchases are small extras?". The old app's engine was ported to
Rust as `analytics::extended::impulse` and crosses the FFI inside `Store::extended_metrics` as
`ImpulseReportOut`, pinned by the frozen goldens (`tests/fixtures/goldens/extended-*.json`). The
port has rules the owner did not want in the new screen: the Auto amount is the 35th percentile of
the selected period only, so it moves when the period changes; only an expense's first tag counts;
the tags start as "every tag without an essential keyword" (Rust's `ESSENTIAL_KEYWORDS`); the trend
compares with the month before only when that month is inside the period; a date-only expense
counts as noon in the heatmap; categories and weekdays cross as English names; and money is float
major units.

## Decision

A new path computes only Impulse: `analytics::impulse::report` and
`Store::impulse(from, to, options, zone_id)` (`ImpulseOptionsInput { threshold_minor, tag_ids }`,
`ImpulseOut`). Its rules:

1. **Small (Auto).** The 35th percentile of the amounts of **every** purchase in the history (not
   the period), rounded to the nearest ₱50 step (a half rounds up) and kept between
   ₱50 and ₱1,000; ₱100 when that percentile is 0 (no spending yet). The steps are major units of the main
   currency converted with `major_to_minor` at the report exponent, so the rule is the port's
   (`crates/analytics/tests/impulse.rs` checks that Auto equals the port's whole-history line) and
   it is the same in every period. A custom amount in minor units replaces Auto; 0 or less is
   refused with `AmountNotPositive`. An amount equal to the line is small.
2. **Impulse-prone tags.** A small spending expense is a small extra when **any** of its tags is
   chosen. Until the owner saves tags, the chosen tags are the default names Coffee, Snacks, Eating
   Out, Fun, Gadgets, Clothes and Gifts, matched trimmed and ignoring case against the store's
   tags (transfer tags never match). The matching is one shared helper,
   `analytics::tag_defaults::tag_ids_named(tags, names)`, so later reports (Scenarios) can pick
   their own defaults by name the same way. Chosen ids that no longer name a spending tag are
   dropped; when none is left, the default names apply again. The report returns the ids it used
   (`tag_ids`), the default ids (`default_tag_ids`, for Reset) and `uses_default_tags`.
3. **Purchases.** A purchase is a spending expense with an amount above zero. An expense with a
   transfer tag is never a purchase (as everywhere else), and neither is a row that counts as 0
   minor (a restored zero or negative amount, see `analytics_records`), so such rows don't raise
   the rate, the counts or the Auto percentile.
4. **Months.** The bars cover every month from the period's first to its last purchase month, gaps
   included at 0, and each bar counts only the period's own days: a Custom range from 15 March to
   10 April counts 15–31 March and 1–10 April, so the bars and the headline agree with the top
   tags, the weekdays and the heatmap. The headline month is the last bar. Each month returns its
   small-extra count, its purchase count, the small extras' total and the rate in percent (`f64`).
   Only the previous month of rule 5 is read as a whole calendar month from the whole history.
5. **Trend.** The headline month is always compared with the calendar month before it, read from
   the whole history even when that month is outside the period. A month before with no purchases
   gives `NoEarlier`. The difference in points inside the flat band (±1 point, exclusive) is
   `Flat`, above it `Up`, below it `Down`; the report also returns the difference rounded to whole
   points (`trend_points`, a half rounding up) for the pill, so Kotlin does no rounding. When the
   period cuts that month's bar (a Custom range that starts after its 1st), the two rates for the
   month differ, so the sentence says so: "Up from 17% in all of March".
6. **Top tags.** The headline month's small extras grouped by the first chosen tag on each
   expense (not the first tag), most extras first, then the larger total, then the name.
7. **Weekdays and heatmap.** Weekdays (ISO numbers, Monday first) count every small extra in the
   period by its local date. The heatmap (weekday × Night 0–6, Morning 6–12, Afternoon 12–18,
   Evening 18–24) leaves out a date-only expense (a bare `YYYY-MM-DD` `spent_at`, read with
   `zone::DeviceZone::timed_local_hour`) and returns how many it left out (`untimed_count`); such
   an expense still counts everywhere else. Day parts cross as codes; Kotlin names them.
8. **Empty.** `history_count` is 0 when there is no spending at all and `transaction_count` is 0
   when the period has none; both have no headline month.

The report also returns the rules it used (`ImpulseRulesOut`: the percentile, the step, the floor,
the cap and the fallback in minor units at the report exponent, the flat band in points and the
day-part end hours), so Kotlin keeps no copy of them: the Auto note and the heatmap legend read
these values.

Money is integer minor units at the report exponent end to end; the headline average is rounded
once with `analytics::money::round_minor`; rates stay `f64`. No English crosses the FFI.

**Why a new path.** As for Momentum (ADR 0024): the port reproduces the old app's numbers and is
pinned by frozen goldens that also feed `extended_metrics`' insights, and `extended_metrics`
computes every report to read one. Changing the port's rules would mean editing goldens the
README calls frozen. `extended_metrics`' Impulse and its goldens are unchanged.

**Settings.** A new `app_state` key `akon-money:impulse:settings:v1` (no existing key changes,
ADR 0003) holds exact JSON:

```json
{"threshold_minor":20000,"currency":"PHP","tag_ids":[3,10]}
```

- Default: `{"threshold_minor":null,"currency":null,"tag_ids":null}` (Auto, the default names).
- `threshold_minor` and `currency` work as in Momentum: a custom amount applies only while the main
  currency is still `currency`.
- `tag_ids` is `null` until the owner presses Done in Adjust; from then on it holds the chosen tag
  ids, sorted and distinct, even when they are the default tags (decision 1: "matched by name on
  the first run; stored by tag id afterwards"). Ids survive a rename and a `.db` restore. Because
  SQLite reuses ids (`tags.id INTEGER PRIMARY KEY`), the tag editor moves a chosen id when it
  renumbers a tag and removes it when it deletes one (with Momentum's left-out ids and the tag
  icon), and every reader (the report, the Reports row, the Adjust draft, the save and the Settings
  summary) keeps only ids of tags that exist. A list that becomes empty is saved and read as
  `null`, so Impulse falls back to the default names instead of counting nothing. Adjust refuses to
  save no tags ("Choose at least one tag").
- A malformed value reads as the defaults (valid parts kept) and is reported once by the
  stored-value audit like the other keys.

**Screens.** `Route.Impulse(adjust)` opens the report: the period picker, the headline card (month
"so far" when it is the current month, rate, total, count of purchases, average, the trend pill,
the comparison sentence, "Small = ₱X or less (Auto · N tags)" with **Adjust**), top tags, the
monthly bars (last 12, tap for the month's numbers), weekdays, the heatmap (tap a cell for its
count and total, "N without a time" note), and the empty, loading and error states. The bars,
tracks and cells grow or fade in with a short stagger. The heatmap colors a cell with one of five
fill steps built from the theme's primary color over the cell track, keeping only fills whose
number (the theme's on-surface or inverse color, or black or white for a theme where none fits)
reaches a WCAG contrast of 4.5:1; every theme preset is checked in dark and light. The Adjust sheet (⚙, the "Adjust" link, and
Settings → General → Reports → Impulse, which opens it with `adjust = true`) sets Auto or a custom
amount and the impulse-prone tags, chosen with the shared tag picker and shown with its
selected-tag chips ("Add tags", as in Momentum); Reset returns the draft to Auto and the default tags, and nothing is saved
until Done. Insights → Reports shows Impulse live with its own summary and Retry; it loads only once
the Reports tab opens.

**Shared month labels.** `MonthAxis` and `monthAxisLabels` in `:ui:core` label month bars with the
full month name when every name fits its slot, else the three-letter form, and thin the labels out
from the newest month rather than shorten them further; a single letter is never used (owner
feedback on the mockup).

## Consequences

- Two Impulse engines exist until the dashboard insights move to the new one; the screen never
  reads the port.
- A tag created later with a default name joins Impulse only while `tag_ids` is `null`; after the
  first Done it must be chosen in Adjust.
- The Auto amount depends on the whole history, so adding expenses in any month can move it.
- A custom amount needs re-entering after a main-currency change.
