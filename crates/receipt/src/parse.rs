//! OCR page → rows to review (the M0 prototype `parser_a.py`, ported; research-ocr.md §5).
//!
//! 1. Rows: deskew and the local row slope ([`crate::rows`]).
//! 2. Per row: numeric-context repair and VAT flags, then the amounts (right-most last) and the
//!    label before each amount; a leading quantity token is not part of the name.
//! 3. Items: rows above the first subtotal or total whose right-most amount sits in the
//!    right-aligned amount column, that are not summary lines (the PH keyword table), header noise,
//!    an item count or a date-and-time line. A row that is only a quantity ("2 @ 95.50") takes
//!    its name from the text row above, or becomes the quantity detail of the item above.
//! 4. Summary: subtotal, service charge, added tax, the VAT breakdown, tenders, discounts (seen,
//!    never applied: decision 13) and the total candidates; cash − change picks the total.
//! 5. Rows: items, then a service row and a tax row when printed; the VAT row is left out when
//!    it is already inside the prices (decision 30). No items = one row with the total (a slip).
//! 6. Dates: the purchase date (a date on a line with a time first); in a list with one date per
//!    row (a card purchases list, a logbook), each row's own date.

use chrono::{NaiveDate, NaiveTime};

use crate::currency::{Mark, RowCurrency};
use crate::dates;
use crate::input::{clean, OcrPage};
use crate::keywords::{classify, keyword_led, norm, Role, TOTAL_PRIORITY, VAT_AMOUNT_KEYWORDS, VAT_BASE_KEYWORDS};
use crate::money::{rescale, scan_chars, PRINTED_DECIMALS};
use crate::note::{collapse, quantity_part, row_note};
use crate::pattern::{chars, slice};
use crate::rows::{group, median, Row as VisualRow};
use crate::rules::{
    has_long_word, has_word, is_header_noise, is_item_count, is_quantity_only, looks_like_date_and_time,
    quantity_detail, repair_segment, strip_vat_flags, without_leading_number,
};

/// The amount column is the right edge that three quarters of the amounts reach.
const COLUMN_QUANTILE_NUMERATOR: usize = 3;
const COLUMN_QUANTILE_DENOMINATOR: usize = 4;
/// An item's amount may end this share of the page's text width left of the amount column.
const COLUMN_TOLERANCE_SHARE: f64 = 0.12;
/// A quantity-only row looks this many rows up for its name.
const NAME_LOOKBACK_ROWS: usize = 2;
/// Below this median recognition score the photo is too blurry to trust.
pub(crate) const MIN_MEDIAN_SCORE: f64 = 0.5;
/// A list needs this many rows with their own dates before each row keeps its own.
const MIN_DATED_ROWS: usize = 2;
/// A list without a printed total whose negative amounts outnumber the positive ones, with at
/// least this many, shows purchases as debits (and its positive amounts are credits).
const MIN_DEBIT_ROWS: usize = 2;
const MINUS_SIGNS: &[char] = &['\u{2212}', '\u{2013}'];
const CREDIT_WORDS: &[&str] =
    &["PAYMENT", "PAYMENTS", "CREDIT", "CREDITS", "REFUND", "REFUNDS", "REVERSAL", "CASHBACK", "DEPOSIT", "THANK"];
const THANKS_WORD: &str = "THANK";
const DEBIT_COLUMN_WORDS: &[&str] = &["DEBIT", "DEBITS", "WITHDRAWAL", "WITHDRAWALS", "CHARGES"];
const CREDIT_COLUMN_WORDS: &[&str] = &["CREDIT", "CREDITS", "DEPOSIT", "DEPOSITS", "PAYMENTS"];
const BALANCE_COLUMN_WORDS: &[&str] = &["BALANCE", "RUNNINGBALANCE", "AVAILABLEBALANCE", "ENDINGBALANCE"];
const AMOUNT_COLUMN_WORDS: &[&str] = &["AMOUNT", "AMT"];
/// The keyword a demoted statement summary line carries.
const STATEMENT_SUMMARY: &str = "STATEMENTSUMMARY";
/// A running balance needs this many matching steps before its column is dropped.
const MIN_BALANCE_STEPS: usize = 2;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Column {
    Debit,
    Credit,
    Balance,
    Amount,
}
const MILLI: u64 = 1_000;
const MILLI_DIGITS: usize = 3;
/// Signs a removed mark leaves at the end of a label (`Refund -USD 12.00`, `Refund (USD 12.00)`).
const STRAY_SIGNS: &[char] = &['-', '(', ' '];
/// Characters a label loses at both ends.
pub(crate) const LABEL_TRIM: &[char] = &[' ', '|', ':'];
/// Store-name candidates have at most this many digits (addresses, phone numbers and TINs more).
const MAX_STORE_DIGITS: usize = 2;
const NOT_STORE_WORDS: &[&str] = &[
    "OPERATED BY",
    "OFFICIAL RECEIPT",
    "SALES INVOICE",
    "RECEIPT",
    "INVOICE",
    "WELCOME",
    "THANK",
    "TRANSACTION",
    "HISTORY",
    "STATEMENT",
];
const PAYMENT_FALLBACKS: &[&str] = &["CREDITCARD", "CREDIT", "CARDAMT", "QRPH", "GCASH", "AMOUNT"];
const CASH_KEYWORDS: &[&str] = &["CASH", "PAYMENTRECEIVED", "PAIDAMOUNT", "AMOUNTTENDERED"];
const CHANGE_KEYWORDS: &[&str] = &["CHANGE", "CHANGEDUE", "CHANGEAMOUNT", "CHNGE"];
const CURRENCY_MARKS: &[&str] = &["PHP", "₱"];

/// What the caller knows: today's date in the device zone, the main currency (its exponent and
/// symbol read an unmarked amount), and the user's most used dollar (a bare `$`, decision 53).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Options {
    pub today: NaiveDate,
    pub exponent: u32,
    pub symbol: String,
    /// The main currency's code.
    pub currency: String,
    /// The dollar the user saves most ([`crate::currency::DOLLARS`]).
    pub dollar: String,
    /// The store's rates to the main currency for the currencies and days the page needs
    /// ([`Parse::rate_needs`]): a pair's unmarked side is its main amount only when the implied
    /// rate is within [`crate::currency::PAIR_RATE_TOLERANCE_PERCENT`] of one of these.
    pub day_rates: Vec<DayRate>,
}

/// A stored rate from a currency to the main currency on a day.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DayRate {
    pub code: String,
    pub date: NaiveDate,
    pub rate: String,
}

/// A currency and day whose rate would decide a pair (rule 2 of decision 53's evidence model).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RateNeed {
    pub code: String,
    pub date: NaiveDate,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RowKind {
    Item,
    Tax,
    Service,
}

/// A printed quantity and unit price.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Quantity {
    /// Thousandths: 2 = 2,000, 0.534 kg = 534.
    pub milli: u64,
    pub unit_minor: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Row {
    pub kind: RowKind,
    /// The text as printed (an item's name, or the tax or service label).
    pub name: String,
    /// The row's own note: the name and the quantity part ("CHKN ADOBO · 2 × ₱195").
    pub note: String,
    pub amount_minor: i64,
    /// The printed amount this row was read from: `amount_minor`, except a confirmation's amount
    /// read from a printed total that includes the fee (amount = printed − fee, ADR 0032).
    pub printed_minor: i64,
    pub quantity: Option<Quantity>,
    /// Whether quantity × unit price is the amount (to the minor unit); `None` without a quantity.
    pub quantity_matches: Option<bool>,
    /// The row's date as printed, or the purchase date; `None` when the photo has none.
    pub date: Option<NaiveDate>,
    /// Whether the row is saved by default: a confident row is; a flagged row never is
    /// (decision 33: kept unchecked for the owner to decide).
    pub included: bool,
    /// OCR letters in the amount were read as digits (`1O5.OO`).
    pub repaired: bool,
    /// Why the parser is unsure about the row; empty for a confident row.
    pub flags: Vec<RowFlag>,
    /// The currency of `amount_minor` (decision 53): its own mark, the page's, or the main one.
    pub currency: RowCurrency,
    /// The same purchase printed in the main currency beside it ("USD 15.49 · PHP 899.00"): the
    /// row's exact main amount, in the main currency's minor units.
    pub main_minor: Option<i64>,
    pub(crate) mark: Option<Mark>,
    /// The foreign mark of a rejected pair on the same row: the amount is in that currency, as a
    /// guess (decision 53, rule 2).
    pub(crate) inherited: Option<Mark>,
    /// A pair on its row had no rate to check it: the foreign amount stands as a guess (L10).
    pub(crate) unrated: bool,
    /// The printed amount had more decimals than the scan's minor units hold.
    pub(crate) inexact: bool,
}

impl Row {
    pub fn has(&self, flag: RowFlag) -> bool {
        self.flags.contains(&flag)
    }
}

/// Why a row is kept unchecked (decision 33's bucket c). Every flagged row starts unchecked.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RowFlag {
    /// The printed price is above the printed total (kept as printed: decision 13).
    AboveTotal,
    /// The amount may be a running balance: the page's last amounts follow balance arithmetic,
    /// but no BALANCE header says so.
    MaybeBalance,
    /// The row may be a payment or a credit: a credit word without a mark, or an unmarked amount
    /// of the other sign.
    MaybeCredit,
    /// The amount may be a summary total (an amount due above undated rows).
    MaybeSummary,
    /// The amount repeats a row or a total printed elsewhere on the page.
    MaybeDuplicateLine,
    /// An amount no rule placed (outside the amount column, after the total, beside the row's
    /// own amount, a header line): kept so nothing is lost.
    UnparsedLine,
    /// The VAT already inside the prices (decision 30: "Include anyway").
    VatInside,
    /// A transaction confirmation of money received, not spent (never saved by default).
    MoneyReceived,
    /// A transaction confirmation of a transfer or payment that failed: nothing was sent.
    TransferFailed,
    /// A screen before sending (review, confirm, a form with the amount typed): nothing was sent yet.
    NotCompleted,
    /// The amount has more decimals than its currency holds (`¥800.50` on a page in yen, `KWD 0.375`
    /// read in a two-decimal main currency): check the amount and the currency (decision 53).
    FractionNotHeld,
}

/// Where the total came from.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TotalSource {
    /// A printed total line.
    Printed,
    /// A printed total line that cash − change confirms.
    CashMinusChange,
    /// Subtotal + service + tax (no total line).
    Subtotal,
    /// A card or e-wallet payment line (no total line).
    Payment,
    /// The rows' sum (nothing printed).
    RowsSum,
    /// The amount printed most often (nothing else).
    MostFrequent,
}

impl TotalSource {
    /// Whether a total line was printed, so the review shows the reconciliation (decision 13).
    pub fn printed(self) -> bool {
        matches!(self, Self::Printed | Self::CashMinusChange)
    }
}

/// VAT already inside the prices or added on top (decision 30).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VatStatus {
    /// No VAT amount printed: no VAT row.
    NotPrinted,
    /// Inside the prices: the VAT row is shown left out.
    Inside,
    /// Added on top of the items: the VAT row is a normal tax row.
    Added,
    /// Not sure: the VAT row is included and can be unchecked.
    Unsure,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Discount {
    pub label: String,
    pub amount_minor: i64,
}

