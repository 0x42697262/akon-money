# 0032. Receipt import: one expense per printed row, read by an on-device OCR and a Rust parser

- Status: accepted (M1a built: the Rust parser, the store support and the FFI; the Android
  screens and the OCR are M1b)
- Recorded from: the owner's receipt-import decisions 1–33 (33: never silently drop or merge a purchase row) and the approved v3 mockup (local
  planning notes, `docs/planning/receipts/`, gitignored), and the M0 measurement on the owner's
  23 receipts (`docs/planning/receipts/m0/report.md`, aggregate numbers only)

## Context

The owner wants to add the expenses on a photo or screenshot at once: a paper receipt, a card
purchases list or a logbook page. The app is in daily use with live end-to-end encrypted sync,
so the feature must not change the schema, the expense fields or what a backup or sync carries.

M0 compared four readers on the owner's 23 receipts, on the PC: PP-OCRv6 small with a heuristic
parser (A), the same OCR with Qwen3-1.7B or Qwen3-0.6B (B, C), and Qwen3-VL-2B on the image (D).
A was best on every metric (every total right, 21 of 23 receipts with no edit, rows 0.99
precision and 0.96 recall), made no value errors of its own, and costs an estimated 2–4 s per
receipt on the target phone against 45–70 s for B. The parser was tuned on the same 23 receipts,
so its numbers are an upper bound until a held-out set is labeled.

## Decision

- **Parser only in M1** (decision 32): PP-OCRv6 small on the phone through ONNX Runtime (M1b),
  then the Rust parser and reconciliation in a new crate, `crates/receipt`. No AI model ships in
  M1. The model catalog and settings design (decision 21: catalog data, optional SHA-256,
  unverified custom models) stays the plan, and nothing in the parser assumes a model exists or
  does not: a model would hand the same rows to the same review.
- **No kinds** (decision 22): a photo is a list of expenses. The parser has one rule set; a card
  list and a receipt differ only in what is printed (per-row dates, a total, a VAT breakdown).
