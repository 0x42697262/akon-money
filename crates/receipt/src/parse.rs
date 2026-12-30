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

use crate::dates;
use crate::input::{clean, OcrPage};
use crate::keywords::{classify, norm, Role, TOTAL_PRIORITY, VAT_AMOUNT_KEYWORDS, VAT_BASE_KEYWORDS};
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
const MIN_MEDIAN_SCORE: f64 = 0.5;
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
/// Characters a label loses at both ends.
const LABEL_TRIM: &[char] = &[' ', '|', ':'];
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

/// What the caller knows: today's date in the device zone, and the currency the amounts are in.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Options {
    pub today: NaiveDate,
    pub exponent: u32,
    pub symbol: String,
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
    pub quantity: Option<Quantity>,
    /// Whether quantity × unit price is the amount (to the minor unit); `None` without a quantity.
    pub quantity_matches: Option<bool>,
    /// The row's date as printed, or the purchase date; `None` when the photo has none.
    pub date: Option<NaiveDate>,
    /// Whether the row is saved by default (the VAT row inside the prices is not: decision 30).
    pub included: bool,
    /// OCR letters in the amount were read as digits (`1O5.OO`).
    pub repaired: bool,
    /// The printed price is above the printed total (kept as printed: decision 13; worth a look).
    pub above_total: bool,
    /// The amount may be a running balance (the page's last amounts follow balance arithmetic, but
    /// no BALANCE header says so): kept as printed, for the owner to decide.
    pub maybe_balance: bool,
    /// The amount printed before this one on the row: the transaction amount when the row's
    /// amount is a running balance (`maybe_balance`).
    pub other_amount_minor: Option<i64>,
    /// The row may be a payment or a credit, not an expense (a credit word on a page with a
    /// printed total that the row breaks, or an unmarked amount of the other sign in a list of
    /// debits): kept, not included, for the owner to decide.
    pub maybe_credit: bool,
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
    /// A list mixes signs and amounts of one sign were left out as credits without a mark (no
    /// `+`, `CR`, credit word or credit column): check that no purchase is missing.
    AmbiguousSigns,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Reconciliation {
    /// The included rows' sum; `None` if it does not fit (checked arithmetic).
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
}

struct Amount {
    minor: i64,
    right_x: f64,
    center_x: f64,
    credit: bool,
}

struct Info {
    text: String,
    label: String,
    amounts: Vec<Amount>,
    pairs: Vec<(String, i64)>,
    repaired: bool,
    maybe_balance: bool,
}

impl Info {
    fn last(&self) -> Option<&Amount> {
        self.amounts.last()
    }

    /// The amount printed before the last one.
    fn before_last(&self) -> Option<i64> {
        self.amounts.len().checked_sub(2).and_then(|index| self.amounts.get(index)).map(|amount| amount.minor)
    }
}

struct Item {
    name: String,
    amount: i64,
    row: usize,
    detail: Option<String>,
    quantity: Option<Quantity>,
    repaired: bool,
    maybe_balance: bool,
    other_amount: Option<i64>,
    maybe_credit: bool,
}