/// Information codes for the review; never English.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Problem {
    /// No text, or the median recognition score is too low ("Too blurry to read").
    Unreadable,
    /// No row could be made ("No expenses found").
    NoRows,
    /// No date anywhere: rows default to today, marked "no date found".
    NoDate,
    /// The rows do not add up to the printed total (information only: decision 13).
    RowsDifferFromTotal,
    /// The photo seems to hold more than one receipt (several totals): check every row.
    SeveralReceipts,
    /// A list mixes signs and amounts of one sign were kept unchecked as possible credits (no
    /// `+`, `CR`, credit word or credit column): check them.
    AmbiguousSigns,
    /// Rows continue after a total line (a list with daily or section totals): every row is kept;
    /// check the total.
    RowsAfterTotal,
    /// Some amounts may be running balances (kept unchecked): check them.
    PossibleBalances,
    /// A transaction confirmation of money received: its rows are kept unchecked.
    MoneyReceived,
    /// A transaction confirmation of a failed transfer or payment: its rows are kept unchecked.
    TransferFailed,
    /// A screen before sending: its rows are kept unchecked.
    NotCompleted,
    /// One transfer or payment whose amounts do not fit together (an extra fee, cashback,
    /// points): every row is kept unchecked.
    UnclearTransaction,
}

/// Why a money token on the page is not an expense row (decision 33's bucket b).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LineReason {
    Total,
    Subtotal,
    VatBreakdown,
    /// Cash, change, card or e-wallet tender.
    Tender,
    /// Marked as a credit or payment on the page: `+`, `CR`, a credit column, "thank you".
    Credit,
    ItemCount,
    /// A discount line (ignored: decision 13).
    Discount,
    /// A balance, limit or amount due named by a header word (BALANCE, LIMIT, DUE).
    Balance,
    /// The unit price of a quantity row ("2 @ 95.50").
    UnitPrice,
    /// A leading quantity printed like an amount ("1.00 CHICKEN 95.00").
    Quantity,
    /// Loyalty points.
    Points,
    /// A rounding adjustment.
    Rounding,
    /// An amount of zero (never an expense).
    Zero,
    /// A transaction confirmation prints its amount again (a headline, a notification, a total
    /// equal to the amount): counted once, as the amount's row.
    Repeated,
    /// A fee printed with "FREE" (or waived): nothing is charged.
    Waived,
    /// A number in the phone's status bar at the top of a screenshot (a network speed).
    StatusBar,
    /// The same purchase in the main currency, printed beside its foreign amount: that row's
    /// exact main amount (decision 53).
    Converted,
}

/// What a single-transaction confirmation records (decisions 34 and 38): sent money, or a
/// purchase from a merchant.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConfirmationKind {
    /// Money sent to a person or an account; the row note is [`TRANSFER_NOTE`].
    Transfer,
    /// A purchase or a QR payment to a merchant; the row note is [`PAYMENT_NOTE`].
    Payment,
}

/// Whether the confirmed money left the account.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConfirmationStatus {
    Spent,
    /// Money received ("Received", "Cash in", "Refund"): not an expense.
    Received,
    /// A failed transfer or payment: not an expense.
    Failed,
    /// A screen before sending (no success word, no reference): not an expense yet.
    NotCompleted,
}

/// A bank or e-wallet confirmation of one transaction: a "label → value" page with one amount,
/// an optional fee and an optional total, never an item list.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Confirmation {
    pub kind: ConfirmationKind,
    pub status: ConfirmationStatus,
    pub amount_minor: i64,
    /// The fee above zero (its own row); `None` when none is printed, it is zero or "FREE".
    pub fee_minor: Option<i64>,
    /// The printed total (information only: amount + fee).
    pub total_minor: Option<i64>,
}

/// The note of a confirmation's amount row for sent money (decisions 38 and 39): a generic word,
/// then the payee as printed when one is found; never a reference, an account or a bank.
pub const TRANSFER_NOTE: &str = "Transfer";
/// The note of a confirmation's amount row for a purchase from a merchant (decisions 38 and 39),
/// then the merchant or biller as printed.
pub const PAYMENT_NOTE: &str = "Payment";
/// The note of a confirmation's fee row (decision 38: no bank name from the printed label), then
/// the payee as printed (decision 39: "Fee · <payee>").
pub const FEE_NOTE: &str = "Fee";

/// A recognized non-expense money token, with its printed label.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Line {
    pub label: String,
    /// In the page's currency ([`Parse::currency`]), signed as printed.
    pub amount_minor: i64,
    pub reason: LineReason,
    /// The token as read, in the main currency's minor units (decision 33's accounting): the
    /// amount before a page in another exponent rescales it.
    pub printed_minor: i64,
    /// The currency mark printed next to it (a total's or a unit price's mark is evidence,
    /// decision 53).
    pub(crate) mark: Option<Mark>,
}

impl Line {
    pub(crate) fn new(label: String, amount_minor: i64, reason: LineReason) -> Self {
        Self { label, amount_minor, reason, printed_minor: amount_minor, mark: None }
    }

