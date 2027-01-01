# 0032. Receipt import: one expense per printed row, read by an on-device OCR and a Rust parser

- Status: accepted (M1a built: the Rust parser, the store support and the FFI; M1b built: the
  on-device OCR, the capture and crop screens, the review and the Scanning settings)
- Recorded from: the owner's receipt-import decisions 1–33 (33: never silently drop or merge a purchase row), 34, 36 and 38 (transaction confirmations; 38 supersedes 35) and the approved v3 mockup (local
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
- **Transaction confirmations** (decisions 33, 34, 36 and 38; v0.11.0): a bank or e-wallet
  screenshot of one transfer or payment (a "label → value" page) is read by `receipt::confirm`
  before the receipt rules, generic for any app (no templates, no brand lists). The rule: it
  fires only when the page is unambiguously ONE transaction; when unsure, the receipt and list
  rules read the page, and confirmation mode never merges distinct amounts.
  - **When**: the page names a transfer, a payment, money received or a failure (whole words:
    `TRANSFER`, `SENT`, `INSTAPAY`, `PAYMENT`, `PAID`, `PURCHASED`, `MERCHANT`, `RECEIVED`,
    `CASH IN`, `FAILED`…); prints no card-terminal word (`TERMINAL`, `BATCH`, `TRACE`,
    `APPROVAL`: a slip stays a slip); has a marker of a transaction page (a status word such as
    `SUCCESSFUL` or `TRANSFERRED`, a reference label such as `Reference No.` or `Payment ID`, or
    an action button such as `Confirm` or `Next`; a fee line alone is not one, receipts print fees
    too); and has one transaction's structure: at most one amount label, one total, one headline
    and one other labeled amount (a notification). A list prints several of one of them, equal
    amounts included, and goes to the list rules.
  - **The amounts**: the amount is labeled (`Amount`, `Transfer Amount`, `Amounting to`, `Paid to
    merchant`…) or a headline with no label (`- ₱` included); a fee is a label ending in `Fee`; a
    total is `Total`, `Total Amount`, `Total Amount Sent`, `Total Amount Deducted`…. A value on
    the line under its label pairs with it. The total decides by arithmetic: amount + fee =
    total, the fee is separate; amount = total with a fee above zero, the fee is already in it and
    the amount row is the total minus the fee; a total alone beside a fee is the amount plus the
    fee (the amount row is the total minus the fee, `Row::printed_minor` keeps the printed value);
    any other total does not fit. Every other amount must be zero, a balance or limit, a
    status-bar number (the top 4 % of the page) or a repeat of the amount.
  - **Rows**: one item row, the amount, noted `Transfer` (sent money) or `Payment` (whenever the
    page names a merchant, a purchase or a paid amount); a service row noted `Fee` when a fee
    above zero is charged (never the printed label, which can name a bank). `FREE` or `0.00` adds
    nothing. The rows add up to the money that left. Since 0.12.0 (decision 39, ADR 0034) each
    note is followed by the payee or biller as printed (`Transfer · MARIA SANTOS`,
    `Fee · MARIA SANTOS`), shortened to fit and never an account, reference or bank name; without
    a payee the note stays the generic word. No store name prefills the "note for every row"; the
    shared note, when typed, goes first as on every row. The review shows no note about generic
    words (decision 44). Tags come from the one suggestion core (ADR 0034).
  - **Lines** (decision 33): the headline and any repeat of the amount are `Repeated`, the total
    is `Total`, a `FREE` fee is `Waived`, a zero fee `Zero`, a status-bar number `StatusBar`.
  - **Not an expense**: money received (`Received`, `Receive`, `Cash in`, `Refund`, `Reversal`,
    `Credited`, `Deposited`, `Incoming`…), failed transfers and screens before sending (no
    success word and no reference: a review or confirm screen, a form with the amount typed) keep
    their rows unchecked (`MoneyReceived`, `TransferFailed`, `NotCompleted`) with the problem of
    the same name, which the review shows as a notice. A transfer form with no amount (a balance
    and a limit) has no row: its amounts are `Balance` lines (`TRANSFERLIMIT`, `DAILYLIMIT`…
    joined the balance keywords).
  - **Unclear**: a transaction page with one transaction's structure whose amounts do not fit (a
    second fee, cashback, points, a total that is neither) is read by the receipt rules with every
    row unchecked (`UnparsedLine`), no store name and the `UnclearTransaction` notice: the wrong
    money is never checked.
  - **Measured** on the owner's 40 transfer screenshots, from their redacted OCR only (names and
    numbers replaced; the images are never read): `cargo run -p receipt --example eval_transfers`
    scores the kind, amount, fee, date and "no extra checked row" against the corrected labels
    (aggregate numbers only): kind 40/40, amount 34/34, fee 6/6, no fee row when none is charged
    28/28, date 34/34, no extra checked row 34/34, every amount accounted for 40/40 (before:
    kind 6/40, amount 18/34, no extra checked row 14/34). The parser was built against the same
    40, so these are an upper bound like the receipt numbers. The 23-receipt eval is unchanged.
    Committed tests use 31 made-up look-alikes (`crates/receipt/tests/confirmations.rs`): 22
    transaction pages (one of them a form with no amount) and 9 that must not be read as one
    (lists of equal amounts, unclear amounts, a receipt paid by transfer, a card slip with an
    amount and a reference).