#[derive(Default)]
struct Summary {
    subtotal: Option<i64>,
    service: Option<(String, i64)>,
    tax: Option<(String, i64)>,
    vat: Vec<(&'static str, String, i64)>,
    tender: Vec<(&'static str, i64)>,
    totals: Vec<(usize, usize, i64)>,
    /// Total lines printed with a negative amount (a debit list's total), as magnitudes.
    negative_totals: Vec<i64>,
    discounts: Vec<Discount>,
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

fn row_info(row: &VisualRow, exponent: u32) -> Info {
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
    for (index, (part, right_x, center_x)) in parts.iter().enumerate() {
        let part_chars = chars(part);
        let next_is_credit_mark =
            parts.get(index.saturating_add(1)).is_some_and(|(next, _, _)| credit_mark_after(&chars(next), 0));
        let tokens = scan_chars(&part_chars, exponent);
        if tokens.is_empty() {
            pending.push(part.clone());
            continue;
        }
        let mut pos = 0;
        for token in tokens {
            let minus = token.minor > 0 && minus_before(&part_chars, token.start);
            let label_end = if minus { token.start.saturating_sub(1) } else { token.start };
            let minor = if minus { token.minor.checked_neg().unwrap_or(token.minor) } else { token.minor };
            pending.push(slice(&part_chars, pos, label_end.max(pos)));
            pos = token.end;
            let rest_is_blank = part_chars.get(token.end..).unwrap_or_default().iter().all(|ch| ch.is_whitespace());
            let credit = plus_sign_before(&part_chars, token.start)
                || credit_mark_after(&part_chars, token.end)
                || (rest_is_blank && next_is_credit_mark);
            amounts.push(Amount { minor, right_x: *right_x, center_x: *center_x, credit });
            pairs.push((trim_label(&pending.join(" ")), minor));
            pending.clear();
        }
        pending.push(slice(&part_chars, pos, part_chars.len()));
    }
    let leading_is_quantity = matches!(
        (pairs.first(), pairs.get(1)),
        (Some((first, _)), Some((second, _))) if first.is_empty() && has_word(second)
    );
    if amounts.len() >= 2 && leading_is_quantity {
        amounts.remove(0);
        pairs.remove(0);
    }
    let mut label = pairs.first().map_or_else(|| text.clone(), |(label, _)| label.clone());
    let tail = pending.join(" ").trim().to_string();
    if !pairs.is_empty() && has_long_word(&tail) {
        label = format!("{label} {tail}").trim().to_string();
    }
    let label = trim_label(&without_leading_number(&label));
    Info { text, label, amounts, pairs, repaired, maybe_balance: false }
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

fn find_role(keywords: &[(&str, i64)], wanted: &[&str]) -> Option<i64> {
    wanted.iter().find_map(|keyword| keywords.iter().find(|(found, _)| found == keyword).map(|(_, minor)| *minor))
}

fn count_marked(info: &Info) -> usize {
    if CURRENCY_MARKS.iter().any(|mark| info.text.contains(mark)) {
        2
    } else {
        1
    }
}

/// The first amount of each tender keyword.
fn tenders(summary: &Summary) -> Vec<(&'static str, i64)> {
    let mut tender: Vec<(&'static str, i64)> = Vec::new();
    for (keyword, minor) in &summary.tender {
        if !tender.iter().any(|(seen, _)| seen == keyword) {
            tender.push((keyword, *minor));
        }
    }
    tender
}

fn cash_minus_change(tender: &[(&str, i64)]) -> Option<i64> {
    find_role(tender, CASH_KEYWORDS)?.checked_sub(find_role(tender, CHANGE_KEYWORDS)?)
}

fn pick_total(
    summary: &Summary,
    items: &[i64],
    infos: &[Info],
    roles: &[Option<(Role, &'static str)>],
) -> Option<(i64, TotalSource)> {
    let tender = tenders(summary);
    let mut candidates = summary.totals.clone();
    candidates.sort();
    if let Some(paid) = cash_minus_change(&tender) {
        if let Some((_, _, minor)) = candidates.iter().find(|(_, _, minor)| *minor == paid) {
            return Some((*minor, TotalSource::CashMinusChange));
        }
    }
    if let Some((_, _, minor)) = candidates.first() {
        return Some((*minor, TotalSource::Printed));
    }
    if let Some(subtotal) = summary.subtotal {
        let service = summary.service.as_ref().map_or(0, |(_, minor)| *minor);
        let tax = summary.tax.as_ref().map_or(0, |(_, minor)| *minor);
        if let Some(total) = subtotal.checked_add(service).and_then(|sum| sum.checked_add(tax)) {
            return Some((total, TotalSource::Subtotal));
        }
    }
    if let Some(minor) = find_role(&tender, PAYMENT_FALLBACKS) {
        return Some((minor, TotalSource::Payment));
    }
    if !items.is_empty() {
        return checked_sum(items.iter().copied()).map(|sum| (sum, TotalSource::RowsSum));
    }
    let mut counts: Vec<(i64, usize)> = Vec::new();
    let balance_line = |index: usize| matches!(roles.get(index).copied().flatten(), Some((Role::Balance, _)));
    for (index, info) in infos.iter().enumerate() {
        if balance_line(index) {
            continue;
        }
        for amount in info.amounts.iter().filter(|amount| amount.minor > 0) {
            match counts.iter_mut().find(|(minor, _)| *minor == amount.minor) {
                Some((_, count)) => *count = count.saturating_add(count_marked(info)),
                None => counts.push((amount.minor, count_marked(info))),
            }
        }
    }
    counts
        .into_iter()
        .max_by_key(|(minor, count)| (*count, *minor))
        .map(|(minor, _)| (minor, TotalSource::MostFrequent))
}

fn checked_sum(amounts: impl IntoIterator<Item = i64>) -> Option<i64> {
    amounts.into_iter().try_fold(0_i64, i64::checked_add)
}

fn summarize(infos: &[Info], roles: &[Option<(Role, &'static str)>]) -> Summary {
    let mut summary = Summary::default();
    for (index, info) in infos.iter().enumerate() {
        let row_role = roles.get(index).copied().flatten();
        if matches!(row_role, Some((Role::NotTotal | Role::Balance, _))) {
            continue;
        }
        for (label, minor) in &info.pairs {
            let minor = *minor;
            let found = if label.is_empty() { row_role } else { classify(label) };
            let Some((role, keyword)) = found else { continue };
            let label = if label.is_empty() { info.label.clone() } else { label.clone() };
            match role {
                Role::Subtotal if summary.subtotal.is_none() => summary.subtotal = Some(minor),
                Role::Service if summary.service.is_none() && minor > 0 => summary.service = Some((label, minor)),
                Role::Tax if summary.tax.is_none() && minor > 0 => summary.tax = Some((label, minor)),
                Role::Vat => summary.vat.push((keyword, label, minor)),
                Role::Tender => summary.tender.push((keyword, minor)),
                Role::Discount => summary.discounts.push(Discount { label: collapse(&label), amount_minor: minor }),
                Role::Total if minor < 0 => summary.negative_totals.extend(minor.checked_abs()),
                Role::Total if minor > 0 => {
                    let priority = TOTAL_PRIORITY.iter().position(|known| *known == keyword).unwrap_or(usize::MAX);
                    summary.totals.push((priority, index, minor));
                }
                _ => {}
            }
        }
    }
    summary
}

fn purchase_date(rows: &[VisualRow], today: NaiveDate) -> Option<(NaiveDate, usize)> {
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

fn median_score(page: &[crate::input::CleanLine]) -> Option<f64> {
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
    let service = summary.service.as_ref().map_or(0, |(_, minor)| *minor);
    let tax = summary.tax.as_ref().map_or(0, |(_, minor)| *minor);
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
/// column's amounts are credits; a balance column's amounts are dropped (a balance is never an
/// expense, decision 4's statement pages).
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
/// the statement's balance, never the total and never the end of the items (decision 4).
fn demote_statement_summaries(
    rows: &[VisualRow],
    infos: &[Info],
    roles: &mut [Option<(Role, &'static str)>],
    column_left: f64,
    today: NaiveDate,
) {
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
        if total_line && !items_above && dated_below >= MIN_DATED_ROWS {
            if let Some(role) = roles.get_mut(index) {
                *role = Some((Role::Balance, STATEMENT_SUMMARY));
            }
        }
    }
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

/// Parses one OCR page.
pub fn parse(page: &OcrPage, options: &Options) -> Parse {
    let lines = clean(page);
    let exponent = options.exponent;
    let rows = group(&lines);
    let mut infos: Vec<Info> = rows.iter().map(|row| row_info(row, exponent)).collect();
    mark_columns(&rows, &mut infos);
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
    let purchase = purchase_date(&rows, options.today);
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
    demote_statement_summaries(&rows, &infos, &mut roles, column_right - tolerance, options.today);
    let first_summary = roles
        .iter()
        .zip(&infos)
        .position(|(role, info)| matches!(role, Some((Role::Subtotal | Role::Total, _))) && !info.amounts.is_empty())
        .unwrap_or(rows.len());

    let summary = summarize(&infos, &roles);
    let mut items: Vec<Item> = Vec::new();
    let mut debits: Vec<Item> = Vec::new();
    let mut used_name_rows: Vec<usize> = Vec::new();
    for (index, info) in infos.iter().enumerate().take(first_summary) {
        let Some(last) = info.last() else { continue };
        let role = roles.get(index).copied().flatten();
        if role.is_some() || is_header_noise(&info.text) || looks_like_date_and_time(&info.text) {
            continue;
        }
        let credit_word = last.minor > 0 && is_credit_label(&info.label);
        let definite_credit = credit_word && (summary.totals.is_empty() || is_thanks(&info.label));
        let possible_credit = credit_word && !definite_credit;
        if last.right_x < column_right - tolerance || last.credit || definite_credit {
            continue;
        }
        let amount = last.minor;
        if amount < 0 {
            debits.push(Item {
                name: collapse(&info.label),
                amount: amount.checked_abs().unwrap_or(0),
                row: index,
                detail: None,
                quantity: None,
                repaired: info.repaired,
                maybe_balance: info.maybe_balance,
                other_amount: info.maybe_balance.then(|| info.before_last()).flatten(),
                maybe_credit: false,
            });
            continue;
        }
        if amount == 0 {
            continue;
        }
        let quantity_only = is_quantity_only(&info.label);
        let follows_item = index.checked_sub(1).is_some_and(|above| items.last().is_some_and(|item| item.row == above));
        if quantity_only && info.amounts.len() == 1 && follows_item {
            if let Some(item) = items.last_mut().filter(|item| item.detail.is_none()) {
                item.detail = Some(info.text.clone());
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
        let unit = info.before_last().filter(|_| !info.maybe_balance);
        let quantity = unit.and_then(|unit| {
            let count = amount.checked_div(unit)?;
            (unit > 0 && amount.checked_rem(unit)? == 0 && count > 1)
                .then(|| Some(Quantity { milli: u64::try_from(count).ok()?.checked_mul(MILLI)?, unit_minor: unit }))
                .flatten()
        });
        items.push(Item {
            name: collapse(&name),
            amount,
            row: index,
            detail: None,
            quantity,
            repaired: info.repaired,
            maybe_balance: info.maybe_balance,
            other_amount: info.maybe_balance.then(|| info.before_last()).flatten(),
            maybe_credit: possible_credit,
        });
    }
    let list_mode = debits_are_purchases(&summary, items.len(), &debits);
    let mut ambiguous_signs = list_mode && !items.is_empty();
    if list_mode {
        for item in &mut items {
            item.maybe_credit = true;
        }
        items.append(&mut debits);
        items.sort_by_key(|item| item.row);
    } else if summary.totals.is_empty() && !items.is_empty() {
        let mut unmarked: Vec<Item> = debits.into_iter().filter(|debit| !is_credit_label(&debit.name)).collect();
        for debit in &mut unmarked {
            debit.maybe_credit = true;
        }
        ambiguous_signs = !unmarked.is_empty();
        items.append(&mut unmarked);
        items.sort_by_key(|item| item.row);
    }
    let included_amounts: Vec<i64> = items.iter().filter(|item| !item.maybe_credit).map(|item| item.amount).collect();
    let picked = pick_total(&summary, &included_amounts, &infos, &roles);
    let printed_sum = picked.filter(|(_, source)| source.printed()).map(|(minor, _)| minor);
    let every_row_sum = checked_sum(items.iter().map(|item| item.amount));
    if !list_mode && printed_sum.is_some() && every_row_sum == printed_sum {
        for item in &mut items {
            item.maybe_credit = false;
        }
    }
    let total = picked.map(|(minor, _)| minor).filter(|minor| *minor > 0);
    let several = several_receipts(&infos, &roles, column_right - tolerance);
    for item in &mut items {
        if item.quantity.is_none() {
            item.quantity = item.detail.as_deref().and_then(quantity_detail).and_then(|(milli, unit)| {
                Some(Quantity { milli: parse_milli(&milli)?, unit_minor: parse_unit(&unit, exponent)? })
            });
        }
    }
    let printed_total = picked.filter(|(_, source)| source.printed()).map(|(minor, _)| minor);
    let row_dates = item_dates(&mut items, &infos, &rows, options, summary.totals.is_empty());
    let purchase_date = purchase.map(|(date, _)| date);
    let items_sum = checked_sum(items.iter().filter(|item| !item.maybe_credit).map(|item| item.amount));
    let mut out: Vec<Row> = items
        .iter()
        .zip(row_dates.iter().chain(std::iter::repeat(&None)))
        .map(|(item, date)| {
            let part = item
                .quantity
                .map(|quantity| quantity_part(quantity.milli, quantity.unit_minor, exponent, &options.symbol));
            Row {
                kind: RowKind::Item,
                name: item.name.clone(),
                note: row_note(&item.name, part.as_deref()),
                amount_minor: item.amount,
                quantity: item.quantity,
                quantity_matches: item.quantity.and_then(|quantity| quantity_matches(quantity, item.amount)),
                date: date.or(purchase_date),
                included: !item.maybe_credit,
                repaired: item.repaired,
                above_total: printed_total.is_some_and(|total| item.amount > total),
                maybe_balance: item.maybe_balance,
                other_amount_minor: item.other_amount,
                maybe_credit: item.maybe_credit,
            }
        })
        .collect();
    let summary_row = |kind: RowKind, label: &str, minor: i64, included: bool| Row {
        kind,
        name: collapse(label),
        note: collapse(label),
        amount_minor: minor,
        quantity: None,
        quantity_matches: None,
        date: purchase_date,
        included,
        repaired: false,
        above_total: false,
        maybe_balance: false,
        other_amount_minor: None,
        maybe_credit: false,
    };
    if let Some((label, minor)) = &summary.service {
        out.push(summary_row(RowKind::Service, label, *minor, true));
    }
    if let Some((label, minor)) = &summary.tax {
        out.push(summary_row(RowKind::Tax, label, *minor, true));
    }
    let vat_line = summary.vat.iter().find(|(keyword, _, minor)| VAT_AMOUNT_KEYWORDS.contains(keyword) && *minor > 0);
    let vat = match vat_line {
        Some((_, label, minor)) if !items.is_empty() => {
            let printed = picked.is_some_and(|(_, source)| source.printed());
            let status = vat_status(&summary, *minor, items_sum, total.map(|total| (total, printed)), exponent);
            out.push(summary_row(RowKind::Tax, label, *minor, status != VatStatus::Inside));
            status
        }
        Some(_) => VatStatus::Inside,
        None => VatStatus::NotPrinted,
    };
    let first_item_row = items.first().map_or(first_summary, |item| item.row);
    let store = store_name(&rows, &infos, first_item_row, options.today);
    let slip = items.is_empty() && total.is_some();
    if let (true, Some(total)) = (items.is_empty(), total) {
        out = vec![Row {
            kind: RowKind::Item,
            name: store.clone().unwrap_or_default(),
            note: String::new(),
            amount_minor: total,
            quantity: None,
            quantity_matches: None,
            date: purchase_date,
            included: true,
            repaired: false,
            above_total: false,
            maybe_balance: false,
            other_amount_minor: None,
            maybe_credit: false,
        }];
    }
    let rows_sum = checked_sum(out.iter().filter(|row| row.included).map(|row| row.amount_minor));
    let source = picked.map(|(_, source)| source);
    let printed = source.is_some_and(TotalSource::printed);
    let rows_match_total = printed && rows_sum.is_some() && rows_sum == total;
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
    let shared_date = match out.first().and_then(|row| row.date) {
        Some(first) if out.iter().all(|row| row.date == Some(first)) => Some(first),
        _ => None,
    };
    let date = if row_dates.iter().any(Option::is_some) { shared_date } else { purchase_date };
    let time = purchase.and_then(|(_, index)| rows.get(index)).and_then(|row| dates::time(&row.text()));
    Parse {
        rows: out,
        date,
        time,
        store_name: store,
        subtotal_minor: summary.subtotal,
        service_minor: summary.service.as_ref().map(|(_, minor)| *minor),
        tax_minor: summary.tax.as_ref().map(|(_, minor)| *minor),
        vat_minor: vat_line.map(|(_, _, minor)| *minor),
        vat,
        reconciliation: Reconciliation {
            rows_sum_minor: rows_sum,
            total_minor: total,
            total_source: source,
            cash_minus_change_minor: cash_minus_change(&tenders(&summary)),
            rows_match_total,
        },
        discounts: summary.discounts,
        slip,
        problems,
    }
}
