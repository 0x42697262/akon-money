# 0032. Receipt import: one expense per printed row, read by an on-device OCR and a Rust parser

- Status: accepted (M1a built: the Rust parser, the store support and the FFI; the Android
  screens and the OCR are M1b)
- Recorded from: the owner's receipt-import decisions 1–32 and the approved v3 mockup (local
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
  - discount lines are seen and ignored: every item keeps its printed price, even one above the
    printed total (the row is marked `above_total`), and no discount is ever applied implicitly;
  - **never silently drop or merge a purchase row** (round 4): when the parser is unsure whether
    an amount is a balance or a credit, it keeps the row with a reason flag (`maybe_balance`,
    `maybe_credit`) and the review shows it flagged (a `maybe_credit` row unchecked). A wrong row
    the owner deletes is better than a purchase silently lost;
  - payments, credits and change are never rows when the page says so: tender lines, `+`
    amounts, a `CR` mark (in the amount's box or the next one), the credit column of a
    statement, "thank you", and credit words (payment, credit, refund, reversal, cashback,
    deposit) on a positive amount of a page without a printed total. Credit words never veto a
    signed debit ("BILLS PAYMENT MERALCO -₱2,500.00" is an expense);
  - possible credits are kept unchecked as `maybe_credit`: a credit word on a page with a printed
    total (unless the rows add up to the total only with it: then it is a purchase, "BOTTLE
    DEPOSIT 10.00"); the unmarked positive amounts of a list whose purchases are debits (no
    positive amount; or a printed total, positive or negative, that is the negative amounts'
    sum; or, without a printed total, at least two negative amounts and more negative than
    positive ones); and the unmarked negative amounts beside purchases on a page without a
    printed total. The review also warns (`AmbiguousSigns`). A receipt's negative lines (with a
    printed total) are discounts or voids and stay ignored (decision 13);
  - balances are never expenses or totals: balance lines (statement, previous, outstanding,
    running balance, credit limit, available credit, minimum due), a statement's summary total
    (TOTAL AMOUNT DUE) printed above its transactions (a total with no item row above it and at
    least two dated item rows below), and a balance column under a header naming at least two
    columns (DEBIT, CREDIT, BALANCE, AMOUNT; each amount belongs to the nearest header). Balance
    arithmetic alone (each amount changes by the one before it, oldest or newest first, on a
    page without a printed total, quantity rows excluded) never drops an amount: the rows are
    kept and flagged `maybe_balance` with the amount printed before it (`other_amount_minor`);
  - no items = one row with the total (a card-terminal slip); its row note is empty, because the
    store name goes in the "note for every row";
  - the printed total is information only: the review shows the rows' sum against it;
  - several totals that cannot be one receipt (two on one row, or a second total with another
    amount after new item rows) raise `SeveralReceipts`: the rows are kept, the review warns.
- **The parser's rules are M0's, ported** (`m0/parser_a.py`; research-ocr.md §5): deskew by the
  median text angle and the local row slope; the right-aligned amount column; the leading
  quantity token; numeric-context repair (letters read for digits, a trailing VAT flag); the
  item-count guard; the Philippine keyword table, matched on whole leading words (`CASH
  TENDERED` and `PAYMENTS` match, `CASHEW NUTS` does not); cash − change to pick the total; dates in the
  Philippine forms, never in the future, at most two years old. Added for lists: per-row dates
  (with or without a year; a row's own date is cut from its name in a dated list, when it has a
  year, or when it leads the name on a page without a printed total, so `MAY 5 NOODLES PACK` on a
  receipt keeps its name), purchases shown as debits
  (`-₱1,234.50`, `−450.00`, `– 1,234.50`), and the credits above. M0's rule that dropped every
  item priced above the printed total is gone (it applied discounts implicitly).
- **Money is integer minor units from the OCR text on** (no floats); every sum is checked; the
  crate follows the `store` no-panic and checked-arithmetic lints (it runs in the `.so`).
- **No English from Rust:** problems are codes (`Unreadable`, `NoRows`, `NoDate`,
  `RowsDifferFromTotal`, `SeveralReceipts`, `AmbiguousSigns`) in the parse result, not errors; printed labels are passed through as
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