- **Each row's currency comes from its own line** (decisions 53, 54 and 61; 0.13.0), in
  `receipt::currency` (the named tables) and `receipt::settle`:
  - **Marks**: ISO codes the app knows (the same table as `store::currency::CURRENCIES`, a store
    test keeps them equal), currency words (yen, dollar(s), euro(s), pound(s), won, yuan, RMB,
    baht, ringgit, rupiah, dong, rupee(s), dirham, riyal, franc(s), peso(s)) and symbols (¥ 円 元 €
    £ ₩ ฿ ₫ ₹ ₱, US$ S$ HK$ A$ C$ NT$ NZ$ CN¥ RM Rp, $; a dollar's prefix may sit one space from
    its sign, `US $12.00`). A mark counts only right next to its number, in the amount's box or
    the one beside it; a word counts only after the number (before it, "QUARTER POUND" is an item
    name); a mark followed by another number belongs to that number. A code or word beats a
    symbol, one currency beats any dollar, and ¥ is the yuan on a page that prints 元 or RMB or
    prints ¥ with cents anywhere (the yen has no minor unit). Marks are cut from the notes, with a
    sign they leave behind (`Refund -USD 12.00` is "Refund").
  - **Whole numbers** (`¥1,200`, `1,200円`, `₱245`, `Rp 15.000`) are amounts only with a mark in
    the same box, never beside `/` or `:` (a date or a time). A code or word beside one counts
    only when no word follows in its box, so "1 Pound Cake", "2 Dollar Socks" and "TRY 2 FOR"
    keep their names; a symbol always counts. With the mark of a three-decimal currency (KWD),
    one group is its decimals: `KWD 1.250` is 1.250 dinars (never 1,250). When the main currency
    has fewer decimals than such an amount needs (`KWD 0.375` read in centavos) the amount is cut
    toward zero and the row is unchecked with `FractionNotHeld`. The decision-33 token count uses
    the same scan, so the invariant still holds.
  - **Rules v2** (gates G1, G1b and G1c; coordinator round 4). Most Philippine receipts and
    statements print no ₱ mark, so a page without a mark is in pesos. **Evidence** counts only
    from marks on checked rows, totals, unit-price columns (`3 @ USD 4.99`) and a declaration;
    marks on lines left unparsed or unchecked (a promotion "Win a trip worth US$500", a loyalty
    line "1 pt per $1") never count. **Main evidence**: a main mark on that evidence (₱, PHP, Php,
    peso), a declared main currency, or an accepted pair (a pair without a rate is not). A **declaration** is a code in
    parentheses or after IN or CURRENCY on a line without amounts and with a header word
    (AMOUNT, AMT, PRICE, PRICES, TOTAL, CURRENCY); "(RON)" alone or "DINE IN USD" declare nothing.

    | Case | The row | Source | Amber |
    |---|---|---|---|
    | its own mark (or its unit price's mark, for a quantity) | that currency | `Line` | no |
    | a pair accepted: a foreign-marked and an unmarked amount on one row, the implied rate within 20 % of the store's day rate | the foreign amount, with the unmarked one as its exact main amount | `Line` | no |
    | a pair rejected (a day rate that disagrees) | the unmarked amount in the pair's foreign currency | `Rows` | yes |
    | a pair with no day rate (offline, or a manual-only currency without a stored rate) | the printed foreign amount; the unmarked one is a Not used line, "Same amount in your main currency" | `Line` | yes |
    | unmarked, the page declares a currency | that currency | `Page` | no |
    | unmarked, a foreign-marked total the rows add up to | that currency | `Rows` | no |
    | unmarked, a foreign-marked total the rows do not add up to | main | `Main` | yes |
    | unmarked, foreign evidence and no main evidence | main | `Main` | yes |
    | unmarked, otherwise | main | `Main` | no |
    | a bare "$" | the declared dollar, or the one dollar named in the evidence, else the most used dollar | `Page`, `Rows`, `Dollar` | only `Dollar` |

    A pair candidate is never a multiple of its foreign amount (a quantity), nor equal to a
    foreign-marked amount elsewhere (a total) or to their sum. The check
    (`receipt::currency::within_percent`, `PAIR_RATE_TOLERANCE_PERCENT` = 20, rounding like the
    store's conversion) runs in the parse: `Store.read_receipt` reads the page once, looks up the
    store's rate for each pair's currency and day (`store::read::currency::day_rate`: that day's,
    else the latest in the 7 days before, for weekends and holidays), and reads it again with
    them; the app fetches a missing rate (`rateFor`) and reads once more. Rows are never unchecked
    only because of currency certainty. The most used dollar is the store's `most_used_dollar`
    (most expenses, the latest on a tie, USD without any).
  - **A row in another exponent** is rescaled exactly (`¥1,200` is 1,200 yen); an amount its
    currency cannot hold (`Prices in JPY` with `800.50`) keeps the main currency's units and is
    unchecked with `FractionNotHeld` ("Has more decimals than its currency uses"), never silently
    saved in the main currency. The page's totals, charges and lines follow the
    page's currency the same way (a line keeps the token as read in `printed_minor`, which the
    decision-33 accounting compares), and `rows_sum_minor` adds only the rows in the page's currency.
  - **One purchase in two currencies** ("USD 15.49 · PHP 899.00" on one row, or the peso amount
    alone with its mark on the line below) is ONE row in the foreign currency with the peso amount
    as its exact main amount and a `Converted` line; an accepted unmarked pair (above) is the same.
    A rejected pair keeps the unmarked amount (the one paid) as the row, in the foreign currency,
    amber, so a tax, tip or discount column is never lost. A pair with no rate to check it keeps
    the printed foreign amount as the row, amber, and offers the unmarked amount under Not used
    (gate G1d, L10), so a peso column is never read as dollars and the owner can still add it. The FFI hands the review the manual
    rate that converts a row to exactly its main amount (`store::expression::exact_rate`, the
    shortest decimal that does, at most 18 decimals), so it is saved through the existing rate
    fields: no schema change.
  - **"Amount − fee = total to bank"** (a wallet paying out to a bank): when no other reading
    fits, an amount equal to the labeled amount minus the fee is the transfer row, the fee its own
    row and the labeled amount a total line; the two rows add up to the amount.
  - **The review** (Kotlin) has no currency chips: tapping a row's amount opens a menu anchored at
    it (the currency found ✓, the main currency, the three most recent, **All currencies…**; for
    an unsure "$", the most used dollar and the other dollars), and a long-press selection has
    **Set currency**. The header sums each currency apart and shows "≈ … in your main currency";
    each foreign row shows "≈ … at the <day> rate" or "= … from the screenshot (exact)". The
    conversions and the sums are Rust (`receipt_review_totals` with each row's rate or printed
    main amount); a foreign row is saved at its day's rate (the editor's lookup), and a row with
    no rate at all is not saved (`RateRequired`). A changed amount or currency, or a rate the owner
    typed in that Edit expense session (`DraftResult.rateTyped`), drops the screenshot's exact
    main amount and the amber doubt; a rate the editor fetched or found stored never does, so a
    note edit keeps it. The amount's tap target is 48 × 48 dp, laid out at the text's size
    so the row does not move.
  - **Measured**: the 23 receipts and the 40 redacted transfers read exactly as before on every
    scored metric, with 0 rows read in another currency on either set; two promotional
    whole-number amounts with a peso mark are new unchecked rows on the transfer set (7 → 9 unchecked in
    all). After gates G1, G1b and G1c (peso columns, yen cents, marks inside names, three
    decimals, header words, rules v2) both sets are still identical. Committed tests: the
    mockup's six samples, more layouts, and every gate probe in one table
    (`every_gate_probe_gives_what_rules_v2_say` in `crates/receipt/tests/currencies.rs`).
