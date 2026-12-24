# 0026. Insights → Reports: Scenarios (what-ifs), on its own Rust path, with the old saved what-ifs kept byte for byte

- Status: accepted
- Recorded from: the owner-approved Scenarios plan and the v2 interactive mockup (local planning
  notes, `docs/planning/kotlin-rewrite/scenarios/`, gitignored, logic decisions 1–7) and the lane
  `feat/scenarios` (target 0.7.0)

## Context

Scenarios answers "what if I spent differently? How much would I save a year, and how much sooner
would I reach a goal?". The old app's engine was ported to Rust as `analytics::extended::scenarios`
and crosses the FFI inside `Store::extended_metrics`, pinned by the frozen goldens. The port has
rules the owner did not want in the new screen: the baseline is the weighted average of the last
six months **including the current, partial one**; the presets pick "discretionary" categories by
the essential-keyword list (so Trim and Zero-shopping can land on any tag without a bill keyword);
untagged spending is a category called "Uncategorized" that presets and rules can touch; and money
is float major units.

The old app also saved what-ifs in `app_state` under `akon-money:metrics:saved-scenarios:v1`, written
by its `JSON.stringify`. That value is on the owner's phone and must survive unchanged.

## Decision

A new path computes only Scenarios: `analytics::scenarios` and `Store::what_ifs(zone_id)`
(`WhatIfReportOut`), plus pure FFI functions that need no database: `what_if_apply` (rules on a
baseline, with growth), `what_if_solve`, `what_if_goal` and `what_if_rule` (a tag-sheet change in
the old app's units). The FFI names say "what-if" because `ScenarioRuleRecord` and friends already
exist for the port. Its rules:

1. **Baseline.** Per tag, the weighted average (weights 1, 2, …, n, the newest heaviest) of the last
   six **complete** calendar months before today's month in the device zone; the window starts no
   earlier than the first spending month, and a month without spending counts as 0. Only spending
   counts (transfers are out), and an amount of zero or less counts nowhere: a restored row that
   counts as 0 neither starts the window early nor counts as history. The monthly amount is rounded
   once to minor units; the year is
   12 × the month. When there is spending but no complete month yet, the report has no tags
   (`window` is empty) and the screen says so.
2. **Tag.** An expense counts under its first tag, as everywhere in Rust today (not the
   super-category).
3. **Presets** (codes with values; Kotlin writes the words):
   - *Trim the top N* (`TrimTop`) halves the three biggest **flexible** tags.
   - *Pause one tag* (`PauseTag`) pauses the flexible tag named like "shopping" for three months,
     else the biggest flexible tag.
   - The flexible tags are Impulse's default names (Coffee, Snacks, Eating Out, Fun, Gadgets,
     Clothes, Gifts) plus Shopping, matched by the shared `analytics::tag_defaults::tag_ids_named`
     (trimmed, ignoring case, transfer tags never), on every run.
   - *Set aside big buys* (`BankLarge`) leaves out tags with an essential keyword (bills, rent, …,
     the port's `ESSENTIAL_KEYWORDS`) and caps each other tag at its month minus its yearly
     purchases of ₱2,000 or more (converted at the report exponent) spread over the history.
   - *Smooth the spikes* (`CapSpikes`) and *Last year's pace* (`MatchLastYear`) keep the port's
     rules (the median active month of each tag; every tag scaled to last calendar year's total).
   - Rent is never zeroed: no preset uses a 0 multiplier or a pause on an essential tag.
   - A preset that changes nothing is returned with a block code (`NoFlexibleTags`, `NoLastYear`,
     `AtOrBelowLastYear`, `NoLargeBuys`, `SavesNothing`) so the sheet can show why it is disabled.
4. **Solver.** Spends less on the biggest tags first, at most half of each (the port's rule), until
   the yearly target is reached; "Leave bills and rent alone" (on by default) skips the tags with an
   essential keyword. It returns the rules, the target and what it reaches.
5. **One change per tag.** The UI edits one rule per tag: a new change replaces that tag's rules in
   place (at its first position). Rules apply in order per tag, so an old entry with several rules
   for one tag shows as "N changes combined" and stays byte for byte until that tag is edited.
6. **Untagged spending** counts in the yearly total but is not a tag: it is hidden from the editor
   and no preset or rule can touch it.
7. **Saved what-ifs and tag changes.** A tag rename rewrites the tag name inside the saved what-ifs
   in the same transaction as the rename (`store::write::tags::update`, both the in-place edit and
   the renumber). A deleted tag's rule stays: the editor shows "No recent spending under this tag,
   so this change does nothing", and it can be edited or removed.

Money is integer minor units at the report exponent end to end: a rule's yearly amount is rounded
once with `analytics::money::round_minor`, caps convert with `major_to_minor`, and the goal
timeline rounds months up with exact integer division. Ratios (`savings_share_pct`) stay `f64`.
The report also returns its rules (`WhatIfRulesOut`: window months, trim count and cut, pause
months and limits, the big-buy floor, the solver's cut, the growth default/max/step in basis
points, the chart years, the cut step and quick cuts, the cap step in minor units, the cap slider's
120 %, the defaults a new change starts from), so Kotlin keeps no copy of any of them.

**Why a new path.** As for Momentum and Impulse (ADR 0024, 0025): the port reproduces the old
app's numbers, its goldens are frozen and also feed `extended_metrics`' insights. `extended`'s
Scenarios code and its goldens are unchanged.

**The saved what-ifs** (`akon-money:metrics:saved-scenarios:v1`, an existing key, unchanged):

```json
[{"name":"Less eating out","rules":[{"category":"Eating Out","type":"multiplier","value":0.5}]}]
```

- `type` is kebab case: `multiplier` (the kept fraction), `cap-monthly` (major units a month) or
  `zero-months` (a month count). Keys in that order, no others, compact.
- One codec in Rust, `store::scenario_json`, reads and writes it; Kotlin only sees records
  (`Store.saved_what_ifs`, `Store.replace_saved_what_ifs`). Strings are escaped as
  `JSON.stringify` does; numbers are written as JavaScript's `Number.prototype.toString` writes
  them (shortest round-trip digits, the even one of two equally close shortest forms, plain between
  1e-6 and 1e21, else `1e+21`). This matched node 24's `JSON.stringify` on 70,000 sample values.
- A value **reads only if writing it back gives the same bytes.** Anything else (corrupt JSON, an
  unknown field or type, other spacing, `0.50`) is `SavedScenariosUnreadable`: home shows the error,
  and the store refuses every write and skips the rename rewrite, so the value is never changed.
- Saving an edited what-if rewrites the list, and every untouched entry comes out byte for byte.
- A same-name save asks first ("Replaces the saved one") and then replaces that entry in place.

**Settings.** A new key `akon-money:scenarios:settings:v1` (no existing key changes, ADR 0003):

```json
{"growth_basis_points":650,"chart_years":20,"goal_minor":20000000,"set_aside_minor":500000,"currency":"PHP"}
```

- Default: every field `null` (the growth and length come from the rules record: 6 %, 10 years).
- The rate is in basis points (0–1,200, 50 a step), the years one of 5, 10, 20.
- The goal and the monthly set-aside are minor units of `currency` and count only while it is
  still the main currency (like Momentum's custom amount). They are saved only after the user
  types (600 ms after the last keystroke, when the text is a valid amount or empty) or when typed
  text comes back after a process death; opening Scenarios never writes the settings, so a goal in
  another currency and a partly valid value stay as stored.
- The settings hold no tag ids, so the tag editor has nothing to move or drop for Scenarios; the
  saved what-ifs name their tags and follow a rename in Rust (decision 7).

**Open question decided: flexible tags by name, on every run.** Scenarios has no tag chooser, and
its rules name tags, so it reads the flexible tags by name each time through the shared
`tag_ids_named` and stores no ids. A tag renamed away from a default name stops being flexible; a
new tag named "Shopping" becomes one. Impulse's saved choice is not reused: the two reports answer
different questions and the owner adjusts Impulse alone.

**Screens.** `Route.Scenarios(adjust)` opens one screen with three pages (pushed with a slide):

- **Home**: "You spend ₱X a year", **New what-if** (a sheet with three starts: suggestions with
  their savings or a block reason; "I want to save ₱__ a year" with a live preview, "Leave bills
  and rent alone" on; start from scratch), saved cards with savings and up to four tag chips, ⋮
  Rename / Delete with an Undo snackbar, ⚙ Adjust.
- **Editor**: the name (tap to rename), an unsaved dot, Save, ⋮ Add suggestions / Save a set amount
  (both merge: a tag you changed keeps your change, "N tags added, M kept yours · Undo"); a sticky
  result bar ("Saves ₱X a year · ₱Y a month", tweened, a now-vs-what-if bar, tap for details) that
  stays visible above the tag sheet; "Changed" first (the plain-words change, the new bar over a
  ghost of the old one, the yearly savings), then the other tags by monthly spending. The tag
  sheet: Spend less (10 / 25 / 50 % / All of it and a 5 % slider), Set a monthly limit (an amount
  field read by Rust's `evaluate_limit`, any amount ≥ 0, shown grouped, with each failure's own
  message and Done off while the text does not read, and a slider to 120 % of the month in ₱100
  steps that names the chosen amount), Pause for a while
  (1–12 months), the live line "This tag: ₱A → ₱B a month · saves ₱C a year", Remove change, Done;
  it is drawn inside the editor below the sticky bar and can be dragged down. Its controls scroll
  while the live line and the buttons stay pinned at its bottom, and while it is open the sticky
  bar shows only the savings line, so at 200 % text on a 740 dp phone both stay on screen. Leaving with unsaved
  changes asks Keep editing / Discard / Save.
- **Details**: savings a year (a month, spent a year, share of spending), savings by tag (bars
  growing in a stagger), "If you put it aside" (the growth line draws; ⚙ shows the rate) and the
  goal with "At your current pace" and "With this what-if" timelines.
- The draft, the page, the open sheet and its texts live in `SavedStateHandle` (process death). A
  goal typed just before a process death is saved after the restore.
- Tag-sheet edits, merges, removals and saves run one at a time, in the order they were made, so
  an older result never lands last and an edit made while a save is written is kept (and reads as
  unsaved).
- Each Undo carries what it restores in its own snackbar event, and a new snackbar replaces the
  old one: a delete's Undo puts back that what-if (unless one with its name exists again), and a
  merge's Undo puts back the rules only if they have not changed since.
- A draft follows Rust's rename rewrite of its saved entry: when the stored entry differs from the
  draft's baseline only in tag names (same kinds and values in the same order), the draft takes
  those names. This covers a renumber with a new name and a rename made during a process death,
  and a deleted tag whose id a new tag reuses is not a rename. Save then refuses any rule whose tag
  is neither a live tag nor in the stored entry, with a message, so it never writes a stale name.
- Unreadable saved what-ifs turn New what-if off with a reason and offer Try again.
- List keys are typed (one per tag, the same in Changed and the other tags; one per card
  occurrence), so no tag or what-if name can clash with another key. Both editor sections are one
  keyed list, so a tag that gets a change keeps its row and moves up.
- Every bar track in a list spans the full row under its name and value line, so the tracks of one
  list share one width and a long amount never shortens its bar.
- The savings (green) and warning (amber) texts take a theme-aware shade of the app's colors that
  reaches 4.5:1 on every surface they sit on (background and the four surface containers), checked
  over every theme preset, light and dark, with and without pure black. The By-tag and goal bar
  tracks take a shade of `outlineVariant` that reaches 3:1 on their card, checked the same way.
- Insights → Reports → **Scenarios** reads "Try what-ifs on ₱X a year" (loaded only once Reports
  opens, with its own Retry); Settings → General → Reports → **Scenarios** sums up the growth,
  length and goal (checked against Rust's rules through `what_if_rules`; a stored value outside
  them reads as the default) and opens the report with Adjust open (`adjust = true`, once). The opened flag is
  saved only with the first loaded report, so a process death before the load still opens Adjust.

## Consequences

- Two Scenarios engines exist until the dashboard insights move to the new one; the screen never
  reads the port.
- The baseline moves on the first of each month, not on every new expense.
- A saved what-if written by something other than the old app's `JSON.stringify` (or edited by
  hand) reads as unreadable until it is fixed outside the app; it is never overwritten.
- `TagPickerSheet` and `SelectedTagChips` are not used here: the editor lists every tag with
  spending, and the cards show read-only chips.
