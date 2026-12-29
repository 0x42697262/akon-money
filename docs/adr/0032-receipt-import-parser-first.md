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
    already add up to the total); VAT added on top is a normal tax row; when unsure the VAT row is
    included and can be unchecked;
  - discount lines are seen and ignored: every item keeps its printed price;
  - payments, credits and change are never rows;
  - no items = one row with the total (a card-terminal slip);
  - the printed total is information only: the review shows the rows' sum against it.
- **The parser's rules are M0's, ported** (`m0/parser_a.py`; research-ocr.md §5): deskew by the
  median text angle and the local row slope; the right-aligned amount column; the leading
  quantity token; numeric-context repair (letters read for digits, a trailing VAT flag); the
  item-count guard; the Philippine keyword table; cash − change to pick the total; dates in the
  Philippine forms, never in the future, at most two years old. Added for lists: per-row dates
  (with or without a year), purchases shown as debits (`-₱1,234.50`), and `+` amounts as credits.
- **Money is integer minor units from the OCR text on** (no floats); every sum is checked; the
  crate follows the `store` no-panic and checked-arithmetic lints (it runs in the `.so`).
- **No English from Rust:** problems are codes (`Unreadable`, `NoRows`, `NoDate`,
  `RowsDifferFromTotal`) in the parse result, not errors; printed labels are passed through as
  printed. A save fails with the normal expense `ErrorCode`s.
- **Notes** (decisions 23, 26, 27): no store field; an optional "note for every row" goes first
  (prefilled with a detected store name), then the row's note; over 64 characters, Rust shortens
  only the row's part with "…" and flags the row. A row note edited by hand is kept as typed.
- **No schema change, no new expense fields** (decisions 7, 9): the rows are saved as normal
  expenses, all in one transaction through the normal create path (validation, conversion, sync
  capture): all or nothing (decision 6). No photo is kept (decision 2).
- **Tags from history** (decision 32): for each row, the tag set of the latest past expense whose
  note has a part with the same item tokens, else a similar one (half of the tokens shared), else
  the latest one from the same store; one pass over the tagged expenses with hash lookups.
- **Duplicates:** a row with the same amount and currency as an existing expense, a local date
  within one day and a similar note is flagged (the review keeps it until Skip).

## Consequences

- Count-based reports (Impulse) count each item of a receipt; the owner accepts it (decision 9).
- The parser's in-sample numbers are an upper bound; the next 20–30 receipts are to be labeled
  as a held-out set, and the model question is revisited only then (decision 32). The local
  runner `cargo run -p receipt --example eval` prints the M0 metrics for any labeled set; no
  receipt data is in the repository and its tests use made-up receipts only.
- New parse rules are text and geometry heuristics: a new layout can fail until a rule covers it.
  Every row stays editable in the review, and the reconciliation shows when the money does not
  add up (a passing check still does not prove every row right).
- The store crate depends on `crates/receipt` for the note tokens, so the history matching and
  the parser share one normalization.