- **The time of entry** (decision 56): a row with a date but no printed time is saved at the
  moment the review is saved, in the device zone (to the minute), also after the row was opened
  in Edit expense (the time the editor showed is kept only when it was changed there); a time
  printed with the row's date still wins. Before 0.13.0 such rows were saved at 12:00 (`ScanConstants.DEFAULT_TIME`, now
  gone).
- **Money is integer minor units from the OCR text on** (no floats); every sum is checked; the
  crate follows the `store` no-panic and checked-arithmetic lints (it runs in the `.so`).
- **No English from Rust:** problems are codes (`Unreadable`, `NoRows`, `NoDate`,
  `RowsDifferFromTotal`, `SeveralReceipts`, `AmbiguousSigns`, `RowsAfterTotal`,
  `PossibleBalances`, `MoneyReceived`, `TransferFailed`, `NotCompleted`, `UnclearTransaction`), row flags and line reasons are enums, in the parse result (a line's
  `amount_minor` is signed as printed: a discount is negative), not errors; printed labels are passed through as
  printed. A save fails with the normal expense `ErrorCode`s. The one exception is a
  confirmation's row notes, the generic data words `Transfer`, `Payment` and `Fee` (decision 38),
  saved as the expense note like a printed name, followed by the payee as printed (decision 39).