- **One expense per printed row** (decisions 1, 7, 8, 13, 20, 30):
  - each item line is a row; the quantity goes in the note ("CHKN ADOBO · 2 × ₱195");
  - a printed service charge and an added tax are their own rows;
  - VAT already inside the prices is shown left out (the decision 30 rule: VATable and exempt
    sales plus the VAT come to the rows' sum or the printed total within one unit, or the items
    already add up to the printed total); a total that was not printed (subtotal + service + tax,
    or the rows' sum) is never evidence; VAT added on top is a normal tax row; when unsure the
    VAT row is included and can be unchecked;
  - discount lines are seen and ignored (decision 13): every item keeps its printed price and no
    discount is ever applied implicitly;
  - **decision 33, by construction: every money token on the page ends up in exactly one
    place** (round 5). Rules only move a token between three buckets, and a final sweep turns
    every token no rule placed into a flagged row, so nothing can be dropped and no two amounts
    can merge into one row. A property test checks it on generated pages and on every fixture
    (`count(tokens) == rows + lines`, value for value), and the eval runner checks it on the
    owner's receipts. That check is accounting only: it cannot see a purchase moved into a line.
    A second property test (round 6) checks the classification: purchases whose names start with
    a keyword word ("CASH BOX", "BALANCE BIKE", "TOTAL GYM SHAKER"), with or without a printed
    total, are rows (checked or unchecked), never recognized lines, and with a printed total the
    rows add up to it:
    - **(a) a checked row:** a confident item, tax or service charge;
    - **(b) a recognized line** (`Parse.lines`, "Not used" in the review, where the owner can
      still add one as a row) with its reason: total, subtotal, VAT breakdown, tender, credit
      (a `+` amount, a `CR` mark in the amount's box or the next, the credit column of a
      statement, "thank you"), item count, discount (a discount line, or unlabeled negative lines
      that reconcile the items with the printed total), balance (only with a header word:
      balance lines, a BALANCE column, a statement's amount due above its dated transactions),
      a quantity row's unit price, a leading quantity, points, rounding, zero;
    - **(c) an unchecked row with a flag**, for the owner to decide: `maybe_balance` (balance
      arithmetic without a header; the transaction amount on the same row is its own checked
      row), `maybe_credit` (a credit word without a mark, on any page; an unmarked amount of the
      other sign), `maybe_summary` (an amount due above undated rows; a label that starts with a
      keyword but goes on with other words), `maybe_duplicate_line`
      (an unplaced amount that repeats a row or a total), `unparsed_line` (outside the amount
      column, after the total, beside a row's own amount, on a header line), `above_total`
      (above the printed total plus every negative line on the page), `vat_inside`
      (decision 30's "Include anyway"). **Every flagged row starts unchecked.**
    - **(b) is strict (round 6):** a label is a recognized line only when it is the keyword alone
      or the keyword plus qualifiers from the named table `KEYWORD_QUALIFIERS` (DUE, AMOUNT,
      PHP, TENDERED, RECEIVED, SALES, NO, VAT, EXEMPT, CARD, …) and numbers; currency marks and
      `%` are not words. "TOTAL AMOUNT DUE", "CASH TENDERED" and "SERVICE CHARGE 10%" are lines;
      "CASH BOX" and "CREDIT CARD HOLDER" are unchecked `maybe_summary` rows, checked when the
      rows add up to the printed total only with them (as for `maybe_credit`). OCR misreads of a
      keyword still match: digits read for letters inside a word (`T0TAL`), and, word by word,
      words of at least five letters within 85 % (`VATABIE SALES`); a shorter word must be
      exact, so "TOTAL TOY" is not "TOTAL QTY";
    - **no slip over unsure rows:** the slip rule ("one row = the total") fires only when no
      amount in the item area (above the first summary line, in the amount column, not a header
      line) is left without a row.
  - lists: rows that print a numeric date and a time before the name are rows (one each); rows
    after a first total in a list are kept (`RowsAfterTotal`; undated rows too, at least two, on a
    page with no tender line, since a receipt prints a footer after its payment); two named
    amounts on one OCR row ("COKE 50.00 SPRITE 100.00") are two rows; a quantity row with its
    own line total under an item ("ICED TEA 45.00", "x2 90.00") makes the item's amount the line
    total and its price the unit price; header words (DATE, TIME,
    TERMINAL, BATCH, MERCHANT…) mark a header line only with their usual marker (`:`, `#`, `NO`,
    `ID`), so "NAIA TERMINAL 3 PARKING" and "DATE NIGHT RESTO" stay rows; credit words never
    veto a signed debit ("BILLS PAYMENT MERALCO -₱2,500.00" is an expense); a list whose
    purchases are debits (no positive amount; or a printed total, positive or negative, that is
    the negative amounts' sum; or, without a printed total, at least two negative amounts and
    more negative than positive ones) keeps its positive amounts unchecked as `maybe_credit`
    (`AmbiguousSigns`); possible running balances raise `PossibleBalances`;
  - no items = one row with the total (a card-terminal slip); its row note is empty, because the
    store name goes in the "note for every row";
  - the printed total is information only: the review shows the rows' sum against it;
  - several totals that cannot be one receipt (two on one row, or a second total with another
    amount after new item rows) raise `SeveralReceipts`: the rows are kept, the review warns.
- **The parser's rules are M0's, ported** (`m0/parser_a.py`; research-ocr.md §5): deskew by the
  median text angle and the local row slope; the right-aligned amount column; the leading
  quantity token; numeric-context repair (letters read for digits, a trailing VAT flag); the
  item-count guard; the Philippine keyword table, matched on whole leading words (`CASH
  TENDERED` and `PAYMENTS` match, `CASHEW NUTS` does not; M0's fuzzy match over the whole label
  is now word by word, see above); cash − change to pick the total; dates in the
  Philippine forms, never in the future, at most two years old. Added for lists: per-row dates
  (with or without a year; a row's own date is cut from its name in a dated list, when it has a
  year, or when it leads the name on a page without a printed total, so `MAY 5 NOODLES PACK` on a
  receipt keeps its name), purchases shown as debits
  (`-₱1,234.50`, `−450.00`, `– 1,234.50`), and the credits above. M0's rule that dropped every
  item priced above the printed total is gone (it applied discounts implicitly).
- **Money is integer minor units from the OCR text on** (no floats); every sum is checked; the
  crate follows the `store` no-panic and checked-arithmetic lints (it runs in the `.so`).
- **No English from Rust:** problems are codes (`Unreadable`, `NoRows`, `NoDate`,
  `RowsDifferFromTotal`, `SeveralReceipts`, `AmbiguousSigns`, `RowsAfterTotal`,
  `PossibleBalances`), row flags and line reasons are enums, in the parse result (a line's
  `amount_minor` is signed as printed: a discount is negative), not errors; printed labels are passed through as
  printed. A save fails with the normal expense `ErrorCode`s.
- **Notes** (decisions 23, 26, 27): no store field; an optional "note for every row" goes first
  (prefilled with a detected store name), then the row's note; over 64 characters (one constant,
  `receipt::note::MAX_NOTE_CHARS`, which the store validates against too), Rust shortens only the
  row's part with "…" and flags the row. A row note edited by hand is kept as typed.
- **No schema change, no new expense fields** (decisions 7, 9): the rows are saved as normal
  expenses, all in one transaction through the normal create path (validation, conversion, sync
  capture): all or nothing (decision 6). No photo is kept (decision 2).
- **Tags from history** (decision 32): for each row, the tag set of the latest past expense whose
  note has a part with the same item tokens, else a similar one (half of the tokens shared), else
  the latest one from the same store; one pass over the tagged expenses with hash lookups.
- **Duplicates** (decision 22: any row can be flagged): an existing expense with the same amount
  and currency and a local date within one day (device zone). The words of the "note for every
  row" are left out on both sides, so two items from one store never agree by the store alone.
  `Likely` when the item words agree (Jaccard ≥ ½), or when a row without item words (a slip) has
  a store whose words are in the expense's note; `Possible` when the row or the expense has no
  item words (amount and date only), including a slip against another store's expense, kept on
  purpose: a manual entry often names no store, and a missed duplicate counts the money twice
  while a possible flag costs one tap. Different item words are not a duplicate. A likely match
  beats a possible one, then the closest date, then the newest id. A flagged row stays included
  until Skip.

## Consequences

- Count-based reports (Impulse) count each item of a receipt; the owner accepts it (decision 9).
- The parser's in-sample numbers are an upper bound; the next 20–30 receipts are to be labeled
  as a held-out set, and the model question is revisited only then (decision 32). The local
  runner `cargo run -p receipt --example eval` prints the M0 metrics for any labeled set; no
  receipt data is in the repository and its tests use made-up receipts only.
- New parse rules are text and geometry heuristics: a new layout can fail until a rule covers it.
  Every row stays editable in the review, and the reconciliation shows when the money does not
  add up (a passing check still does not prove every row right).
- The store crate depends on `crates/receipt` for the note tokens and the note limit, so the
  history matching, the duplicate check and the parser share one normalization and one limit.
- Jaccard ≥ ½ on item words misses a re-scan of a row whose note was edited at save time
  ("Chicken adobo" against "CHKN ADOBO"); that is the price of not flagging different items from
  one store. Revisit if a missed duplicate is reported.
- Amounts are read only with exactly two printed decimals (`1,200.00`). A receipt in a currency
  printed without them (JPY `¥1,200`) or with three decimals reads no amount: nothing wrong is
  saved, and the review shows "No expenses found". Non-PHP main currencies need a rule first.
- The parse is bounded (2,000 lines of 256 characters, a step budget per match) but a maximal
  garbage page takes about 3.4 s in a release build on the PC (a real receipt: well under 0.1 s),
  so M1b runs it off the main thread.
