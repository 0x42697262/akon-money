# 0034. One tag-suggestion core for Scan and the editor, its memory derived from the history

- Status: accepted (built for 0.12.0; payee tag sets and their setting in 0.12.1; merged
  suggestions in 0.14.0)
- Recorded from: the owner's receipt decisions 39 to 50 and 67 and the approved tags mockup
  (GitHub issue #1)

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
  its first reason, a closed code with its values: `TagName`, `LearnedPayee { payee, count, set }`,
  `LearnedPayeeFee { payee, count, set }`, `SameItem { date }`, `Similar { note }`, `Store`,
  `Merged { parts }` (see "Merged suggestions"). Kotlin
  builds the sentence from `:ui:core` strings; Rust builds no English.
- **Rules, in rank order:** the scan's payee is a part of past notes of the same class (their tags,
  most used first, the latest first on a tie, with the count); a part of the note is a part of a
  past note (the latest one's tags); every word of a tag's name is a word of the payee or the
  note (whole words, any case, a plural `s`, `es` or `ies` either way), or for a fee, tax or
  service row, the tag's name has a fee word (a tax word for a tax), the plainest name first; a
  similar past part (Jaccard ≥ ½); the receipt's store name. A fee, tax or service row gets its
  learned payee tags (one tag, or a set: see "Payee tag sets"), else exactly one tag: the one tag
  whose name says the charge (exactly
  "Fee"/"Fees", "Tax"/"VAT" or "Service Charge" first, then a name with that word, then the
  shortest, the most used, a name with the note's own word). `service` and `charge` alone never
  match ("Streaming Service"); only the phrase "service charge" does. The generic words (`Transfer`,
  `Payment`, `Fee`, `Tax`, `VAT`, `Service`, `Charge` and their plurals, `GENERIC_WORDS`) leave
  every note before matching, so they never match a past note; they only pick the fee and tax tag
  names. A note with a fee, tax or service word, and every such row, is a charge: charges and
  items keep separate memories, so a fee learns per payee and never tags the amount row.
- **Payee tag sets** (decision 50, 0.12.1): rule 1 follows a setting, a typed `PayeeTagMode`
  passed into the core (FFI `suggest_tags(…, payee_mode)`), stored as the synced `app_state` key
  `akon-money:payee-tag-mode:v1` (`usual`, `most-used`, `most-common-set`; anything else reads as
  `usual`), chosen in Settings → Tags → "Suggested tags from a payee":
  - **Usual tags** (the default): every tag on more than half of the payee's last 20 tagged
    expenses (`USUAL_WINDOW`), at most 4 (`USUAL_MAX`), most used first, then the latest, then the
    tag id; when no tag clears half, the one most used tag of the whole history. [A,B,X,Y] and
    [A,B,Z,W] give [A,B]; five [A] and two [A,B] give [A]; one expense with three tags gives all
    three.
  - **Most used tag only**: the 0.12.0 rule, unchanged (every test written before decision 50
    pins it, and a golden test pins one history's whole output).
  - **Most common combination**: the exact tag set used most often for the payee, the latest on a
    tie, its tags in the payee's ranking order.
  A set of two or more tags carries `set: true` and a `count` that every tag of it reached: for
  usual tags, the least used tag's count in the window (so [A,B], [B,C] and [A,C] give A, B and C
  with count 2, though no expense has all three; never 0); for the most common combination, the
  uses of the exact set. One tag carries `set: false` and its own count. Kotlin says "you used
  these for Zed (7 times)" for a set and "you used this…" for one tag. A fee, tax or service row
  follows the mode too: the one-tag rule (M1) stays only for the tag-name match. `limited` never
  cuts a leading set: the editor's limit of three returns a set of four whole. Settings reads the
  window from the core (FFI `payee_usual_window`), so its "last 20 expenses" follows the constant.
- **A note part is a payee** (decision 48, one core everywhere, confirmed by the coordinator in
  0.12.1): in the two set modes, a query without a scan's payee takes the first part of its note
  that has a memory of its class as the payee. This covers the editor (Add expense, Edit) and a
  receipt's item rows, which never carry a payee. So it reaches every typed item, not only billers:
  with 3× "Lunch" [A,B] and 3× "Transfer · Zed Cruz" [C,D] in the history, typing
  "Lunch · Zed Cruz" suggests [A,B] as "you used these for Lunch (3 times)", then [C,D] as the
  same item as Zed Cruz's latest; a receipt row "LUNCH" suggests [A,B] the same way. "Most used
  tag only" keeps 0.12.0's rule there: no note part is a payee, and "Lunch" is a same-item match
  (`a_typed_note_takes_its_first_part_with_a_memory_as_the_payee_in_the_set_modes`).
- **Merged suggestions** (decision 67, 0.14.0): rules 1 and 3 no longer take turns for an item.
  The owner has a tag named after a payee ("Zed"), and every expense carrying it also carries
  "CC Payment"; older scans of that payee were saved with "CC Payment" alone under the 0.12.0
  one-tag rule. Rule 1 won first, so the Scan review applied "CC Payment" alone, the owner saved
  it that way, and the loop fed itself. Now, when a tag is named by the scan's **payee** (every
  word of the tag's name is a word of the payee), or, in the editor, by a **whole note part** (the
  payee's stand-in: the part's words and the tag's words name each other, as in "zed", "Payment ·
  ZED" or "Steam top-up · Zed"), one group goes first: those named tags (rule 3's order), then
  their **companions** (the tags on more than half of the last 20 expenses carrying the named tag,
  `USUAL_WINDOW`, once at least 3 carry it, `COMPANION_MIN_CARRIERS`: one or two expenses say
  nothing about what usually goes with a tag; every expense counts, with a note or without; the
  edited expense is left out and the 21st latest fills its place; most used first, then the
  latest, then the tag id), then the payee's learned set in the current mode ("most used tag
  only": its one most used tag) for the tags not already in, at most 4 (`MERGED_MAX`). Every tag of
  the group carries the same `Merged { parts }` reason, whose parts say, in order, where its tags
  come from: `TagName`, `Companions { tags }` (the companions' names, only those kept), and
  `LearnedPayee { payee, count, set }` only when a learned tag is in the group that neither the
  name nor a companion brought. Kotlin joins the parts with " · ": "your tag name · usually with
  CC Payment", "your tag name · usually with CC Payment · you used these for ZED (8 times)". The
  group is a set to Kotlin and to `limited` (applied whole in Scan, first and whole in the editor,
  never cut by a limit; a limit stops at the group's end, so a learned set's tags the cap left
  after it are cut like any other). **The entry path decides the stand-in:** the query carries
  its source (`SuggestSource`, FFI `SuggestSourceInput`: `Scan` or `Editor`), set by the data
  layer (the Scan repository asks as `Scan`, the editor's tag repository as `Editor`), so a
  receipt's item rows, which have no payee, never merge: their own history (same item, the note
  part's learned set) stays first with no companions. A word inside a longer part never merges
  either: with "nova snacks" last saved as [Snacks, Groceries] and three other Snacks expenses
  carrying Dining Out, "nova snacks" still suggests [Groceries, Snacks] (the set modes) or
  [Snacks, Groceries] (same item), as in 0.13.0, from Scan and the editor alike
  (`a_receipt_item_keeps_its_own_history_first_without_companions`). A named tag with no companion and no learned tag to add keeps rule 3
  as it was (plain `TagName`, in its old place). A transfer tag is a companion only when it clears
  the same threshold. Charges (fee, tax and service rows) never merge: their one-tag rule (M1)
  stays. Generic words still never match a note, and a tag whose name has one ("CC Payment") is
  never named by a note. Tests: `a_tag_named_for_the_payee_comes_with_its_usual_companions` and
  the tests after it in `crates/store/tests/tag_suggestions.rs`, in all three modes.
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
  build, 35 µs and 50 ms in release, on the development machine. In 0.12.1 the same test times each payee mode
  on one build: 34 µs (usual tags), 33 µs (most used tag only) and 46 µs (most common
  combination) per suggestion in release, 319, 318 and 427 µs in debug (`docs/facts.md` F-94). In
  0.14.0 the test also asks merged groups (a named tag with a companion): 29, 29 and 41 µs per
  suggestion and a 49 ms build in release; 217, 206 and 278 µs and a 515 ms build in debug; with
  the merge limited to a payee or the editor's whole note part, 34, 33 and 52 µs and a 54 ms build
  in release on a loaded machine (`docs/facts.md` F-98).
- **Scan review** (the mockup): suggested tags are dashed chips with "Suggested · <reason>" and a
  ✕ that dismisses them for the row; a tap accepts them (solid, with a ✕ that removes them). A
  row with a payee and no suggestion offers "＋ New tag: <payee>", which opens a sheet with the
  name prefilled and editable and a category; Create and use tags this row and the other item rows
  with the same payee (never a row added by hand). A tag is never created without that tap. The new
  tag takes the chosen category's color and is a transfer only when every tag of that category
  is one (the Transfers category). A payee's set is applied whole on any row; otherwise a fee,
  tax or service row applies one suggested tag, an item row one tag or the tag set of one past
  expense (same item, similar, store). Every suggestion of two or more tags, whatever its reason
  (a payee's set, the tags of one past expense), shows dashed chips each with its own ✕, which
  drops only that tag (the last one dismisses the suggestion), and one reason line; a payee's set
  keeps that layout down to its last tag. A one-tag suggestion keeps the single ✕ after its
  reason. The info note about the notes is
  gone (decision 44). A fee row is asked as a fee, a receipt's service charge as a service row.
- **Editor** (Add expense, Edit): while the note is typed, after a 400 ms pause
  (`EditorConstants.SUGGEST_DEBOUNCE_MILLIS`), the best three suggestions go first in the
  existing "Tags · most used" row (the Edit form: after its chosen tags), as dashed chips marked
  "Suggested"; a payee's set goes first, whole. A suggestion is never picked for the user. Other
  suggestions that stay suggested keep their places while typing. The Edit form leaves the expense being edited out of the memory, so
  a tag just removed does not come back as suggested.
- **No model** (decision 46): "learns from the user" is this statistical memory of the user's own
  tagged expenses, kilobytes, on the device. Tiny language models (under 10 MiB) are not useful
  for this, and in M0 a 1.7B model picked sensible tags only about 40 % of the time from tag names
  alone; revisit a model only if this memory plateaus.
- **A local eval** (`cargo run --release -p store --example eval_tags -- backup.db`): replays
  every tagged expense, oldest first, suggested from the ones before it, and prints aggregates
  only (top-1 and top-3 hit rates by row kind and by reason). It opens the file read-only. On the
  synthetic fixture: 1,911 rows, top-1 97.0 %, top-3 97.1 %; the fixture repeats its notes, so
  these numbers say the replay works, not how good the suggestions are on real data. A third
  argument picks the payee mode (`usual`, the default, `most-used` or `most-common-set`); on the
  fixture all three give 97.1 % top-1 and top-3, the same as 0.12.0 there. With merged
  suggestions (0.14.0) all three modes still give 97.1 % top-1 and top-3, and no fixture row leads
  with a merged group: the fixture's notes name tags only by a word inside a longer part, and
  the eval asks its typed notes as the editor (`SuggestSource::Editor`).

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