- **Notes** (decisions 23, 26, 27): no store field; an optional "note for every row" goes first
  (prefilled with a detected store name), then the row's note; over 64 characters (one constant,
  `receipt::note::MAX_NOTE_CHARS`, which the store validates against too), Rust shortens only the
  row's part with "…" and flags the row. A row note edited by hand is kept as typed.
- **No schema change, no new expense fields** (decisions 7, 9): the rows are saved as normal
  expenses, all in one transaction through the normal create path (validation, conversion, sync
  capture): all or nothing (decision 6). No photo is kept (decision 2).
- **Tags from history** (decision 32): for each row, the tag set of the latest past expense whose
  note has a part with the same item tokens, else a similar one (half of the tokens shared), else
  the latest one from the same store; one pass over the tagged expenses with hash lookups. Since
  0.12.0 these rules are part of the one tag-suggestion core every entry path uses (ADR 0034):
  generic words never match past notes, a payee learns its tags, tag names match, and fee rows
  learn per payee.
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

- **The OCR on the phone (M1b)**: PaddleOCR PP-OCRv6 (detector, recognizer) and the
  PP-LCNet_x0_25 text line orientation model run on ONNX Runtime Android (`onnxruntime-android`
  1.32.0, CPU, 4 threads) in `:data`. The pre- and post-processing is Kotlin, written to this repo's
  rules after PaddleOCR's and RapidOCR's design (both Apache-2.0), with no OpenCV: the photo is
  warped through the crop corners (a homography) to at most 2,000 px on its long side, the detector
  runs at a short side of at least 960 px (`limit_type=min`, research-ocr.md §4) with ImageNet
  normalization on BGR planes, the DB boxes come from connected components, a convex hull and a
  minimum-area rectangle grown by the unclip distance, each line is warped out, turned when the
  classifier says 180° (above 0.9), and read with greedy CTC decoding; lines under a score of 0.5 or
  empty are dropped. The output is exactly `OcrPageInput` (text, score, four corners, image size).
  On the owner's 23 receipts this reader with the official model files matched M0 on every main
  metric (aggregates in `docs/facts.md` F-77). Everything runs in the app process off the main
  thread (`ScanSession` on the application scope), with progress; "Keep using the app" leaves the
  screen and a notification or a snackbar opens the review when it is ready.
