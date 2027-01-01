# 0035. "Usually next": History ghost rows for the expenses usually saved together

- Status: accepted (built for 0.13.0)
- Recorded from: the owner's decisions 57, 58 and 62 and the approved mockup
  (`docs/planning/predict-next/interactive.html`, placement B; local only)

## Context

Some expenses come in groups: a transfer and its fee, a second fee to the same wallet, a coffee
and a croissant. The owner saves part of a group and forgets the rest, or types the same three
rows again every time. Decision 57 proposed predicting the missing ones from the history; the
owner picked placement B (decision 62): ghost rows at the top of History's Today, each with ＋ and
✕, with the usual tag set of decision 58 (the same "Suggested tags from a payee" setting as Scan).

Nothing may change the schema (Hard constraint 1), every rule lives in Rust, and whatever is
remembered must sync without weakening ADR 0029.

## Decision

- **Members** (`crates/store/src/read/usually_next.rs`): an expense is a member by its note words,
  read by the tag suggestions' tokenizer (`receipt::text`, whole note, quantity parts and
  digit-only words left out): "Fee · Pag-IBIG MP2" and "fee pag-ibig mp2" are one member, and so
  are "Biller 3" and "Biller 7". A note of only generic words ("Transfer", "Fee", ADR 0034's
  `GENERIC_WORDS`) or no note also keys on its sorted tag set, so "Transfer" to Savings and
  "Transfer" to MP2 are two members; an expense with neither words nor tags is no member.
- **Sessions**: the expenses with a time, oldest first (by instant, then id). A session starts at an
  expense and holds every later one within 30 minutes of it, both ends included
  (`SESSION_WINDOW_MINUTES`); the next expense after that starts a new session. A bare date has no
  time and joins no session.
- **Groups**: a member's usual companions are the members that shared at least 3 of its past
  sessions (`MIN_TOGETHER`) and more than half of them ("usually", the same share as ADR 0034's
  usual tags), the most shared first, at most 5 (`MAX_GROUP_MEMBERS` 6 with the member). The member
  and its companions are its group; the group's id is a 64-bit FNV-1a hash of its sorted member
  keys, a member's id the hash of its key (identifiers only, not a secret). A coffee bought every
  day with a croissant on 3 of 6 days predicts nothing; every croissant came with a coffee, so a
  croissant predicts the coffee.
- **Predictions** (`UsualNext`): when a member was saved today (the device zone's date), its
  companions not saved today are predicted, at most 5 (`MAX_PREDICTIONS`), the most shared first,
  then in their usual order after it (the seconds from it in the latest shared session), then by
  key. Each carries the member's latest note as saved; the most common amount and currency of its
  last 20 saves (`AMOUNT_WINDOW`, the payee tag window), the latest on a tie, in integer minor
  units and its own currency; its usual tag set in the payee tag mode (`usual_set`, ADR 0034's
  learner: usual tags, the one most used tag, or the most common combination, from its tagged
  saves); the count of shared sessions and the note it comes with (the reason). Past sessions are
  the ones that end before today's first expense, so what is saved today never changes the
  counts. A member two saved members predict keeps the larger count. Nothing is predicted from
  fewer than 3 shared sessions, from a day with nothing saved, or for a member saved today.
- **Dismissals** (decision 57), the synced `app_state` key `akon-money:usually-next-dismissals:v1`
  (`crates/store/src/usually_next_json.rs`): a compact JSON list, the latest group first,
  `[{"group":"<16 hex>","date":"YYYY-MM-DD","streak":1,"hidden":["<16 hex>"]}]`. ✕ hides that
  member for the day (any group predicting it). Three dismissals in a row stop the group
  (`STOP_AFTER`): one dismissal a day counts, and a day on which a member of the group was saved
  without a dismissal breaks the row (the streak starts again at 1). A stopped group stays stopped.
  The value is typed: anything that is not exactly this shape (an unknown field, a repeated group,
  a streak outside 1 to 3, a date not written `YYYY-MM-DD`, more than 32 groups or 5 hidden members,
  more than 8 KiB) reads as no dismissals. A 33rd group forgets the oldest group still predicting
  first. The full list stays under 8 KiB, far under the 64 KiB sync op limit. A dismissal that is
  no longer one of today's predictions writes nothing. The write runs in one transaction with its
  sync capture, like every setting; it syncs as its exact string (`docs/sync-app-state.md`). Two
  devices dismissing offline keep the later list (the list caveat there). Ids hash note words and,
  for generic notes, tag ids: a renamed note or a renumbered tag makes a new group, which starts
  without dismissals.
- **Index and budget**: `NextIndex` is built in one pass over every expense (members, sessions);
  the FFI `Store` keeps it in a `Cache` with ADR 0034's stamp (the TEMP write counter and
  `PRAGMA data_version`), so it is rebuilt only after an expense or tag write or another
  connection's commit; a dismissal (a settings write) keeps it; `restore_db` clears it. The
  dismissals are read on every call. A test holds one prediction under 5 ms with 10,000 expenses
  (`one_prediction_stays_under_five_milliseconds_with_ten_thousand_expenses`): about 1 ms per
  prediction and a 66 ms build in a debug build, 80 to 145 µs and 13 ms in release
  (`docs/facts.md` F-95).
- **FFI**: `Store::usually_next(today, zone_id, payee_mode)` and
  `Store::dismiss_usually_next(group, member, today, zone_id)`; a bad date is
  `ReportDateInvalid`, a bad zone `ZoneUnknown`.
- **History** (`:ui:feature:history`): the predictions are ghost rows right under the Today header
  of the Timeline: a dashed primary outline, the first tag's icon dimmed, the note, "Usually next ·"
  with the tags as outlined chips, the amount (formatted like the other rows), ✕ and a filled ＋,
  each a 48 dp target with its own label ("Hide <note> for today", "Add <note> now"); the row reads
  "Usually next: <note>, <amount>. Saved with <note> N times." At 150 % text and above the amount,
  ✕ and ＋ move to a second line. ＋ saves the expense now (today's date, the current time) through
  the normal create path (`ExpenseRepository.create`, so the outbox and sync as usual); in another
  currency it takes today's rate (`rateFor`), and when that needs a typed rate it opens Add
  expense prefilled instead. Tapping the row, or a long press on ＋, opens Add expense prefilled
  (amount, currency, today, tags, note). A row goes at once after ＋ or ✕ and stays gone. No ghost
  rows while a search, a filter, a sort other than newest, a grouping, a drill-down or a selection
  is active, nor when nothing is predicted; a failing prediction shows none and leaves the list.
- **Not built**: placements A (a Home card) and C (a snackbar after saving), "Add both", and a way
  to undo a stopped group other than the group changing.

## Consequences

- No schema change, no migration, no new op kind: the memory is the expenses (like ADR 0034), and
  the only remembered state is one synced setting that any device can drop without losing data.
- The first prediction after an expense write rebuilds the index (about 13 ms in release with
  10,000 expenses); History reads it again after every write (the data layer's change signal).
- "Usually" depends on the sessions: a dismissed day that saves only the trigger adds a session
  without its companions, so a habit that stops fades out by itself after a while even without
  three dismissals in a row.
- Digit-only words never tell two notes apart ("Biller 3" and "Biller 7" are one member), the same
  as ADR 0034's matching.