    pub(crate) fn marked(label: String, amount_minor: i64, reason: LineReason, mark: Option<Mark>) -> Self {
        Self { mark, ..Self::new(label, amount_minor, reason) }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Reconciliation {
    /// The included rows' sum in the page's currency (rows in another currency are never added
    /// in); `None` if it does not fit (checked arithmetic).
    pub rows_sum_minor: Option<i64>,
    pub total_minor: Option<i64>,
    pub total_source: Option<TotalSource>,
    pub cash_minus_change_minor: Option<i64>,
    /// A total line was printed and the included rows add up to it.
    pub rows_match_total: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Parse {
    pub rows: Vec<Row>,
    /// The purchase date, or the one date every row shares in a list.
    pub date: Option<NaiveDate>,
    pub time: Option<NaiveTime>,
    /// A store name from the header, to prefill the "note for every row" (decision 23).
    pub store_name: Option<String>,
    pub subtotal_minor: Option<i64>,
    /// The printed service charge (its row is in `rows`).
    pub service_minor: Option<i64>,
    /// The printed added tax, VAT not included (its row is in `rows`).
    pub tax_minor: Option<i64>,
    pub vat_minor: Option<i64>,
    pub vat: VatStatus,
    pub reconciliation: Reconciliation,
    /// Discount lines seen and ignored (decision 13).
    pub discounts: Vec<Discount>,
    /// No item lines: the one row is the total (a card-terminal slip).
    pub slip: bool,
    pub problems: Vec<Problem>,
    /// Every money token that is not a row, with its reason ("Not used" in the review).
    pub lines: Vec<Line>,
    /// The page is a single-transaction confirmation (a transfer or payment screenshot), not a
    /// receipt or a list.
    pub confirmation: Option<Confirmation>,
    /// A confirmation's payee or biller as printed (decision 39): never an account number, a
    /// reference number or a bank name; `None` when none is found or the page is not one.
    pub payee: Option<String>,
    /// The page's currency (decision 53): the one it names, the one every marked amount uses, or
    /// the main one. Totals, subtotals, charges and lines are in it.
    pub currency: String,
    /// The currencies and days whose stored rate would decide a pair on this page: the caller
    /// parses again with them in [`Options::day_rates`].
    pub rate_needs: Vec<RateNeed>,
}

/// The signed value of every money token on the page, in the order of the OCR lines: the same
/// tokenization the parser reads (numeric-context repair and VAT flags per box), counted
/// independently of rows. Decision 33's invariant: each of them is exactly one row or one line.
pub fn money_tokens(page: &OcrPage, exponent: u32) -> Vec<i64> {
    clean(page)
        .iter()
        .flat_map(|line| {
            let (text, _) = repair_segment(&line.text);
            scan_chars(&chars(&strip_vat_flags(&text)), exponent).into_iter().map(|token| token.minor)
        })
        .collect()
}

pub(crate) struct Amount {
    pub(crate) minor: i64,
    right_x: f64,
    center_x: f64,
    credit: bool,
    /// The currency mark printed right next to it.
    pub(crate) mark: Option<Mark>,
    /// Its main-currency amount printed beside it (decision 53).
    pub(crate) main_minor: Option<i64>,
    /// A rejected pair's foreign mark on the same row.
    pub(crate) inherited: Option<Mark>,
    /// A pair on its row had no rate to check it: this foreign amount stands, as a guess.
    pub(crate) unrated: bool,
    pub(crate) inexact: bool,
}

pub(crate) struct Info {
    pub(crate) text: String,
    label: String,
    pub(crate) amounts: Vec<Amount>,
    pub(crate) pairs: Vec<(String, i64)>,
    pub(crate) repaired: bool,
    maybe_balance: bool,
    /// A pair on this row gave an exact main amount: main-currency evidence (decision 53).
    pub(crate) paired: bool,
    /// Tokens taken out of `amounts` before any rule runs, with why: a leading quantity printed
    /// like an amount, a balance column under its header. They become lines.
    pub(crate) set_aside: Vec<(String, i64, LineReason)>,
}

impl Info {
    fn last(&self) -> Option<&Amount> {
        self.amounts.last()
    }

    fn last_index(&self) -> Option<usize> {
        self.amounts.len().checked_sub(1)
    }

    /// The amount printed before the last one.
    fn before_last(&self) -> Option<i64> {
        self.amounts.len().checked_sub(2).and_then(|index| self.amounts.get(index)).map(|amount| amount.minor)
    }

    pub(crate) fn label_of(&self, index: usize) -> String {
        match self.pairs.get(index) {
            Some((label, _)) if !label.is_empty() => collapse(label),
            _ => collapse(&self.label),
        }
    }
}

/// Where a money token went (decision 33): a row, or a recognized line with its reason.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Use {
    Row,
    Line(LineReason),
}

/// One slot per money token of every row. A token is taken once; whatever no rule takes becomes
/// an unchecked flagged row at the end, so nothing is dropped.
struct Ledger {
    uses: Vec<Vec<Option<Use>>>,
}

type Token = (usize, usize);

impl Ledger {
    fn new(infos: &[Info]) -> Self {
        Self { uses: infos.iter().map(|info| vec![None; info.amounts.len()]).collect() }
    }

    fn is_free(&self, (row, index): Token) -> bool {
        self.uses.get(row).and_then(|uses| uses.get(index)).is_some_and(Option::is_none)
    }

    /// Takes a free token; false if it is already taken or does not exist.
    fn take(&mut self, token: Token, used: Use) -> bool {
        let (row, index) = token;
        match self.uses.get_mut(row).and_then(|uses| uses.get_mut(index)) {
            Some(slot @ None) => {
                *slot = Some(used);
                true
            }
            _ => false,
        }
    }

    /// Gives a token a new use (a slip row taking its total line).
    fn retake(&mut self, (row, index): Token, used: Use) {
        if let Some(slot) = self.uses.get_mut(row).and_then(|uses| uses.get_mut(index)) {
            *slot = Some(used);
        }
    }

    fn is_row(&self, (row, index): Token) -> bool {
        matches!(self.uses.get(row).and_then(|uses| uses.get(index)).copied().flatten(), Some(Use::Row))
    }

    fn line_reason(&self, (row, index): Token) -> Option<LineReason> {
        match self.uses.get(row).and_then(|uses| uses.get(index)).copied().flatten() {
            Some(Use::Line(reason)) => Some(reason),
            _ => None,
        }
    }
}

struct Item {
    name: String,
    amount: i64,
    row: usize,
    token: Token,
    detail: Option<String>,
    quantity: Option<Quantity>,
    repaired: bool,
    flags: Vec<RowFlag>,
    /// A word made it unsure (a credit word, or a keyword with other words after it): the flag is
    /// cleared when the rows add up to the printed total only with it.
    word_flag: bool,
    /// The mark of its unit price (`3 @ USD 4.99  14.97`): a quantity's amount is in its unit's
    /// currency.
    unit_mark: Option<Mark>,
}

impl Item {
    fn flagged(&self, flag: RowFlag) -> bool {
        self.flags.contains(&flag)
    }

    fn checked(&self) -> bool {
        self.flags.is_empty()
    }
}

#[derive(Default)]
struct Summary {
    subtotal: Option<(i64, Token)>,
    service: Option<(String, i64, Token)>,
    tax: Option<(String, i64, Token)>,
    vat: Vec<(&'static str, String, i64)>,
    vat_amount: Option<(String, i64, Token)>,
    tender: Vec<(&'static str, i64, Token)>,
    totals: Vec<(usize, Token, i64)>,
    /// Total lines printed with a negative amount (a debit list's total), as magnitudes.
    negative_totals: Vec<i64>,
}

fn trim_label(text: &str) -> String {
    text.trim_matches(LABEL_TRIM).to_string()
}

fn plus_sign_before(text: &[char], start: usize) -> bool {
    text.get(..start).unwrap_or_default().iter().rev().find(|ch| !ch.is_whitespace()) == Some(&'+')
}

/// A "CR" (credit) mark right after an amount (`5,000.00 CR`, `5,000.00CR`).
fn credit_mark_after(text: &[char], end: usize) -> bool {
    let rest: String = text.get(end..).unwrap_or_default().iter().collect();
    let rest = rest.trim_start();
    rest.get(..2).is_some_and(|mark| mark.eq_ignore_ascii_case("CR"))
        && !rest.chars().nth(2).is_some_and(|next| next.is_ascii_alphabetic())
}

/// A minus sign the money pattern leaves outside the token: `−` (U+2212) or `–` (en dash) right
/// before it, or `-` right before a currency mark (`-₱1,234.50`, a debit in a purchases list).
fn minus_before(text: &[char], start: usize) -> bool {
    let Some(before) = start.checked_sub(1).and_then(|index| text.get(index)) else { return false };
    MINUS_SIGNS.contains(before)
        || (*before == '-' && text.get(start).is_some_and(|first| *first == '₱' || *first == 'P'))
}

/// "THANK YOU" (a payment received): a credit even on a page with a printed total.
fn is_thanks(label: &str) -> bool {
    label.split(|ch: char| !ch.is_alphanumeric()).any(|word| word.eq_ignore_ascii_case(THANKS_WORD))
}

/// Whether the negative amounts are the purchases (a card list or logbook that shows debits),
/// so the unmarked positive ones may be credits (kept unchecked, `maybe_credit`). Otherwise, on a
/// page without a printed total, unmarked negative amounts are kept unchecked the same way; a
/// receipt's negative lines (with a printed total) are discounts or voids and are ignored:
/// - no positive amount and at least two negative ones (or one, when no total is printed or the
///   printed total is its amount);
/// - or both signs, and the printed total (positive or negative) is the negative amounts' sum;
/// - or both signs, no printed total, at least two negative ones and more negative than positive.
///
/// A receipt's unlabeled negative lines (voids, discounts) never replace its items: its total is
/// not their sum.
fn debits_are_purchases(summary: &Summary, positives: usize, debits: &[Item]) -> bool {
    if debits.is_empty() {
        return false;
    }
    let printed: Vec<i64> =
        summary.totals.iter().map(|(_, _, minor)| *minor).chain(summary.negative_totals.iter().copied()).collect();
    let total_is_their_sum =
        checked_sum(debits.iter().map(|item| item.amount)).is_some_and(|sum| printed.contains(&sum));
    if positives == 0 {
        return debits.len() >= MIN_DEBIT_ROWS || printed.is_empty() || total_is_their_sum;
    }
    total_is_their_sum || (printed.is_empty() && debits.len() >= MIN_DEBIT_ROWS && debits.len() > positives)
}

/// Words that make a list row a payment or a credit, never an expense (decisions 20, 22).
fn is_credit_label(label: &str) -> bool {
    label
        .split(|ch: char| !ch.is_alphanumeric())
        .any(|word| CREDIT_WORDS.iter().any(|credit| credit.eq_ignore_ascii_case(word)))
}

/// The mark inside a token's own span (the money pattern takes a leading `₱` or `PHP`).
fn inner_mark(text: &[char], start: usize, end: usize) -> Option<Mark> {
    let inside = text.get(start..end).unwrap_or_default();
    let digits = inside.iter().position(|ch| ch.is_ascii_digit() || *ch == '-' || *ch == '(').unwrap_or(0);
    crate::currency::before(inside.get(..digits).unwrap_or_default()).map(|(mark, _)| mark)
}

/// The label text without a mark at its end; the mark, if any.
fn strip_before(label: &str) -> (String, Option<Mark>) {
    let text = chars(label);
    match crate::currency::before(&text) {
        Some((mark, len)) => {
            let kept = slice(&text, 0, text.len().saturating_sub(len));
            (kept.trim_end_matches(STRAY_SIGNS).to_string(), Some(mark))
        }
        None => (label.to_string(), None),
    }
}

/// One purchase printed in two currencies on one row ("USD 15.49 · PHP 899.00", decision 53):
/// the main-currency amount becomes the foreign amount's exact main amount and a
/// [`LineReason::Converted`] line; the foreign amount keeps the name and takes the main amount's
/// place in the amount column. An unmarked amount right of an amount with a named foreign
/// currency is that main-currency side (a card statement's peso column), never a foreign amount,
/// unless it is a multiple of it (a quantity row).
fn pair_converted(
    amounts: &mut Vec<Amount>,
    pairs: &mut Vec<(String, i64)>,
    set_aside: &mut Vec<(String, i64, LineReason)>,
    main: &str,
) -> bool {
    let is_main = |amount: &Amount| amount.mark.and_then(|mark| mark.code(false)) == Some(main);
    let is_foreign = |amount: &Amount| amount.mark.is_some_and(|mark| mark.code(false) != Some(main));
    let found = (1..amounts.len()).find_map(|second| {
        let first = second.checked_sub(1)?;
        let (one, two) = (amounts.get(first)?, amounts.get(second)?);
        let positive = one.minor > 0 && two.minor > 0 && !one.credit && !two.credit;
        match (is_foreign(one) && is_main(two), is_main(one) && is_foreign(two)) {
            (true, _) if positive => Some((first, second)),
            (_, true) if positive => Some((second, first)),
            _ => None,
        }
    });
    let Some((foreign, main_at)) = found else { return false };
    merge_pair(amounts, pairs, set_aside, (foreign, main_at), true);
    true
}

/// Makes the amount at `main_at` a [`LineReason::Converted`] line ("Same amount in your main
/// currency") and the foreign amount takes its place in the amount column. With `exact` it is the
/// foreign amount's exact main amount; without, the pair had no rate to check it (decision 53,
/// L10): the foreign amount stands, unsure, and the main amount is only offered as Not used.
fn merge_pair(
    amounts: &mut Vec<Amount>,
    pairs: &mut Vec<(String, i64)>,
    set_aside: &mut Vec<(String, i64, LineReason)>,
    (foreign, main_at): (usize, usize),
    exact: bool,
) {
    let (Some(main_amount), Some(main_pair)) = (amounts.get(main_at), pairs.get(main_at)) else { return };
    let (main_minor, main_right, main_center) = (main_amount.minor, main_amount.right_x, main_amount.center_x);
    let main_label = main_pair.0.clone();
    if let Some(amount) = amounts.get_mut(foreign) {
        if exact {
            amount.main_minor = Some(main_minor);
        } else {
            amount.unrated = true;
        }
        if main_right > amount.right_x {
            amount.right_x = main_right;
            amount.center_x = main_center;
        }
    }
    let mut label = String::new();
    if let Some(pair) = pairs.get_mut(foreign) {
        if !has_word(&pair.0) && has_word(&main_label) {
            pair.0 = main_label;
        }
        label = collapse(&pair.0);
    }
    amounts.remove(main_at);
    pairs.remove(main_at);
    set_aside.push((label, main_minor, LineReason::Converted));
}

/// Rule 2 of decision 53 (rules v2): an unmarked amount right of the one amount with a named
/// foreign currency on its row, not a multiple of it (a quantity), not equal to a foreign-marked
/// amount elsewhere (a total) nor to their sum, is a pair candidate. With the store's rate for
/// that currency on the row's day within [`crate::currency::PAIR_RATE_TOLERANCE_PERCENT`] it is
/// the purchase's main amount (accepted: one foreign row with an exact main amount); with a rate
/// that disagrees, the unmarked amount is the row in that foreign currency, as a guess
/// (rejected); without any rate, the printed foreign amount is the row, as a guess, and the
/// unmarked one a Not used line. Returns the currencies and days the candidates need.
fn pair_unmarked(infos: &mut [Info], rows: &[VisualRow], options: &Options) -> Vec<RateNeed> {
    let main = options.currency.as_str();
    let named = |amount: &Amount| amount.mark.and_then(|mark| mark.code(false)).filter(|code| *code != main);
    let foreign: Vec<i64> = infos
        .iter()
        .flat_map(|info| info.amounts.iter())
        .filter(|amount| named(amount).is_some())
        .map(|amount| amount.minor)
        .collect();
    let foreign_sum = checked_sum(foreign.iter().copied());
    let purchase = purchase_date(rows, options.today).map(|(date, _)| date);
    let mut needs: Vec<RateNeed> = Vec::new();
    for (index, info) in infos.iter_mut().enumerate() {
        if info.amounts.iter().filter(|amount| named(amount).is_some()).count() != 1 {
            continue;
        }
        let found = (1..info.amounts.len()).find(|second| {
            let Some(first) = second.checked_sub(1) else { return false };
            let (Some(one), Some(two)) = (info.amounts.get(first), info.amounts.get(*second)) else { return false };
            let positive = one.minor > 0 && two.minor > 0 && !one.credit && !two.credit;
            let quantity = two.minor.checked_rem(one.minor) == Some(0);
            let a_total = foreign.contains(&two.minor) || foreign_sum == Some(two.minor);
            positive && named(one).is_some() && two.mark.is_none() && !quantity && !a_total
        });
        let Some(second) = found else { continue };
        let first = second.saturating_sub(1);
        let (Some(one), Some(two)) = (info.amounts.get(first), info.amounts.get(second)) else { continue };
        let Some(code) = named(one) else { continue };
        let date =
            rows.get(index).and_then(|row| own_date(&row.text(), options.today)).or(purchase).unwrap_or(options.today);
        let need = RateNeed { code: code.to_string(), date };
        let rate = options.day_rates.iter().find(|day| day.code == need.code && day.date == need.date);
        let accepted = rate.map(|day| {
            let exponent = crate::currency::lookup(code).map_or(options.exponent, |known| known.exponent);
            crate::settle::rescale_between(one.minor, options.exponent, exponent).is_some_and(|amount| {
                crate::currency::within_percent(
                    amount,
                    exponent,
                    two.minor,
                    options.exponent,
                    &day.rate,
                    crate::currency::PAIR_RATE_TOLERANCE_PERCENT,
                )
            })
        });
        let foreign_mark = one.mark;
        if !needs.contains(&need) {
            needs.push(need);
        }
        match accepted {
            Some(true) => {
                merge_pair(&mut info.amounts, &mut info.pairs, &mut info.set_aside, (first, second), true);
                info.paired = true;
            }
            Some(false) => {
                if let Some(amount) = info.amounts.get_mut(second) {
                    amount.inherited = foreign_mark;
                }
            }
            None => merge_pair(&mut info.amounts, &mut info.pairs, &mut info.set_aside, (first, second), false),
        }
    }
    needs
}

/// The same pairing across two rows: a foreign amount, and right below it a main-currency amount
/// with its mark and no words (a card statement's "USD 15.49" over "PHP 899.00").
fn pair_converted_rows(infos: &mut [Info], main: &str) {
    for below in 1..infos.len() {
        let Some(above) = below.checked_sub(1) else { continue };
        let lone_main = infos.get(below).is_some_and(|info| {
            info.amounts.len() == 1
                && !has_word(&info.label)
                && info.amounts.first().is_some_and(|amount| {
                    amount.minor > 0 && !amount.credit && amount.mark.and_then(|mark| mark.code(false)) == Some(main)
                })
        });
        let foreign_above = infos.get(above).and_then(Info::last).is_some_and(|amount| {
            amount.minor > 0
                && !amount.credit
                && amount.main_minor.is_none()
                && amount.mark.is_some_and(|mark| mark.code(false) != Some(main))
        });
        if !(lone_main && foreign_above) {
            continue;
        }
        let Some(main_minor) = infos.get(below).and_then(|info| info.amounts.first()).map(|amount| amount.minor) else {
            continue;
        };
        let mut label = String::new();
        if let Some(info) = infos.get_mut(above) {
            label = info.last_index().map(|index| info.label_of(index)).unwrap_or_default();
            if let Some(amount) = info.amounts.last_mut() {
                amount.main_minor = Some(main_minor);
            }
            info.paired = true;
        }
        if let Some(info) = infos.get_mut(below) {
            info.amounts.clear();
            info.pairs.clear();
            info.set_aside.push((label, main_minor, LineReason::Converted));
        }
    }
}

fn row_info(row: &VisualRow, exponent: u32, main: &str) -> Info {
    let mut repaired = false;
    let parts: Vec<(String, f64, f64)> = row
        .segs
        .iter()
        .map(|seg| {
            let (text, changed) = repair_segment(&seg.text);
            repaired |= changed;
            (strip_vat_flags(&text), seg.x1, seg.cx)
        })
        .collect();
    let text = parts.iter().map(|(part, _, _)| part.as_str()).collect::<Vec<_>>().join(" ");
    let mut amounts = Vec::new();
    let mut pairs: Vec<(String, i64)> = Vec::new();
    let mut pending: Vec<String> = Vec::new();
    let mut skip = 0_usize;
    for (index, (part, right_x, center_x)) in parts.iter().enumerate() {
        let part_chars = chars(part);
        let next_chars = parts.get(index.saturating_add(1)).map(|(next, _, _)| chars(next));
        let next_is_credit_mark = next_chars.as_deref().is_some_and(|next| credit_mark_after(next, 0));
        let tokens = scan_chars(&part_chars, exponent);
        let start = std::mem::take(&mut skip).min(part_chars.len());
        if tokens.is_empty() {
            pending.push(slice(&part_chars, start, part_chars.len()));
            continue;
        }
        let mut pos = start;
        for token in tokens {
            let minus = token.minor > 0 && minus_before(&part_chars, token.start);
            let plus = plus_sign_before(&part_chars, token.start);
            let plus_at = part_chars.get(..token.start).unwrap_or_default().iter().rposition(|ch| *ch == '+');
            let label_end = match (minus, plus.then_some(plus_at).flatten()) {
                (true, _) => token.start.saturating_sub(1),
                (false, Some(at)) => at,
                (false, None) => token.start,
            };
            let minor = if minus { token.minor.checked_neg().unwrap_or(token.minor) } else { token.minor };
            pending.push(slice(&part_chars, pos, label_end.max(pos)));
            let (label, before) = strip_before(&pending.join(" "));
            pos = token.end;
            let rest = part_chars.get(token.end..).unwrap_or_default();
            let rest_is_blank = rest.iter().all(|ch| ch.is_whitespace());
            let after = if rest_is_blank {
                next_chars.as_deref().and_then(crate::currency::after).map(|(mark, len)| {
                    skip = len;
                    mark
                })
            } else {
                crate::currency::after(rest).map(|(mark, len)| {
                    pos = token.end.saturating_add(len);
                    mark
                })
            };
            let mark = Mark::best(Mark::best(inner_mark(&part_chars, token.start, token.end), before), after);
            let credit = plus_sign_before(&part_chars, token.start)
                || credit_mark_after(&part_chars, token.end)
                || (rest_is_blank && next_is_credit_mark);
            amounts.push(Amount {
                minor,
                right_x: *right_x,
                center_x: *center_x,
                credit,
                mark,
                main_minor: None,
                inherited: None,
                unrated: false,
                inexact: token.inexact,
            });
            pairs.push((trim_label(&label), minor));
            pending.clear();
        }
        pending.push(slice(&part_chars, pos, part_chars.len()));
    }
    let mut set_aside = Vec::new();
    let paired = pair_converted(&mut amounts, &mut pairs, &mut set_aside, main);
    let leading_is_quantity = matches!(
        (pairs.first(), pairs.get(1)),
        (Some((first, _)), Some((second, _))) if first.is_empty() && has_word(second)
    );
    if amounts.len() >= 2 && leading_is_quantity {
        amounts.remove(0);
        let (label, minor) = pairs.remove(0);
        set_aside.push((label, minor, LineReason::Quantity));
    }
    let mut label = pairs.first().map_or_else(|| text.clone(), |(label, _)| label.clone());
    let tail = pending.join(" ").trim().to_string();
    if !pairs.is_empty() && has_long_word(&tail) {
        label = format!("{label} {tail}").trim().to_string();
    }
    let label = trim_label(&without_leading_number(&label));
    Info { text, label, amounts, pairs, repaired, maybe_balance: false, paired, set_aside }
}

fn parse_milli(text: &str) -> Option<u64> {
    let (whole, fraction) = text.split_once('.').unwrap_or((text, ""));
    let whole: u64 = whole.parse().ok()?;
    let digits: String = fraction.chars().chain(std::iter::repeat('0')).take(MILLI_DIGITS).collect();
    whole.checked_mul(MILLI)?.checked_add(digits.parse().ok()?)
}

/// A detail row's unit price (`\d+[.,]\d{2}`) in minor units.
fn parse_unit(text: &str, exponent: u32) -> Option<i64> {
    let (whole, cents) = text.rsplit_once(['.', ','])?;
    let hundred = 10_i64.checked_pow(PRINTED_DECIMALS)?;
    let hundredths = whole.parse::<i64>().ok()?.checked_mul(hundred)?.checked_add(cents.parse().ok()?)?;
    rescale(hundredths, exponent)
}

/// Whether `milli` × `unit` is `amount`, to half a minor unit (weighed goods round).
fn quantity_matches(quantity: Quantity, amount: i64) -> Option<bool> {
    let product = i128::from(quantity.milli).checked_mul(i128::from(quantity.unit_minor))?;
    let expected = i128::from(amount).checked_mul(i128::from(MILLI))?;
    Some(product.checked_sub(expected)?.unsigned_abs().checked_mul(2)? <= u128::from(MILLI))
}

fn find_role(keywords: &[(&str, i64, Token)], wanted: &[&str]) -> Option<(i64, Token)> {
    wanted.iter().find_map(|keyword| {
        keywords.iter().find(|(found, _, _)| found == keyword).map(|(_, minor, token)| (*minor, *token))
    })
}

fn count_marked(info: &Info) -> usize {
    if CURRENCY_MARKS.iter().any(|mark| info.text.contains(mark)) {
        2
    } else {
        1
    }
}

/// The first amount of each tender keyword.
fn tenders(summary: &Summary) -> Vec<(&'static str, i64, Token)> {
    let mut tender: Vec<(&'static str, i64, Token)> = Vec::new();
    for (keyword, minor, token) in &summary.tender {
        if !tender.iter().any(|(seen, _, _)| seen == keyword) {
            tender.push((keyword, *minor, *token));
        }
    }
    tender
}

fn cash_minus_change(tender: &[(&str, i64, Token)]) -> Option<i64> {
    find_role(tender, CASH_KEYWORDS)?.0.checked_sub(find_role(tender, CHANGE_KEYWORDS)?.0)
}

/// The total, where it came from, and the token that printed it (a slip row takes that token).
fn pick_total(
    summary: &Summary,
    items: &[i64],
    infos: &[Info],
    roles: &[Option<(Role, &'static str)>],
    ledger: &Ledger,
) -> Option<(i64, TotalSource, Option<Token>)> {
    let tender = tenders(summary);
    let mut candidates = summary.totals.clone();
    candidates.sort();
    if let Some(paid) = cash_minus_change(&tender) {
        if let Some((_, token, minor)) = candidates.iter().find(|(_, _, minor)| *minor == paid) {
            return Some((*minor, TotalSource::CashMinusChange, Some(*token)));
        }
    }
    if let Some((_, token, minor)) = candidates.first() {
        return Some((*minor, TotalSource::Printed, Some(*token)));
    }
    if let Some((subtotal, token)) = summary.subtotal {
        let service = summary.service.as_ref().map_or(0, |(_, minor, _)| *minor);
        let tax = summary.tax.as_ref().map_or(0, |(_, minor, _)| *minor);
        if let Some(total) = subtotal.checked_add(service).and_then(|sum| sum.checked_add(tax)) {
            return Some((total, TotalSource::Subtotal, Some(token)));
        }
    }
    if let Some((minor, token)) = find_role(&tender, PAYMENT_FALLBACKS) {
        return Some((minor, TotalSource::Payment, Some(token)));
    }
    if !items.is_empty() {
        return checked_sum(items.iter().copied()).map(|sum| (sum, TotalSource::RowsSum, None));
    }
    let mut counts: Vec<(i64, usize, Token)> = Vec::new();
    let balance_line = |index: usize| matches!(roles.get(index).copied().flatten(), Some((Role::Balance, _)));
    for (row, info) in infos.iter().enumerate() {
        if balance_line(row) {
            continue;
        }
        for (index, amount) in info.amounts.iter().enumerate().filter(|(_, amount)| amount.minor > 0) {
            let token = (row, index);
            match counts.iter_mut().find(|(minor, _, _)| *minor == amount.minor) {
                Some((_, count, first)) => {
                    *count = count.saturating_add(count_marked(info));
                    if !ledger.is_free(*first) && ledger.is_free(token) {
                        *first = token;
                    }
                }
                None => counts.push((amount.minor, count_marked(info), token)),
            }
        }
    }
    counts
        .into_iter()
        .max_by_key(|(minor, count, _)| (*count, *minor))
        .map(|(minor, _, token)| (minor, TotalSource::MostFrequent, Some(token)))
}

fn checked_sum(amounts: impl IntoIterator<Item = i64>) -> Option<i64> {
    amounts.into_iter().try_fold(0_i64, i64::checked_add)
}

/// The reason a fee-table keyword gives its token; `None` leaves it for an unchecked row (a fee
/// may be an expense).
fn fee_reason(keyword: &str) -> Option<LineReason> {
    match keyword {
        "POINTS" | "EARNEDPOINTS" => Some(LineReason::Points),
        "ROUNDING" => Some(LineReason::Rounding),
        "AVAILABLEBALANCE" | "CURRENTBALANCE" => Some(LineReason::Balance),
        _ => None,
    }
}

/// Every summary line's tokens: recognized lines with their reasons, and the service, tax and
/// VAT amounts reserved for their rows. Tokens no role claims stay free.
fn summarize(
    infos: &[Info],
    roles: &[Option<(Role, &'static str)>],
    maybe_summary_rows: &[usize],
    ledger: &mut Ledger,
) -> Summary {
    let mut summary = Summary::default();
    for (row, info) in infos.iter().enumerate() {
        if maybe_summary_rows.contains(&row) {
            continue;
        }
        let row_role = roles.get(row).copied().flatten();
        let whole_row = match row_role {
            Some((Role::NotTotal, _)) => Some(LineReason::ItemCount),
            Some((Role::Balance, _)) => Some(LineReason::Balance),
            _ => None,
        };
        if let Some(reason) = whole_row {
            for index in 0..info.amounts.len() {
                ledger.take((row, index), Use::Line(reason));
            }
            continue;
        }
        for (index, (label, minor)) in info.pairs.iter().enumerate() {
            let token = (row, index);
            let minor = *minor;
            let found = if label.is_empty() { row_role } else { classify(label) };
            let Some((role, keyword)) = found else { continue };
            let label = if label.is_empty() { info.label.clone() } else { label.clone() };
            let line = |ledger: &mut Ledger, reason: LineReason| ledger.take(token, Use::Line(reason));
            match role {
                Role::Subtotal => {
                    if line(ledger, LineReason::Subtotal) && summary.subtotal.is_none() {
                        summary.subtotal = Some((minor, token));
                    }
                }
                Role::Service => {
                    if summary.service.is_none() && minor > 0 && ledger.take(token, Use::Row) {
                        summary.service = Some((label, minor, token));
                    }
                }
                Role::Tax => {
                    if summary.tax.is_none() && minor > 0 && ledger.take(token, Use::Row) {
                        summary.tax = Some((label, minor, token));
                    }
                }
                Role::Vat => {
                    let vat_amount = VAT_AMOUNT_KEYWORDS.contains(&keyword) && minor > 0;
                    if vat_amount && summary.vat_amount.is_none() && ledger.take(token, Use::Row) {
                        summary.vat_amount = Some((label.clone(), minor, token));
                    } else {
                        line(ledger, LineReason::VatBreakdown);
                    }
                    summary.vat.push((keyword, label, minor));
                }
                Role::Tender => {
                    if line(ledger, LineReason::Tender) {
                        summary.tender.push((keyword, minor, token));
                    }
                }
                Role::Discount => {
                    line(ledger, LineReason::Discount);
                }
                Role::Balance => {
                    line(ledger, LineReason::Balance);
                }
                Role::NotTotal => {
                    line(ledger, LineReason::ItemCount);
                }
                Role::Fees => {
                    if let Some(reason) = fee_reason(keyword) {
                        line(ledger, reason);
                    }
                }
                Role::Total => {
                    if !line(ledger, LineReason::Total) {
                        continue;
                    }
                    if minor < 0 {
                        summary.negative_totals.extend(minor.checked_abs());
                    } else if minor > 0 {
                        let priority = TOTAL_PRIORITY.iter().position(|known| *known == keyword).unwrap_or(usize::MAX);
                        summary.totals.push((priority, token, minor));
                    }
                }
            }
        }
    }
    summary
}

pub(crate) fn purchase_date(rows: &[VisualRow], today: NaiveDate) -> Option<(NaiveDate, usize)> {
    let mut candidates: Vec<(bool, usize, NaiveDate)> = Vec::new();
    for (index, row) in rows.iter().enumerate() {
        let text = row.text();
        if dates::never_purchase_date(&text) {
            continue;
        }
        let without_time = !dates::has_time(&text);
        candidates.extend(dates::dated(&text, today).into_iter().map(|date| (without_time, index, date)));
    }
    candidates.into_iter().min().map(|(_, index, date)| (date, index))
}

/// A row's own date (with or without a year) and the chars it spans in the row's label.
fn own_date(text: &str, today: NaiveDate) -> Option<NaiveDate> {
    if dates::never_purchase_date(text) {
        return None;
    }
    dates::dated(text, today).first().copied().or_else(|| dates::yearless(text, today).map(|(date, _, _)| date))
}

fn without_dates(label: &str, today: NaiveDate) -> String {
    let text = chars(label);
    let mut spans = dates::dated_spans(label);
    if !spans.is_empty() {
        spans.extend(dates::time_spans(label));
    }
    if let Some((_, start, end)) = dates::yearless(label, today) {
        spans.push((start, end));
    }
    spans.sort_unstable();
    let mut out = String::new();
    let mut from = 0;
    for (start, end) in spans {
        if start >= from {
            out.push_str(&slice(&text, from, start));
            from = end;
        }
    }
    out.push_str(&slice(&text, from, text.len()));
    trim_label(&collapse(&out))
}

/// Each item's date: its own (a list with one date per row), the date row just below or the
/// nearest date row above (lists that print the date on its own line), or the purchase date.
/// A row's own date is cut from its name in a list with one date per row, when it has a year, or
/// when it leads the name on a page without a printed total (a list); `MAY 5 NOODLES PACK` on a
/// receipt keeps its name.
fn item_dates(
    items: &mut [Item],
    infos: &[Info],
    rows: &[VisualRow],
    options: &Options,
    is_list: bool,
) -> Vec<Option<NaiveDate>> {
    let today = options.today;
    let own: Vec<Option<NaiveDate>> = rows.iter().map(|row| own_date(&row.text(), today)).collect();
    let date_row = |index: usize| {
        infos
            .get(index)
            .is_some_and(|info| info.amounts.is_empty())
            .then(|| own.get(index).copied().flatten())
            .flatten()
    };
    let item_rows: Vec<usize> = items.iter().map(|item| item.row).collect();
    let own_count = item_rows.iter().filter(|row| own.get(**row).copied().flatten().is_some()).count();
    let below = |row: usize| row.checked_add(1).and_then(date_row);
    let above_since = |position: usize, row: usize| {
        let from =
            position.checked_sub(1).and_then(|previous| item_rows.get(previous)).map_or(0, |row| row.saturating_add(1));
        (from..row).rev().find_map(date_row)
    };
    let nearest_above = |row: usize| (0..row).rev().find_map(date_row);
    let below_count = item_rows.iter().filter(|row| below(**row).is_some()).count();
    let above_count =
        item_rows.iter().enumerate().filter(|(position, row)| above_since(*position, **row).is_some()).count();
    for item in items.iter_mut().filter(|item| own.get(item.row).copied().flatten().is_some()) {
        let has_year = rows.get(item.row).is_some_and(|row| !dates::dated(&row.text(), today).is_empty());
        let leads = dates::yearless(&item.name, today).is_some_and(|(_, start, _)| start == 0);
        if own_count >= MIN_DATED_ROWS || has_year || (leads && is_list) {
            item.name = without_dates(&item.name, today);
        }
    }
    if own_count >= MIN_DATED_ROWS {
        return item_rows.iter().map(|row| own.get(*row).copied().flatten().or_else(|| nearest_above(*row))).collect();
    }
    if below_count >= MIN_DATED_ROWS && below_count >= above_count {
        return item_rows.iter().map(|row| below(*row)).collect();
    }
    if above_count >= MIN_DATED_ROWS {
        return item_rows.iter().map(|row| nearest_above(*row)).collect();
    }
    vec![None; items.len()]
}

fn store_name(rows: &[VisualRow], infos: &[Info], before: usize, today: NaiveDate) -> Option<String> {
    rows.iter().zip(infos).take(before).find_map(|(row, info)| {
        let text = collapse(&row.text());
        let upper = text.to_ascii_uppercase();
        let plausible = info.amounts.is_empty()
            && has_long_word(&text)
            && text.chars().filter(char::is_ascii_digit).count() <= MAX_STORE_DIGITS
            && !is_header_noise(&text)
            && classify(&text).is_none()
            && own_date(&text, today).is_none()
            && !NOT_STORE_WORDS.iter().any(|word| upper.contains(word));
        plausible.then_some(text)
    })
}

/// How readable a page is by the rule that calls it too blurry ([`Problem::Unreadable`]): the
/// median score of its cleaned lines, and the score below which a page is unreadable.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Readability {
    pub median: Option<f64>,
    pub minimum: f64,
}

/// The [`Readability`] of a page (the Technical progress detail shows it for a blurry photo).
pub fn readability(page: &OcrPage) -> Readability {
    Readability { median: median_score(&clean(page)), minimum: MIN_MEDIAN_SCORE }
}

pub(crate) fn median_score(page: &[crate::input::CleanLine]) -> Option<f64> {
    median(&mut page.iter().map(|line| line.score).collect::<Vec<_>>())
}

fn one_unit(exponent: u32) -> i64 {
    10_i64.checked_pow(exponent).unwrap_or(i64::MAX)
}

fn within(left: i64, right: i64, tolerance: i64) -> bool {
    left.checked_sub(right).is_some_and(|gap| gap.checked_abs().is_some_and(|gap| gap <= tolerance))
}

/// Decision 30: the VAT is inside the prices when the VATable (and exempt or zero-rated) sales
/// plus the VAT come to the items' sum or the printed total within one unit, or when the items
/// (with service and tax) already add up to the printed total; added when items + VAT
/// (+ service) is the total exactly; otherwise unsure (the VAT row is included). A total that
/// was not printed (subtotal + service + tax, the rows' sum) is never evidence of "inside".
fn vat_status(
    summary: &Summary,
    vat: i64,
    items_sum: Option<i64>,
    total: Option<(i64, bool)>,
    exponent: u32,
) -> VatStatus {
    let printed_total = total.filter(|(_, printed)| *printed).map(|(minor, _)| minor);
    let total = total.map(|(minor, _)| minor);
    let service = summary.service.as_ref().map_or(0, |(_, minor, _)| *minor);
    let tax = summary.tax.as_ref().map_or(0, |(_, minor, _)| *minor);
    let added = items_sum
        .and_then(|sum| sum.checked_add(vat)?.checked_add(service))
        .zip(total)
        .is_some_and(|(with_vat, total)| with_vat == total);
    if added {
        return VatStatus::Added;
    }
    let base = checked_sum(
        summary.vat.iter().filter(|(keyword, _, _)| VAT_BASE_KEYWORDS.contains(keyword)).map(|(_, _, minor)| *minor),
    );
    let printed_sales = base.filter(|base| *base > 0).and_then(|base| base.checked_add(vat));
    let unit = one_unit(exponent);
    let matches_sales = |sales: i64| {
        items_sum.is_some_and(|sum| within(sales, sum, unit))
            || printed_total.is_some_and(|total| within(sales, total, unit))
    };
    let reconciles_without = items_sum
        .and_then(|sum| sum.checked_add(service)?.checked_add(tax))
        .zip(printed_total)
        .is_some_and(|(sum, total)| sum == total);
    if printed_sales.is_some_and(matches_sales) || reconciles_without {
        VatStatus::Inside
    } else {
        VatStatus::Unsure
    }
}

fn column_word(text: &str, words: &[&str]) -> bool {
    let word = norm(text);
    words.iter().any(|known| *known == word)
}

/// The amount columns of a statement, from a header row naming at least two of them ("DEBIT",
/// "CREDIT", "BALANCE", "AMOUNT"): each amount below it belongs to the nearest header. A credit
/// column's amounts are credits; a balance column's amounts become balance lines (named by
/// the header: never an expense, decision 4's statement pages).
fn mark_columns(rows: &[VisualRow], infos: &mut [Info]) {
    let header = rows.iter().enumerate().find_map(|(index, row)| {
        let columns: Vec<(Column, f64)> = row
            .segs
            .iter()
            .filter_map(|seg| {
                let kind = [
                    (Column::Debit, DEBIT_COLUMN_WORDS),
                    (Column::Credit, CREDIT_COLUMN_WORDS),
                    (Column::Balance, BALANCE_COLUMN_WORDS),
                    (Column::Amount, AMOUNT_COLUMN_WORDS),
                ]
                .into_iter()
                .find(|(_, words)| column_word(&seg.text, words))?
                .0;
                Some((kind, seg.cx))
            })
            .collect();
        (columns.len() >= 2).then_some((index, columns))
    });
    let Some((header_row, columns)) = header else { return };
    for info in infos.iter_mut().skip(header_row.saturating_add(1)) {
        let nearest = |center: f64| {
            columns
                .iter()
                .min_by(|left, right| (left.1 - center).abs().total_cmp(&(right.1 - center).abs()))
                .map(|(kind, _)| *kind)
        };
        let keep: Vec<bool> =
            info.amounts.iter().map(|amount| nearest(amount.center_x) != Some(Column::Balance)).collect();
        for ((label, minor), kept) in info.pairs.iter().zip(&keep) {
            if !kept {
                info.set_aside.push((collapse(label), *minor, LineReason::Balance));
            }
        }
        let mut flags = keep.iter();
        info.amounts.retain(|_| flags.next().copied().unwrap_or(true));
        let mut flags = keep.iter();
        info.pairs.retain(|_| flags.next().copied().unwrap_or(true));
        for amount in &mut info.amounts {
            if nearest(amount.center_x) == Some(Column::Credit) {
                amount.credit = true;
            }
        }
    }
}

/// A possible running balance without a header: rows with two amounts whose last amount changes,
/// row after row, by exactly the amount before it on one of the two rows (`28,765.50` →
/// `53,765.50` after `+25,000.00`; oldest or newest first), for at least two steps and most of
/// them. Arithmetic alone never drops an amount: the rows keep their last amount and are flagged
/// `maybe_balance` (with the amount before it) for the owner to decide. Only a BALANCE header
/// drops a column ([`mark_columns`]). Quantity rows (`3 @ 50.00 150.00`: the amount a multiple of
/// the one before it) never count, and the rule runs only on pages without a printed total.
fn flag_running_balance(infos: &mut [Info]) {
    let pairs: Vec<(usize, i64, i64)> = infos
        .iter()
        .enumerate()
        .filter_map(|(index, info)| {
            let count = info.amounts.len();
            let last = info.amounts.get(count.checked_sub(1)?)?.minor;
            let before = info.amounts.get(count.checked_sub(2)?)?.minor;
            let quantity_row = before > 0 && last > before && last.checked_rem(before) == Some(0);
            (!quantity_row).then_some((index, before, last))
        })
        .collect();
    let steps = pairs.windows(2).filter_map(|window| match window {
        [(_, earlier_change, previous), (_, change, balance)] => {
            let step = balance.checked_sub(*previous)?.checked_abs()?;
            Some(step == change.checked_abs()? || step == earlier_change.checked_abs()?)
        }
        _ => None,
    });
    let (matching, total) = steps.fold((0_usize, 0_usize), |(matching, total), fits| {
        (matching.saturating_add(usize::from(fits)), total.saturating_add(1))
    });
    if matching < MIN_BALANCE_STEPS || matching.saturating_mul(2) < total {
        return;
    }
    for (index, _, _) in pairs {
        if let Some(info) = infos.get_mut(index) {
            info.maybe_balance = true;
        }
    }
}

/// A statement prints its summary box (TOTAL AMOUNT DUE, MINIMUM DUE) above its transactions: a
/// total line with no item-like row above it and at least two dated item-like rows below it is
/// the statement's balance, never the total and never the end of the items (decision 4). With
/// at least two undated item-like rows below it instead, it may be a summary: it is returned, to
/// become an unchecked `maybe_summary` row, and the rows below it stay rows.
fn demote_statement_summaries(
    rows: &[VisualRow],
    infos: &[Info],
    roles: &mut [Option<(Role, &'static str)>],
    column_left: f64,
    today: NaiveDate,
) -> Vec<usize> {
    let mut maybe_summaries = Vec::new();
    let item_rows: Vec<bool> =
        infos.iter().zip(roles.iter()).map(|(info, role)| item_like(info, *role, column_left)).collect();
    let dated_items: Vec<bool> =
        rows.iter().zip(&item_rows).map(|(row, item)| *item && own_date(&row.text(), today).is_some()).collect();
    for index in 0..roles.len() {
        let total_line = matches!(roles.get(index).copied().flatten(), Some((Role::Total, _)))
            && infos.get(index).is_some_and(|info| !info.amounts.is_empty());
        let items_above = item_rows.get(..index).unwrap_or_default().iter().any(|item| *item);
        let dated_below =
            dated_items.get(index.saturating_add(1)..).unwrap_or_default().iter().filter(|dated| **dated).count();
        let items_below =
            item_rows.get(index.saturating_add(1)..).unwrap_or_default().iter().filter(|item| **item).count();
        if total_line && !items_above && dated_below >= MIN_DATED_ROWS {
            if let Some(role) = roles.get_mut(index) {
                *role = Some((Role::Balance, STATEMENT_SUMMARY));
            }
        } else if total_line && !items_above && items_below >= MIN_DATED_ROWS {
            if let Some(role) = roles.get_mut(index) {
                *role = None;
            }
            maybe_summaries.push(index);
        }
    }
    maybe_summaries
}

/// A receipt's date-and-time line, not a list row that prints its date and time before a name.
fn bare_date_line(info: &Info, today: NaiveDate) -> bool {
    looks_like_date_and_time(&info.text) && !has_long_word(&without_dates(&info.label, today))
}

/// Item-like: a row whose last amount sits in the amount column and that is no summary line,
/// header line, date line or credit.
fn item_like(info: &Info, role: Option<(Role, &'static str)>, column_left: f64) -> bool {
    info.last().is_some_and(|last| last.right_x >= column_left && !last.credit && last.minor > 0)
        && role.is_none()
        && !is_header_noise(&info.text)
        && !looks_like_date_and_time(&info.text)
}

/// More than one receipt in the photo: two total lines on one row (side by side), or a second
/// total line with another amount after item-like rows that follow the first (stacked).
fn several_receipts(infos: &[Info], roles: &[Option<(Role, &'static str)>], column_left: f64) -> bool {
    let totals_in =
        |info: &Info| info.pairs.iter().filter(|(label, _)| matches!(classify(label), Some((Role::Total, _)))).count();
    if infos.iter().any(|info| totals_in(info) >= 2) {
        return true;
    }
    let total_rows: Vec<(usize, i64)> = roles
        .iter()
        .zip(infos)
        .enumerate()
        .filter_map(|(index, (role, info))| {
            matches!(role, Some((Role::Total, _))).then(|| info.last().map(|last| (index, last.minor))).flatten()
        })
        .collect();
    let Some((first_row, first_total)) = total_rows.first().copied() else { return false };
    total_rows.iter().skip(1).filter(|(_, minor)| *minor != first_total).any(|(row, _)| {
        (first_row.saturating_add(1)..*row).any(|between| {
            infos.get(between).is_some_and(|info| item_like(info, roles.get(between).copied().flatten(), column_left))
        })
    })
}

/// The flags a row's words give it, and whether a word gave them: a credit word (`MaybeCredit`),
/// a keyword followed by other words (`MaybeSummary`).
fn word_flags(label: &str) -> (Vec<RowFlag>, bool) {
    let mut flags = Vec::new();
    if is_credit_label(label) {
        flags.push(RowFlag::MaybeCredit);
    }
    if keyword_led(label) {
        flags.push(RowFlag::MaybeSummary);
    }
    let word_flag = !flags.is_empty();
    (flags, word_flag)
}

/// The mark and the printed main amount of a token.
fn token_mark(infos: &[Info], (row, index): Token) -> (Option<Mark>, Option<i64>) {
    infos
        .get(row)
        .and_then(|info| info.amounts.get(index))
        .map_or((None, None), |amount| (amount.mark, amount.main_minor))
}

/// Whether a token's printed decimals were cut.
fn token_inexact(infos: &[Info], (row, index): Token) -> bool {
    infos.get(row).and_then(|info| info.amounts.get(index)).is_some_and(|amount| amount.inexact)
}

/// Whether a token's pair had no rate to check it.
fn token_unrated(infos: &[Info], (row, index): Token) -> bool {
    infos.get(row).and_then(|info| info.amounts.get(index)).is_some_and(|amount| amount.unrated)
}

/// A rejected pair's foreign mark on a token's row.
fn token_inherited(infos: &[Info], (row, index): Token) -> Option<Mark> {
    infos.get(row).and_then(|info| info.amounts.get(index)).and_then(|amount| amount.inherited)
}

fn item_of(info: &Info, token: Token, amount: i64, flags: Vec<RowFlag>) -> Item {
    Item {
        name: collapse(&info.label),
        amount,
        row: token.0,
        token,
        detail: None,
        quantity: None,
        repaired: info.repaired,
        flags,
        word_flag: false,
        unit_mark: None,
    }
}

/// Parses one OCR page. Every money token ends up in exactly one place (decision 33): a row
/// (checked when the parser is sure, unchecked with a flag when it is not) or a recognized line
/// with its reason. Rules only move a token between those; whatever no rule places becomes an
/// unchecked flagged row, so nothing is dropped and no two amounts merge.
pub fn parse(page: &OcrPage, options: &Options) -> Parse {
    let lines = clean(page);
    let exponent = options.exponent;
    let today = options.today;
    let rows = group(&lines);
    let mut infos: Vec<Info> = rows.iter().map(|row| row_info(row, exponent, &options.currency)).collect();
    mark_columns(&rows, &mut infos);
    pair_converted_rows(&mut infos, &options.currency);
    let rate_needs = pair_unmarked(&mut infos, &rows, options);
    let unclear = match crate::confirm::read(page, &lines, &rows, &infos, options) {
        crate::confirm::Reading::Confirmed(mut confirmed) => {
            crate::settle::settle(&mut confirmed, &rows, &infos, options);
            confirmed.rate_needs = rate_needs;
            return *confirmed;
        }
        crate::confirm::Reading::Unclear => true,
        crate::confirm::Reading::Other => false,
    };
    let mut roles: Vec<Option<(Role, &'static str)>> = infos
        .iter()
        .map(|info| {
            if is_item_count(&info.text) {
                return Some((Role::NotTotal, ""));
            }
            if info.amounts.is_empty() {
                classify(&info.text)
            } else {
                classify(&info.label)
            }
        })
        .collect();
    let total_printed =
        roles.iter().zip(&infos).any(|(role, info)| matches!(role, Some((Role::Total, _))) && !info.amounts.is_empty());
    if !total_printed {
        flag_running_balance(&mut infos);
    }
    let purchase = purchase_date(&rows, today);
    let mut right_edges: Vec<f64> = infos
        .iter()
        .filter_map(|info| info.amounts.iter().rev().find(|amount| !amount.credit).map(|amount| amount.right_x))
        .collect();
    right_edges.sort_by(f64::total_cmp);
    let column_index = right_edges.len().saturating_mul(COLUMN_QUANTILE_NUMERATOR) / COLUMN_QUANTILE_DENOMINATOR;
    let column_right = right_edges.get(column_index).copied().unwrap_or(0.0);
    let edges = rows.iter().flat_map(|row| row.segs.iter().flat_map(|seg| [seg.x0, seg.x1]));
    let (left, right) =
        edges.fold((f64::INFINITY, f64::NEG_INFINITY), |(low, high), x_px| (low.min(x_px), high.max(x_px)));
    let tolerance = if left.is_finite() { COLUMN_TOLERANCE_SHARE * (right - left) } else { 0.0 };
    let column_left = column_right - tolerance;
    let maybe_summary_rows = demote_statement_summaries(&rows, &infos, &mut roles, column_left, today);
    let first_summary = roles
        .iter()
        .zip(&infos)
        .position(|(role, info)| matches!(role, Some((Role::Subtotal | Role::Total, _))) && !info.amounts.is_empty())
        .unwrap_or(rows.len());

    let mut ledger = Ledger::new(&infos);
    let summary = summarize(&infos, &roles, &maybe_summary_rows, &mut ledger);
    let mut items: Vec<Item> = Vec::new();
    let mut debits: Vec<Item> = Vec::new();
    let mut used_name_rows: Vec<usize> = Vec::new();
    let mut rows_after_total = false;
    for (index, info) in infos.iter().enumerate() {
        let (Some(last), Some(last_index)) = (info.last(), info.last_index()) else { continue };
        if roles.get(index).copied().flatten().is_some() || maybe_summary_rows.contains(&index) {
            continue;
        }
        let after_total = index > first_summary;
        let dated = rows.get(index).is_some_and(|row| own_date(&row.text(), today).is_some());
        if after_total && !(dated && last.right_x >= column_left && !last.credit) {
            continue;
        }
        if is_header_noise(&info.text) || bare_date_line(info, today) || last.right_x < column_left {
            continue;
        }
        let token = (index, last_index);
        if !ledger.is_free(token) {
            continue;
        }
        rows_after_total |= after_total;
        if info.maybe_balance {
            ledger.take(token, Use::Row);
            let balance = last.minor.checked_abs().unwrap_or(0);
            items.push(item_of(info, token, balance, vec![RowFlag::MaybeBalance]));
            let change_token = (index, last_index.saturating_sub(1));
            if let Some(change) = info.amounts.get(change_token.1).filter(|_| ledger.is_free(change_token)) {
                let magnitude = change.minor.checked_abs().unwrap_or(0);
                if change.credit {
                    ledger.take(change_token, Use::Line(LineReason::Credit));
                } else if change.minor == 0 {
                    ledger.take(change_token, Use::Line(LineReason::Zero));
                } else if change.minor < 0 {
                    ledger.take(change_token, Use::Row);
                    debits.push(item_of(info, change_token, magnitude, Vec::new()));
                } else {
                    ledger.take(change_token, Use::Row);
                    items.push(item_of(info, change_token, magnitude, Vec::new()));
                }
            }
            continue;
        }
        let all_free = (0..info.amounts.len()).all(|position| ledger.is_free((index, position)));
        let named_amounts = info.pairs.len() >= 2
            && info.pairs.iter().all(|(label, _)| {
                let name = without_leading_number(label);
                has_word(&name) && !is_quantity_only(&name) && classify(label).is_none()
            })
            && info.amounts.iter().all(|amount| amount.minor > 0 && !amount.credit);
        if named_amounts && all_free {
            for (position, (label, minor)) in info.pairs.iter().enumerate() {
                ledger.take((index, position), Use::Row);
                let (flags, word_flag) = word_flags(label);
                items.push(Item {
                    name: collapse(&trim_label(&without_leading_number(label))),
                    amount: *minor,
                    row: index,
                    token: (index, position),
                    detail: None,
                    quantity: None,
                    repaired: info.repaired,
                    flags,
                    word_flag,
                    unit_mark: None,
                });
            }
            continue;
        }
        let credit_word = is_credit_label(&info.label);
        if last.credit || (last.minor > 0 && credit_word && is_thanks(&info.label)) {
            ledger.take(token, Use::Line(LineReason::Credit));
            continue;
        }
        if last.minor == 0 {
            ledger.take(token, Use::Line(LineReason::Zero));
            continue;
        }
        if last.minor < 0 {
            ledger.take(token, Use::Row);
            debits.push(item_of(info, token, last.minor.checked_abs().unwrap_or(0), Vec::new()));
            continue;
        }
        let amount = last.minor;
        let quantity_only = is_quantity_only(&info.label);
        let follows_item = index.checked_sub(1).is_some_and(|above| items.last().is_some_and(|item| item.row == above));
        if quantity_only && info.amounts.len() == 1 && follows_item {
            if let Some(item) = items.last_mut().filter(|item| item.detail.is_none() && item.checked()) {
                item.detail = Some(info.text.clone());
                let count = amount.checked_div(item.amount).filter(|count| *count > 1);
                let line_total = count.filter(|_| amount.checked_rem(item.amount) == Some(0));
                match line_total.and_then(|count| u64::try_from(count).ok()?.checked_mul(MILLI)) {
                    Some(milli) => {
                        ledger.retake(item.token, Use::Line(LineReason::UnitPrice));
                        ledger.take(token, Use::Row);
                        item.quantity = Some(Quantity { milli, unit_minor: item.amount });
                        item.amount = amount;
                        item.token = token;
                    }
                    None => {
                        ledger.take(token, Use::Line(LineReason::UnitPrice));
                    }
                }
                continue;
            }
        }
        let mut name = info.label.clone();
        if quantity_only {
            name = String::new();
            for above in (index.saturating_sub(NAME_LOOKBACK_ROWS)..index).rev() {
                let Some(candidate) = infos.get(above) else { continue };
                let free = candidate.amounts.is_empty() && !used_name_rows.contains(&above);
                if free && has_word(&candidate.text) && !is_header_noise(&candidate.text) {
                    name = candidate.text.clone();
                    used_name_rows.push(above);
                    break;
                }
            }
        }
        let unit = info.before_last();
        let quantity = unit.and_then(|unit| {
            let count = amount.checked_div(unit)?;
            (unit > 0 && amount.checked_rem(unit)? == 0 && count > 1)
                .then(|| Some(Quantity { milli: u64::try_from(count).ok()?.checked_mul(MILLI)?, unit_minor: unit }))
                .flatten()
        });
        let unit_divides = unit.is_some_and(|unit| unit > 0 && amount.checked_rem(unit) == Some(0));
        let unit_token = (index, last_index.saturating_sub(1));
        if unit_divides || (quantity_only && unit.is_some_and(|unit| unit > 0)) {
            ledger.take(unit_token, Use::Line(LineReason::UnitPrice));
        }
        let unit_mark = unit_divides.then(|| token_mark(&infos, unit_token).0).flatten();
        ledger.take(token, Use::Row);
        let (flags, word_flag) = word_flags(&info.label);
        items.push(Item {
            name: collapse(&name),
            amount,
            row: index,
            token,
            detail: None,
            quantity,
            repaired: info.repaired,
            flags,
            word_flag,
            unit_mark,
        });
    }
    let positives = items.iter().filter(|item| !item.flagged(RowFlag::MaybeBalance)).count();
    let list_mode = debits_are_purchases(&summary, positives, &debits);
    let mut ambiguous_signs = false;
    if list_mode {
        for item in items.iter_mut().filter(|item| !item.flagged(RowFlag::MaybeBalance)) {
            ambiguous_signs |= !item.word_flag;
            if !item.flagged(RowFlag::MaybeCredit) {
                item.flags.push(RowFlag::MaybeCredit);
            }
        }
    } else {
        let checked_sum_now = checked_sum(items.iter().filter(|item| item.checked()).map(|item| item.amount));
        let debit_sum = checked_sum(debits.iter().map(|debit| debit.amount));
        let printed = summary.totals.iter().map(|(_, _, minor)| *minor).collect::<Vec<_>>();
        let discounts_reconcile = checked_sum_now
            .zip(debit_sum)
            .and_then(|(sum, off)| sum.checked_sub(off))
            .is_some_and(|net| printed.contains(&net));
        let undated =
            debits.iter().all(|debit| rows.get(debit.row).is_none_or(|row| own_date(&row.text(), today).is_none()));
        if discounts_reconcile && undated && !debits.is_empty() {
            for debit in debits.drain(..) {
                ledger.retake(debit.token, Use::Line(LineReason::Discount));
            }
        }
        ambiguous_signs = summary.totals.is_empty() && positives > 0 && !debits.is_empty();
        for debit in &mut debits {
            debit.flags.push(RowFlag::MaybeCredit);
        }
    }
    items.append(&mut debits);
    items.sort_by_key(|item| item.row);
    let included_amounts: Vec<i64> = items.iter().filter(|item| item.checked()).map(|item| item.amount).collect();
    let picked = pick_total(&summary, &included_amounts, &infos, &roles, &ledger);
    let printed_total = picked.filter(|(_, source, _)| source.printed()).map(|(minor, _, _)| minor);
    let word_only = |item: &Item| {
        item.word_flag && item.flags.iter().all(|flag| matches!(flag, RowFlag::MaybeCredit | RowFlag::MaybeSummary))
    };
    let with_word_rows =
        checked_sum(items.iter().filter(|item| item.checked() || word_only(item)).map(|item| item.amount));
    if !list_mode && printed_total.is_some() && with_word_rows == printed_total {
        for item in items.iter_mut().filter(|item| word_only(item)) {
            item.flags.clear();
        }
    }
    let undated_after_total = infos
        .iter()
        .enumerate()
        .skip(first_summary.saturating_add(1))
        .filter(|(index, info)| {
            let free_last = info.last_index().is_some_and(|last| ledger.is_free((*index, last)));
            let in_column =
                info.last().is_some_and(|last| last.right_x >= column_left && last.minor > 0 && !last.credit);
            free_last
                && in_column
                && roles.get(*index).copied().flatten().is_none()
                && !is_header_noise(&info.text)
                && !bare_date_line(info, today)
        })
        .count();
    let paid_here = roles.iter().any(|role| matches!(role, Some((Role::Tender, _))));
    rows_after_total |= !paid_here && undated_after_total >= MIN_DATED_ROWS;
    let explained = infos
        .iter()
        .enumerate()
        .flat_map(|(row, info)| {
            info.amounts.iter().enumerate().map(move |(index, amount)| ((row, index), amount.minor))
        })
        .filter(|(token, minor)| *minor < 0 && ledger.line_reason(*token) != Some(LineReason::Total))
        .try_fold(0_i64, |sum, (_, minor)| sum.checked_add(minor.checked_abs()?));
    let gross_total = printed_total.zip(explained).and_then(|(total, off)| total.checked_add(off));
    for item in items.iter_mut().filter(|item| item.checked() && !rows_after_total) {
        if gross_total.is_some_and(|gross| item.amount > gross) {
            item.flags.push(RowFlag::AboveTotal);
        }
    }
    let total = picked.map(|(minor, _, _)| minor).filter(|minor| *minor > 0);
    let several = several_receipts(&infos, &roles, column_left);
    for item in &mut items {
        if item.quantity.is_none() {
            item.quantity = item.detail.as_deref().and_then(quantity_detail).and_then(|(milli, unit)| {
                Some(Quantity { milli: parse_milli(&milli)?, unit_minor: parse_unit(&unit, exponent)? })
            });
        }
    }
    let row_dates = item_dates(&mut items, &infos, &rows, options, summary.totals.is_empty());
    let purchase_date = purchase.map(|(date, _)| date);
    let items_sum = checked_sum(items.iter().filter(|item| item.checked()).map(|item| item.amount));
    let token_value =
        |(row, index): Token| infos.get(row).and_then(|info| info.amounts.get(index)).map(|amount| amount.minor);
    let slip_value = picked.and_then(|(_, _, token)| token).and_then(token_value);
    let item_area_unplaced = infos.iter().enumerate().take(first_summary).any(|(row, info)| {
        let candidate_row = !is_header_noise(&info.text) && !bare_date_line(info, today);
        candidate_row
            && info.amounts.iter().enumerate().any(|(index, amount)| {
                let in_column = amount.right_x >= column_left && amount.minor > 0 && !amount.credit;
                ledger.is_free((row, index)) && in_column && Some(amount.minor) != slip_value
            })
    });
    let slip_token = picked.and_then(|(_, _, token)| token).filter(|token| {
        items.is_empty()
            && !item_area_unplaced
            && !ledger.is_row(*token)
            && token_value(*token).is_some_and(|minor| minor > 0)
    });
    let slip = slip_token.is_some();
    let mut out: Vec<Row> = items
        .iter()
        .zip(row_dates.iter().chain(std::iter::repeat(&None)))
        .map(|(item, date)| {
            let part = item
                .quantity
                .map(|quantity| quantity_part(quantity.milli, quantity.unit_minor, exponent, &options.symbol));
            let (own, main_minor) = token_mark(&infos, item.token);
            let mark = own.or(item.unit_mark);
            Row {
                kind: RowKind::Item,
                name: item.name.clone(),
                note: row_note(&item.name, part.as_deref()),
                amount_minor: item.amount,
                printed_minor: item.amount,
                quantity: item.quantity,
                quantity_matches: item.quantity.and_then(|quantity| quantity_matches(quantity, item.amount)),
                date: date.or(purchase_date),
                included: item.checked(),
                repaired: item.repaired,
                flags: item.flags.clone(),
                currency: RowCurrency::main(&options.currency),
                main_minor,
                mark,
                inexact: token_inexact(&infos, item.token),
                inherited: token_inherited(&infos, item.token),
                unrated: token_unrated(&infos, item.token),
            }
        })
        .collect();
    let slip_includes_charges = slip_token.is_some_and(|token| ledger.line_reason(token) == Some(LineReason::Total));
    let summary_row = |kind: RowKind, label: &str, minor: i64, flags: Vec<RowFlag>, token: Token| Row {
        kind,
        name: collapse(label),
        note: collapse(label),
        amount_minor: minor,
        printed_minor: minor,
        quantity: None,
        quantity_matches: None,
        date: purchase_date,
        included: flags.is_empty(),
        repaired: false,
        flags,
        currency: RowCurrency::main(&options.currency),
        main_minor: token_mark(&infos, token).1,
        mark: token_mark(&infos, token).0,
        inexact: token_inexact(&infos, token),
        inherited: token_inherited(&infos, token),
        unrated: token_unrated(&infos, token),
    };
    let charge_flags = || if slip_includes_charges { vec![RowFlag::MaybeDuplicateLine] } else { Vec::new() };
    if let Some((label, minor, token)) = &summary.service {
        out.push(summary_row(RowKind::Service, label, *minor, charge_flags(), *token));
    }
    if let Some((label, minor, token)) = &summary.tax {
        out.push(summary_row(RowKind::Tax, label, *minor, charge_flags(), *token));
    }
    let vat = match &summary.vat_amount {
        Some((label, minor, token)) if !items.is_empty() => {
            let printed = printed_total.is_some();
            let status = vat_status(&summary, *minor, items_sum, total.map(|total| (total, printed)), exponent);
            let flags = if status == VatStatus::Inside { vec![RowFlag::VatInside] } else { Vec::new() };
            out.push(summary_row(RowKind::Tax, label, *minor, flags, *token));
            status
        }
        Some((_, _, token)) => {
            ledger.retake(*token, Use::Line(LineReason::VatBreakdown));
            VatStatus::Inside
        }
        None => VatStatus::NotPrinted,
    };
    let first_item_row = items.first().map_or(first_summary, |item| item.row);
    let store = store_name(&rows, &infos, first_item_row, today);
    if let Some(token) = slip_token {
        let minor = token_value(token).unwrap_or(0);
        ledger.retake(token, Use::Row);
        out.insert(
            0,
            Row {
                kind: RowKind::Item,
                name: store.clone().unwrap_or_default(),
                note: String::new(),
                amount_minor: minor,
                printed_minor: minor,
                quantity: None,
                quantity_matches: None,
                date: purchase_date,
                included: true,
                repaired: false,
                flags: Vec::new(),
                currency: RowCurrency::main(&options.currency),
                main_minor: token_mark(&infos, token).1,
                mark: token_mark(&infos, token).0,
                inexact: token_inexact(&infos, token),
                inherited: token_inherited(&infos, token),
                unrated: token_unrated(&infos, token),
            },
        );
    }
    let mut placed: Vec<i64> = out.iter().map(|row| row.amount_minor).collect();
    placed.extend(summary.totals.iter().map(|(_, _, minor)| *minor));
    let mut recognized: Vec<Line> = Vec::new();
    for (row, info) in infos.iter().enumerate() {
        for (label, minor, reason) in &info.set_aside {
            recognized.push(Line::new(label.clone(), *minor, *reason));
        }
        for (index, amount) in info.amounts.iter().enumerate() {
            let token = (row, index);
            if let Some(reason) = ledger.line_reason(token) {
                recognized.push(Line::marked(info.label_of(index), amount.minor, reason, amount.mark));
                continue;
            }
            if !ledger.is_free(token) {
                continue;
            }
            if amount.minor == 0 {
                recognized.push(Line::new(info.label_of(index), 0, LineReason::Zero));
                continue;
            }
            let magnitude = amount.minor.checked_abs().unwrap_or(0);
            let flag = if maybe_summary_rows.contains(&row) {
                RowFlag::MaybeSummary
            } else if placed.contains(&magnitude) {
                RowFlag::MaybeDuplicateLine
            } else {
                RowFlag::UnparsedLine
            };
            let name = info.label_of(index);
            let date = rows.get(row).and_then(|visual| own_date(&visual.text(), today)).or(purchase_date);
            out.push(Row {
                kind: RowKind::Item,
                note: name.clone(),
                name,
                amount_minor: magnitude,
                printed_minor: magnitude,
                quantity: None,
                quantity_matches: None,
                date,
                included: false,
                repaired: info.repaired,
                flags: vec![flag],
                currency: RowCurrency::main(&options.currency),
                main_minor: amount.main_minor,
                mark: amount.mark,
                inexact: amount.inexact,
                inherited: amount.inherited,
                unrated: amount.unrated,
            });
        }
    }
    let rows_sum = checked_sum(out.iter().filter(|row| row.included).map(|row| row.amount_minor));
    let source = picked.map(|(_, source, _)| source);
    let printed = source.is_some_and(TotalSource::printed);
    let rows_match_total = printed && !rows_after_total && rows_sum.is_some() && rows_sum == total;
    let mut problems = Vec::new();
    if lines.is_empty() || median_score(&lines).is_none_or(|score| score < MIN_MEDIAN_SCORE) {
        problems.push(Problem::Unreadable);
    }
    if out.is_empty() {
        problems.push(Problem::NoRows);
    }
    if out.iter().all(|row| row.date.is_none()) {
        problems.push(Problem::NoDate);
    }
    if printed && !rows_match_total && !out.is_empty() {
        problems.push(Problem::RowsDifferFromTotal);
    }
    if several {
        problems.push(Problem::SeveralReceipts);
    }
    if ambiguous_signs {
        problems.push(Problem::AmbiguousSigns);
    }
    if rows_after_total {
        problems.push(Problem::RowsAfterTotal);
    }
    if out.iter().any(|row| row.has(RowFlag::MaybeBalance)) {
        problems.push(Problem::PossibleBalances);
    }
    let checked_rows: Vec<&Row> = out.iter().filter(|row| row.included).collect();
    let shared_date = match checked_rows.first().and_then(|row| row.date) {
        Some(first) if checked_rows.iter().all(|row| row.date == Some(first)) => Some(first),
        _ => None,
    };
    let date = if row_dates.iter().any(Option::is_some) { shared_date } else { purchase_date };
    let time = purchase.and_then(|(_, index)| rows.get(index)).and_then(|row| dates::time(&row.text()));
    let discounts = recognized
        .iter()
        .filter(|line| line.reason == LineReason::Discount)
        .map(|line| Discount { label: line.label.clone(), amount_minor: line.amount_minor })
        .collect();
    let mut parsed = Parse {
        rows: out,
        date,
        time,
        store_name: store,
        subtotal_minor: summary.subtotal.map(|(minor, _)| minor),
        service_minor: summary.service.as_ref().map(|(_, minor, _)| *minor),
        tax_minor: summary.tax.as_ref().map(|(_, minor, _)| *minor),
        vat_minor: summary.vat_amount.as_ref().map(|(_, minor, _)| *minor),
        vat,
        reconciliation: Reconciliation {
            rows_sum_minor: rows_sum,
            total_minor: total,
            total_source: source,
            cash_minus_change_minor: cash_minus_change(&tenders(&summary)),
            rows_match_total,
        },
        discounts,
        slip,
        problems,
        lines: recognized,
        confirmation: None,
        payee: None,
        currency: options.currency.clone(),
        rate_needs: Vec::new(),
    };
    if unclear {
        crate::confirm::unclear(&mut parsed);
    }
    crate::settle::settle(&mut parsed, &rows, &infos, options);
    parsed.rate_needs = rate_needs;
    parsed
}