- **Small, with tiny as a fallback**: `Automatic` reads with small, or with tiny when the phone
  reports itself as a low-RAM device or has under 3 GB of memory; Settings → Scanning offers
  Accurate (small) and Fast (tiny). Tiny is about 4× faster on the PC and cost two receipts with an
  edit on the owner's set (as in M0), so it is never the default on the target phone. The choice is
  device-only (`akon-money:scan-reader:v1` is in `sync::constants::DEVICE_ONLY_KEYS`, the list the
  sync schedule already uses, so it is never captured; no protocol change): a fast phone and a slow
  one each keep their own.
- **No third-party data flows**: the `onnxruntime-android` 1.32.0 AAR ships a Microsoft telemetry
  client. Its manifest adds a `ContentProvider` (`ai.onnxruntime.TelemetryInitializer`) that runs
  at every cold start, loads the 36–45 MB `libonnxruntime.so` on the main thread and builds
  `ai.onnxruntime.telemetry.HttpClient` (it reads `android_id`, the locale, the time zone, the
  device class, network cost and battery state); the native library holds the 1DS uploader and
  the endpoint `https://mobile.events.data.microsoft.com/OneCollector/1.0`. The app turns all of
  it off:
  1. `:data`'s manifest removes the provider (`tools:node="remove"`), so nothing of ORT runs at
     start and the library is loaded only when a scan or Test speed builds the reader
     (`AndroidScanImages` builds it lazily; `AndroidScanImagesTest` checks that nothing else does).
  2. Before the first `OrtEnvironment` exists, `OrtRuntime` sets `ORT_DISABLE_TELEMETRY=1`
     (`Os.setenv`), then calls `OrtEnvironment.setTelemetry(false)` (the C API's
     `DisableTelemetryEvents`); those are the only switches ORT 1.32 has (the Java
     `OrtEnvironment` has no other option, `OrtRuntimeTest` pins the order).
  3. A guard fails the build if the merged manifest of either variant names
     `ai.onnxruntime.TelemetryInitializer`, its authority or `ai.onnxruntime.telemetry`
     (`:app:checkDebugManifestPrivacy` and `:app:checkReleaseManifestPrivacy`, part of `verify`),
     and `NoThirdPartyTelemetryTest` checks that the installed manifest has no ORT provider.

  Checked on an x86_64 API 34 emulator with the emulator's `-tcpdump` capture, a debug build only:
  without the fix the provider ran at cold start (logcat `ORTTelemetry`), with it there is no ORT
  provider and no `libonnxruntime` mapping after a cold start; Test speed, background and a cold
  restart opened no connection to any Microsoft host in either capture. In 1.32.0 the AAR's Java
  client also calls a native method its library does not export (`isDeviceIdCollectionEnabled`),
  so its start fails today; the removal does not rely on that bug.
- **Bounded memory**: the photo is decoded once with a power-of-two sample to at most about 2,600 px
  and warped straight to the working image (at most 2,000 px on its long side, EXIF rotation and
  mirroring undone in the same step); the detector input keeps the short side at 960 px but its long
  side is capped at 4,000 px, so a very tall receipt is scaled down instead of growing the tensor,
  and the detector tensor is one direct buffer. The ONNX Runtime sessions (about 31 MB of native
  memory for the small models) are closed after every scan and every Test speed, failed or not, and
  opened again on the next read, so nothing of the reader stays in memory between scans. Any failure
  of the reader (an ORT error, a degenerate crop, out of memory) ends in the "Couldn't read the
  photo" screen with Try again.
- **The model files are not in the repository**: the Gradle task `downloadOcrModels` (`:data`)
  downloads each file from a pinned Hugging Face revision of the official PaddlePaddle exports,
  checks a pinned SHA-256 (the build fails on a mismatch, and a partial file is deleted), caches the
  file by digest under the Gradle user home (`caches/akon-ocr-models`, or `-Pakon.ocrModelCache`),
  writes the recognizer dictionaries from the pinned `inference.yml`, and adds the result to the
  assets as a generated source directory, so CI downloads once per cache and an offline build
  works from a filled cache. A model or revision change is a change of the pinned URL and digest in
  `apps/android/data/build.gradle.kts`. The notices (Apache-2.0 for the models, MIT for ONNX
  Runtime, and ORT's `ThirdPartyNotices.txt` for v1.32.0, which covers protobuf, abseil,
  flatbuffers, Eigen, onnx and the rest linked into the library) are on the About screen.
