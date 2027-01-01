# 0034. One tag-suggestion core for Scan and the editor, its memory derived from the history

- Status: accepted (built for 0.12.0)
- Recorded from: the owner's receipt decisions 39 to 49 and the approved tags mockup (GitHub
  issue #1)

## Context

Until 0.11 the Scan review suggested tags from history only (ADR 0032, decision 32): the tag set
of the latest expense whose note had the same item words, else a similar one, else one from the
same store. Transfer confirmations broke this: their notes were the generic words `Transfer`,
`Payment` and `Fee` (decision 38), so every transfer matched every other transfer ("same note
`Transfer` as Dec 12" → Shopping). The manual editor had no suggestions at all, only its
"Tags · most used" row and an exact-note prefill.

The owner wants one tagging core for every entry path (decision 48), the payee or biller in the
note (decision 39), generic words that never match past notes (decision 40), fee rows that learn
per payee (decision 45) and no new screen. The memory must sync across the owner's devices
(decision 41) without weakening the sync rules of ADR 0029.

## Decision

- **Notes carry the payee** (decision 39, `crates/receipt/src/payee.rs`): a confirmation's amount
  row is noted `Transfer · <payee>` or `Payment · <biller>` as printed, its fee row
  `Fee · <payee>`. The payee comes from a payee label (`To`, `Transfer to`, `Account name`,
  `Merchant`, `Biller`, `Paid to`, `Purchased from`…) or, on a page with no payee and no sender
  label, from the name rows right above a masked account number. Never a payee: a line with four
  digits in a row (accounts, phones, references, dates), a masked account, a line with a bank or
  wallet word (`Bank`, any word ending in `bank`, "of the Philippines") or a `/`, a line that is
  only a bank or wallet name (BDO, BPI, Landbank, Metrobank, GCash, Maya, GoTyme, InstaPay…: a
  named list used only to keep them out, never to read a page), a label. A trailing ` - <bank>` or
  `(<bank>)`, a bare listed bank or wallet name after at least one name word (`ANA REYES BPI` →
  `ANA REYES`, `ANA GCash` → `ANA`; a generic `Savings Bank` is not stripped but makes the line an
  institution), and masked account or phone fragments after a name (`***456`, `+63 9** ***`), are
  left out; a masked name (`J** D***`) stays as printed; a merchant such as
  Meralco stays. With only a bank left, the note keeps the generic word. Within 64 characters the payee shortens with "…" and the generic
  word stays. Without a payee the note stays the generic word. On the owner's 34 redacted
  transfer expenses, 32 got a payee, all 32 the labeled recipient, none with a number or a bank
  word; amounts, fees and dates are unchanged.
- **One function** (`store::read::tag_suggestions`, FFI `Store::suggest_tags`): note words, a
  scan's payee and the row kind (item, fee, tax, service) in; ranked tags out, each tag once with
  its first reason, a closed code with its values: `TagName`, `LearnedPayee { payee, count }`,
  `LearnedPayeeFee { payee, count }`, `SameItem { date }`, `Similar { note }`, `Store`. Kotlin
  builds the sentence from `:ui:core` strings; Rust builds no English.
- **Rules, in rank order:** the scan's payee is a part of past notes of the same class (their tags,
  most used first, the latest first on a tie, with the count); a part of the note is a part of a
  past note (the latest one's tags); every word of a tag's name is a word of the payee or the
  note (whole words, any case, a plural `s`, `es` or `ies` either way), or for a fee, tax or
  service row, the tag's name has a fee word (a tax word for a tax), the plainest name first; a
  similar past part (Jaccard ≥ ½); the receipt's store name. A fee, tax or service row gets
  exactly one tag: its learned payee tag, else the one tag whose name says the charge (exactly
  "Fee"/"Fees", "Tax"/"VAT" or "Service Charge" first, then a name with that word, then the
  shortest, the most used, a name with the note's own word). `service` and `charge` alone never
  match ("Streaming Service"); only the phrase "service charge" does. The generic words (`Transfer`,
  `Payment`, `Fee`, `Tax`, `VAT`, `Service`, `Charge` and their plurals, `GENERIC_WORDS`) leave
  every note before matching, so they never match a past note; they only pick the fee and tax tag
  names. A note with a fee, tax or service word, and every such row, is a charge: charges and
  items keep separate memories, so a fee learns per payee and never tags the amount row.
- **Memory = the tagged expenses** (decision 49): the index is derived from the expenses and their
  tags, nothing else: no table, no `app_state` key, no op and no `format_version` change. Sync
  carries the memory because it carries the expenses and their notes. Untagged expenses never
  count. A dismissed suggestion is not remembered (v1).
- **Index and budget** (decision 48): `TagIndex` is built in one pass (part keys → expenses,
  tokens → expenses latest first, tag name words). The FFI `Store` keeps it in a `Cache` and
  rebuilds it only after a write to `expenses`, `expense_tags` or `tags` on its connection (a
  counter kept by TEMP triggers: connection-only, never in the file, a backup or sync; creating it
  writes no row, so a suggestion never moves `total_changes()`, which the sign-in check reads) or a
  commit
  from another connection (`PRAGMA data_version`); a settings or rate write keeps it, and
  `restore_db` clears it. The Edit form leaves the edited expense out. A test (`crates/store/tests/tag_suggestions.rs`) holds one
  suggestion under 5 ms with 10,000 expenses: 261 µs per suggestion and a 560 ms build in a debug
  build, 35 µs and 50 ms in release, on the development machine.
- **Scan review** (the mockup): suggested tags are dashed chips with "Suggested · <reason>" and a
  ✕ that dismisses them for the row; a tap accepts them (solid, with a ✕ that removes them). A
  row with a payee and no suggestion offers "＋ New tag: <payee>", which opens a sheet with the
  name prefilled and editable and a category; Create and use tags this row and the other item rows
  with the same payee (never a row added by hand). A tag is never created without that tap. The new
  tag takes the chosen category's color and is a transfer only when every tag of that category
  is one (the Transfers category). A fee, tax or service row applies one suggested tag; an item
  row one tag, or the tag set of one past expense (same item, similar, store). The info note about the notes is
  gone (decision 44). A fee row is asked as a fee, a receipt's service charge as a service row.
- **Editor** (Add expense, Edit): while the note is typed, after a 400 ms pause
  (`EditorConstants.SUGGEST_DEBOUNCE_MILLIS`), the best three suggestions go first in the
  existing "Tags · most used" row (the Edit form: after its chosen tags), as dashed chips marked
  "Suggested". A suggestion is never picked for the user. Suggestions that stay suggested keep
  their places while typing. The Edit form leaves the expense being edited out of the memory, so
  a tag just removed does not come back as suggested.
- **No model** (decision 46): "learns from the user" is this statistical memory of the user's own
  tagged expenses, kilobytes, on the device. Tiny language models (under 10 MiB) are not useful
  for this, and in M0 a 1.7B model picked sensible tags only about 40 % of the time from tag names
  alone; revisit a model only if this memory plateaus.
- **A local eval** (`cargo run --release -p store --example eval_tags -- backup.db`): replays
  every tagged expense, oldest first, suggested from the ones before it, and prints aggregates
  only (top-1 and top-3 hit rates by row kind and by reason). It opens the file read-only. On the
  synthetic fixture: 1,911 rows, top-1 97.0 %, top-3 97.1 %; the fixture repeats its notes, so
  these numbers say the replay works, not how good the suggestions are on real data.

## Consequences

- A confirmation's note now names the payee as printed, so it is personal data like any typed
  note; it never holds an account, reference or bank name. Decision 38 is partly superseded.
- The old `receipt_matches::tags` is gone; its tests moved to the core with the same
  expectations. `receipt_matches` keeps the duplicate check.
- The first suggestion after an expense or tag write rebuilds the index (about 50 ms in release for
  10,000 expenses); settings writes and typing in the editor keep it.
- The TEMP counter and triggers are created on the connection at the first suggestion and again
  if they go missing; they never reach the file, so the schema stays v8.
- A tag renamed or a history edited changes the next suggestion at once: there is nothing else to
  keep in step, and nothing to migrate.