- **The photo is never kept** (decision 2): a camera photo is written to `cacheDir/scan` and
  deleted right after the reader is done with it (also on cancel, failure, retake, a second shutter
  press and leaving the crop). A photo left behind when Android ended the app mid-crop or mid-read
  is deleted at the next fresh start of the app, whatever its age (every capture an earlier run
  made); when Android instead restores the app's screens, captures under 15 minutes old are kept so
  a restored crop finds its photo, and older ones are deleted. A gallery photo is read through its content URI and never copied. The decoded image is held in memory only while it is read.
- **The review** (`:ui:feature:scan`) follows the approved v3 mockup: the rows and their checks,
  the "note for every row", the dates, the tags and the duplicate choices live in the view model's
  `SavedStateHandle` (process death keeps them, never the photo); the live sums and the
  reconciliation come from Rust (`receipt_review_totals`); editing a row is the existing Edit
  expense screen and adding one is the existing quick Add sheet, both in a draft mode (a
  `DraftTarget` in the route) that returns the row instead of saving; save is one
  `save_expense_drafts` call and Undo deletes exactly the saved expenses (`delete_expenses`).
- **R8 keeps ONNX Runtime, and a release guard checks it** (v0.9.1): the release build shrinks
  with R8, and the `onnxruntime-android` 1.32.0 AAR's own `proguard.txt` keeps only its telemetry
  classes. In v0.9.0 R8 renamed or removed the classes `libonnxruntime4j_jni.so` binds or finds by
  name (its native methods are `Java_ai_onnxruntime_<Class>_<method>`; it calls `FindClass` and
  `GetMethodID` on `OrtException`, `TensorInfo`, `OnnxTensor`, `OnnxValue`, `NodeInfo`,
  `SequenceInfo`, `MapInfo` and more, constructors included), so every read crashed in the
  release APK: Test speed, gallery and camera scans. The v0.9.0 dex has 17 of those classes
  renamed or removed, and `OnnxTensor` keeps only a `(JLm83;Ljava/nio/Buffer;)V` constructor
  where the JNI library asks for `(JJLai/onnxruntime/TensorInfo;)V`. The camera itself was not a
  second crash: on an emulator the published v0.9.0 APK opened the camera, took the photo and
  showed the crop screen, and the app died only when the reader started. Debug builds do not
  shrink, so the tests and the debug emulator check passed. The fix is `apps/android/data/consumer-rules.pro`
  (`-keep class ai.onnxruntime.** { *; }`, wired with `consumerProguardFiles` like `:core:ffi` does
  for JNA): the whole package with its members, because the JNI library also calls constructors
  and callback methods by name and signature and constructs classes no Kotlin code touches; the
  package is 84 small classes. Nothing else the scan feature added needs a keep: CameraX's
  AARs keep `Camera2Config$DefaultProvider` (loaded by name from the manifest's
  `MetadataHolderService` meta-data) and its quirk names themselves, and its JNI classes
  (`ImageProcessingUtil`) keep their names through the default `native` rule; the OCR pre and post
  processing is plain Kotlin with no reflection; the model catalog is read with
  `Json.parseToJsonElement` (no generated serializers); the scan's `Serializable` saved states are
  written and read by the same build; `enumValueOf` resolves at compile time.

  The guard: `scripts/check-apk-classes.sh APK` dexdumps the APK (`dexdump` from the newest
  `$ANDROID_HOME/build-tools`, which the `.#release` devshell has) and fails unless every line of
  two lists is there under its original name. A line is a class, a member by name (`class name`,
  a native method) or a member by name and descriptor (`class name descriptor`).
  `scripts/apk-required-onnxruntime.txt` is generated from the AAR by
  `scripts/onnxruntime-jni-names.sh` (its header has the regeneration command): the classes
  `libonnxruntime4j_jni.so` finds or binds native methods on, every native method the AAR's classes
  declare, and the constructors and callbacks it looks up with `GetMethodID` (for example
  `OnnxTensor <init> (JJLai/onnxruntime/TensorInfo;)V`). Checking members matters: v0.9.0's
  `OnnxTensor` kept its name but lost that constructor, and a narrower rule (`-keep class
  ai.onnxruntime.**` without `{ *; }`, or `-keepnames`) keeps the names but not the members. Run
  through R8 on the AAR's classes, the shipped rule leaves no ORT line missing, and `-keep class
  ai.onnxruntime.**` leaves 177 missing. `scripts/apk-required-classes.txt` is the hand list: ORT's
  Java classes on the same path (the run result, error codes, tensor helpers, `ValueInfo`), the JNA
  classes `libjnidispatch.so` finds plus UniFFI's `UniffiLib` and `RustBuffer`, and CameraX's
  provider and JNI class (60 classes and 186 members in all). `scripts/release-android.sh` runs it on
  the unsigned APK right after Gradle, before the APK reaches `dist/` or signing, so the CI release
  `build` job fails instead of uploading a crash. `scripts/tests/check-apk-classes.sh` pins the hand
  list line for line and the generated list by digest (and against a fresh run when the AAR is in
  the Gradle cache, so an ONNX Runtime upgrade without a regeneration fails), runs the guard against
  a stub `dexdump` (in CI) and, when present, against the published v0.9.0 APK, which must fail.
  A new library whose native code or manifest loads classes or members by name adds them to the
  hand list.
- **APK size**: ONNX Runtime adds `libonnxruntime.so` (36.3 MB for arm64, stored uncompressed and
  page-aligned by AGP's default, 13.7 MB if compressed) and the models add 38.4 MB of assets (32.7 MB
  compressed in the APK; small alone is 31.0 MB). The release APK grows by about 70 MB, about 64 MB
  without the tiny models. An ONNX Runtime minimal build with only the operators these models use
  would cut the library to a few MB but means building ORT from source in CI; not done in M1.

## Consequences

- Count-based reports (Impulse) count each item of a receipt; the owner accepts it (decision 9).
- The parser's in-sample numbers are an upper bound; the next 20–30 receipts are to be labeled
  as a held-out set, and the model question is revisited only then (decision 32). The local
  runner `cargo run -p receipt --example eval` prints the M0 metrics for any labeled set; no
  receipt data is in the repository and its tests use made-up receipts only.
- A confirmation that prints one more amount of its own (cashback, points, a second fee) is
  unclear: its rows stay unchecked for the owner, never the wrong money checked; a new layout
  gets a fixture first. References, destinations
  and bank names in the note are left for a later change (decision 38).
- New parse rules are text and geometry heuristics: a new layout can fail until a rule covers it.
  Every row stays editable in the review, and the reconciliation shows when the money does not
  add up (a passing check still does not prove every row right).
- The store crate depends on `crates/receipt` for the note tokens and the note limit, so the
  history matching, the duplicate check and the parser share one normalization and one limit.
- Jaccard ≥ ½ on item words misses a re-scan of a row whose note was edited at save time
  ("Chicken adobo" against "CHKN ADOBO"); that is the price of not flagging different items from
  one store. Revisit if a missed duplicate is reported.
- Amounts are read with exactly two printed decimals (`1,200.00`), as a whole number with a
  currency mark beside it (`¥1,200`, since 0.13.0), or with three decimals after the mark of a
  three-decimal currency (`KWD 1.250`). A whole number without a mark, or three decimals without
  such a mark, reads no amount: nothing wrong is saved. A promotional whole number with a mark
  (a "save ₱50" banner) is now an unchecked row.
- Marks are heuristics too: a code that is also an English word right next to a number
  ("TRY 15.00") reads as that currency, and a row the owner knows better is changed with one tap
  on its amount.
- The parse is bounded (2,000 lines of 256 characters, a step budget per match) but a maximal
  garbage page takes about 3.4 s in a release build on the PC (a real receipt: well under 0.1 s),
  so M1b runs it off the main thread.
- The on-device reader is about 70 MB of the APK (see above). A minimal ONNX Runtime build or a
  first-use download of the models (from the owner's server, checked by the same SHA-256) are the
  two ways to shrink it if that matters later.
- The models' revisions are pinned, so a new PaddleOCR release changes nothing until the pins
  change; the local eval runner checks a new pin against the labeled receipts before it ships.
