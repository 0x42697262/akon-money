//! Receipt import at the boundary (ADR 0032): the OCR page in, the parsed rows out, the row note,
//! tag suggestions from history, the duplicate check and the atomic save of the reviewed rows.
//! Money crosses as `*_minor` integers; problems are codes.

use chrono::{DateTime, NaiveDate, Utc};
use receipt::currency::Source;
use receipt::parse::{ConfirmationKind, LineReason, Problem, RowFlag, RowKind, TotalSource, VatStatus};
use receipt::{OcrLine, OcrPage, Point};
use store::error::ErrorCode;
use store::models::{
    DuplicateMatch, DuplicateQuery, PayeeTagMode, ReasonPart, SuggestKind, SuggestQuery, SuggestReason, SuggestSource,
    SuggestedTag,
};

use crate::error::FfiError;
use crate::records::{ExpenseRecordOut, NewExpenseInput, RateNeedOut};
use crate::store_object::Store;

const DATE_FORMAT: &str = "%Y-%m-%d";
const TIME_FORMAT: &str = "%H:%M";

#[derive(uniffi::Record)]
pub struct OcrPointInput {
    pub x_px: f64,
    pub y_px: f64,
}

/// One OCR line: text, recognition score (0 to 1) and four corners clockwise from the top left.
#[derive(uniffi::Record)]
pub struct OcrLineInput {
    pub text: String,
    pub score: f64,
    pub corners: Vec<OcrPointInput>,
}

#[derive(uniffi::Record)]
pub struct OcrPageInput {
    pub width: u32,
    pub height: u32,
    pub lines: Vec<OcrLineInput>,
}

impl From<OcrPageInput> for OcrPage {
    fn from(input: OcrPageInput) -> Self {
        Self {
            width: input.width,
            height: input.height,
            lines: input
                .lines
                .into_iter()
                .map(|line| OcrLine {
                    text: line.text,
                    score: line.score,
                    corners: line
                        .corners
                        .into_iter()
                        .map(|point| Point { x_px: point.x_px, y_px: point.y_px })
                        .collect(),
                })
                .collect(),
        }
    }
}

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptRowKindOut {
    Item,
    Tax,
    Service,
}

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptTotalSourceOut {
    Printed,
    CashMinusChange,
    Subtotal,
    Payment,
    RowsSum,
    MostFrequent,
}

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptVatOut {
    NotPrinted,
    Inside,
    Added,
    Unsure,
}

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptProblemOut {
    Unreadable,
    NoRows,
    NoDate,
    RowsDifferFromTotal,
    SeveralReceipts,
    AmbiguousSigns,
    RowsAfterTotal,
    PossibleBalances,
    MoneyReceived,
    TransferFailed,
    NotCompleted,
    UnclearTransaction,
}

/// A single-transaction confirmation (ADR 0032): its rows' notes are a generic word, then the
/// payee as printed (decision 39).
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptConfirmationOut {
    Transfer,
    Payment,
}

/// Why a row is kept unchecked (decision 33): the review shows it flagged for the owner to decide.
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptRowFlagOut {
    AboveTotal,
    MaybeBalance,
    MaybeCredit,
    MaybeSummary,
    MaybeDuplicateLine,
    UnparsedLine,
    VatInside,
    MoneyReceived,
    TransferFailed,
    NotCompleted,
    FractionNotHeld,
}

/// Why a money token on the page is not a row.
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptLineReasonOut {
    Total,
    Subtotal,
    VatBreakdown,
    Tender,
    Credit,
    ItemCount,
    Discount,
    Balance,
    UnitPrice,
    Quantity,
    Points,
    Rounding,
    Zero,
    Repeated,
    Waived,
    StatusBar,
    /// The same purchase in the main currency beside its foreign amount (the row's exact main
    /// amount).
    Converted,
}

/// Why a row is in its currency (decision 53).
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiptCurrencySourceOut {
    /// A code, word or symbol next to the row's own amount.
    Line,
    /// The page names its currency ("Prices in SGD", "Amount (USD)").
    Page,
    /// Every marked amount on the page uses it.
    Rows,
    /// A bare "$" read as the user's most used dollar: unsure, shown amber.
    Dollar,
    /// No mark anywhere: the main currency.
    Main,
}

/// A recognized non-expense amount ("Not used": the owner can still add it as a row).
#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct ReceiptLineOut {
    pub label: String,
    /// Signed as printed: a discount or a debit is negative (`-50000`). A row made from a line
    /// takes the magnitude (`save_expense_drafts` refuses an amount that is not positive).
    pub amount_minor: i64,
    pub reason: ReceiptLineReasonOut,
}

#[derive(uniffi::Record, Debug, Clone, PartialEq)]
pub struct ReceiptRowOut {
    pub kind: ReceiptRowKindOut,
    /// As printed: the item's name, or the tax or service label.
    pub name: String,
    /// The row's own note ("CHKN ADOBO · 2 × ₱195"), before the "note for every row".
    pub note: String,
    pub amount_minor: i64,
    /// Thousandths (2 = 2,000).
    pub quantity_milli: Option<i64>,
    pub unit_price_minor: Option<i64>,
    pub quantity_matches: Option<bool>,
    /// `YYYY-MM-DD` as printed, or `None` ("no date found": the review uses today).
    pub date: Option<String>,
    /// Saved by default: true exactly when `flags` is empty (decision 33).
    pub included: bool,
    pub repaired: bool,
    /// Why the parser is unsure; empty for a confident row.
    pub flags: Vec<ReceiptRowFlagOut>,
    /// The currency `amount_minor` is in (decision 53).
    pub currency_code: String,
    pub currency_source: ReceiptCurrencySourceOut,
    /// A guess to check (shown amber): a bare "$", or a currency taken from the other rows on a
    /// page with other unmarked amounts.
    pub currency_unsure: bool,
    /// The same purchase printed in the main currency: the row's exact main amount.
    pub main_amount_minor: Option<i64>,
    /// The manual rate that converts `amount_minor` to exactly `main_amount_minor`, for the save.
    pub exact_rate: Option<String>,
}

#[derive(uniffi::Record, Debug, Clone, PartialEq)]
pub struct ReceiptDiscountOut {
    pub label: String,
    pub amount_minor: i64,
}

#[derive(uniffi::Record, Debug, Clone, PartialEq)]
pub struct ReceiptParseOut {
    pub rows: Vec<ReceiptRowOut>,
    /// The page's currency: totals, charges and lines are in it.
    pub currency_code: String,
    pub date: Option<String>,
    /// `HH:MM` (24 h) printed with the date.
    pub time: Option<String>,
    pub store_name: Option<String>,
    pub total_minor: Option<i64>,
    pub total_source: Option<ReceiptTotalSourceOut>,
    /// A total line was printed, so the review shows the reconciliation.
    pub total_printed: bool,
    pub rows_sum_minor: Option<i64>,
    pub rows_match_total: bool,
    pub cash_minus_change_minor: Option<i64>,
    pub subtotal_minor: Option<i64>,
    pub service_minor: Option<i64>,
    pub tax_minor: Option<i64>,
    pub vat_minor: Option<i64>,
    pub vat: ReceiptVatOut,
    /// The discount lines among `lines` (decision 13: seen, ignored).
    pub discounts: Vec<ReceiptDiscountOut>,
    /// Every money token that is not a row, with its reason ("Not used").
    pub lines: Vec<ReceiptLineOut>,
    pub slip: bool,
    /// The page is a bank or e-wallet confirmation of one transfer or payment.
    pub confirmation: Option<ReceiptConfirmationOut>,
    /// A confirmation's payee or biller as printed; never an account, a reference or a bank.
    pub payee: Option<String>,
    pub problems: Vec<ReceiptProblemOut>,
    /// The currencies and days whose stored rate decides a pair on this page (decision 53): the
    /// app may fetch them and read the page again.
    pub rate_needs: Vec<RateNeedOut>,
}

fn kind_out(kind: RowKind) -> ReceiptRowKindOut {
    match kind {
        RowKind::Item => ReceiptRowKindOut::Item,
        RowKind::Tax => ReceiptRowKindOut::Tax,
        RowKind::Service => ReceiptRowKindOut::Service,
    }
}

fn source_out(source: TotalSource) -> ReceiptTotalSourceOut {
    match source {
        TotalSource::Printed => ReceiptTotalSourceOut::Printed,
        TotalSource::CashMinusChange => ReceiptTotalSourceOut::CashMinusChange,
        TotalSource::Subtotal => ReceiptTotalSourceOut::Subtotal,
        TotalSource::Payment => ReceiptTotalSourceOut::Payment,
        TotalSource::RowsSum => ReceiptTotalSourceOut::RowsSum,
        TotalSource::MostFrequent => ReceiptTotalSourceOut::MostFrequent,
    }
}

fn vat_out(vat: VatStatus) -> ReceiptVatOut {
    match vat {
        VatStatus::NotPrinted => ReceiptVatOut::NotPrinted,
        VatStatus::Inside => ReceiptVatOut::Inside,
        VatStatus::Added => ReceiptVatOut::Added,
        VatStatus::Unsure => ReceiptVatOut::Unsure,
    }
}

fn flag_out(flag: RowFlag) -> ReceiptRowFlagOut {
    match flag {
        RowFlag::AboveTotal => ReceiptRowFlagOut::AboveTotal,
        RowFlag::MaybeBalance => ReceiptRowFlagOut::MaybeBalance,
        RowFlag::MaybeCredit => ReceiptRowFlagOut::MaybeCredit,
        RowFlag::MaybeSummary => ReceiptRowFlagOut::MaybeSummary,
        RowFlag::MaybeDuplicateLine => ReceiptRowFlagOut::MaybeDuplicateLine,
        RowFlag::UnparsedLine => ReceiptRowFlagOut::UnparsedLine,
        RowFlag::VatInside => ReceiptRowFlagOut::VatInside,
        RowFlag::MoneyReceived => ReceiptRowFlagOut::MoneyReceived,
        RowFlag::TransferFailed => ReceiptRowFlagOut::TransferFailed,
        RowFlag::NotCompleted => ReceiptRowFlagOut::NotCompleted,
        RowFlag::FractionNotHeld => ReceiptRowFlagOut::FractionNotHeld,
    }
}

fn reason_out(reason: LineReason) -> ReceiptLineReasonOut {
    match reason {
        LineReason::Total => ReceiptLineReasonOut::Total,
        LineReason::Subtotal => ReceiptLineReasonOut::Subtotal,
        LineReason::VatBreakdown => ReceiptLineReasonOut::VatBreakdown,
        LineReason::Tender => ReceiptLineReasonOut::Tender,
        LineReason::Credit => ReceiptLineReasonOut::Credit,
        LineReason::ItemCount => ReceiptLineReasonOut::ItemCount,
        LineReason::Discount => ReceiptLineReasonOut::Discount,
        LineReason::Balance => ReceiptLineReasonOut::Balance,
        LineReason::UnitPrice => ReceiptLineReasonOut::UnitPrice,
        LineReason::Quantity => ReceiptLineReasonOut::Quantity,
        LineReason::Points => ReceiptLineReasonOut::Points,
        LineReason::Rounding => ReceiptLineReasonOut::Rounding,
        LineReason::Zero => ReceiptLineReasonOut::Zero,
        LineReason::Repeated => ReceiptLineReasonOut::Repeated,
        LineReason::Waived => ReceiptLineReasonOut::Waived,
        LineReason::StatusBar => ReceiptLineReasonOut::StatusBar,
        LineReason::Converted => ReceiptLineReasonOut::Converted,
    }
}

fn source_of(source: Source) -> ReceiptCurrencySourceOut {
    match source {
        Source::Line => ReceiptCurrencySourceOut::Line,
        Source::Page => ReceiptCurrencySourceOut::Page,
        Source::Rows => ReceiptCurrencySourceOut::Rows,
        Source::Dollar => ReceiptCurrencySourceOut::Dollar,
        Source::Main => ReceiptCurrencySourceOut::Main,
    }
}

/// The rate that turns a row's amount into its printed main amount exactly.
fn exact_rate_of(amount_minor: i64, code: &str, main_minor: i64, main: &store::currency::Currency) -> Option<String> {
    let currency = store::currency::lookup(code)?;
    store::expression::exact_rate(
        u64::try_from(amount_minor).ok()?,
        currency.exponent,
        u64::try_from(main_minor).ok()?,
        main.exponent,
    )
}

fn problem_out(problem: Problem) -> ReceiptProblemOut {
    match problem {
        Problem::Unreadable => ReceiptProblemOut::Unreadable,
        Problem::NoRows => ReceiptProblemOut::NoRows,
        Problem::NoDate => ReceiptProblemOut::NoDate,
        Problem::RowsDifferFromTotal => ReceiptProblemOut::RowsDifferFromTotal,
        Problem::SeveralReceipts => ReceiptProblemOut::SeveralReceipts,
        Problem::AmbiguousSigns => ReceiptProblemOut::AmbiguousSigns,
        Problem::RowsAfterTotal => ReceiptProblemOut::RowsAfterTotal,
        Problem::PossibleBalances => ReceiptProblemOut::PossibleBalances,
        Problem::MoneyReceived => ReceiptProblemOut::MoneyReceived,
        Problem::TransferFailed => ReceiptProblemOut::TransferFailed,
        Problem::NotCompleted => ReceiptProblemOut::NotCompleted,
        Problem::UnclearTransaction => ReceiptProblemOut::UnclearTransaction,
    }
}

fn confirmation_out(kind: ConfirmationKind) -> ReceiptConfirmationOut {
    match kind {
        ConfirmationKind::Transfer => ReceiptConfirmationOut::Transfer,
        ConfirmationKind::Payment => ReceiptConfirmationOut::Payment,
    }
}

fn day(date: NaiveDate) -> String {
    date.format(DATE_FORMAT).to_string()
}

fn into_out(parsed: receipt::Parse, main: &store::currency::Currency) -> ReceiptParseOut {
    let reconciliation = parsed.reconciliation;
    ReceiptParseOut {
        rows: parsed
            .rows
            .into_iter()
            .map(|row| ReceiptRowOut {
                kind: kind_out(row.kind),
                name: row.name,
                note: row.note,
                amount_minor: row.amount_minor,
                quantity_milli: row.quantity.and_then(|quantity| i64::try_from(quantity.milli).ok()),
                unit_price_minor: row.quantity.map(|quantity| quantity.unit_minor),
                quantity_matches: row.quantity_matches,
                date: row.date.map(day),
                included: row.included,
                repaired: row.repaired,
                flags: row.flags.into_iter().map(flag_out).collect(),
                exact_rate: row
                    .main_minor
                    .and_then(|main_minor| exact_rate_of(row.amount_minor, &row.currency.code, main_minor, main)),
                main_amount_minor: row.main_minor,
                currency_source: source_of(row.currency.source),
                currency_unsure: row.currency.unsure,
                currency_code: row.currency.code,
            })
            .collect(),
        currency_code: parsed.currency.clone(),
        date: parsed.date.map(day),
        time: parsed.time.map(|time| time.format(TIME_FORMAT).to_string()),
        store_name: parsed.store_name,
        total_minor: reconciliation.total_minor,
        total_source: reconciliation.total_source.map(source_out),
        total_printed: reconciliation.total_source.is_some_and(TotalSource::printed),
        rows_sum_minor: reconciliation.rows_sum_minor,
        rows_match_total: reconciliation.rows_match_total,
        cash_minus_change_minor: reconciliation.cash_minus_change_minor,
        subtotal_minor: parsed.subtotal_minor,
        service_minor: parsed.service_minor,
        tax_minor: parsed.tax_minor,
        vat_minor: parsed.vat_minor,
        vat: vat_out(parsed.vat),
        discounts: parsed
            .discounts
            .into_iter()
            .map(|discount| ReceiptDiscountOut { label: discount.label, amount_minor: discount.amount_minor })
            .collect(),
        slip: parsed.slip,
        confirmation: parsed.confirmation.map(|confirmation| confirmation_out(confirmation.kind)),
        payee: parsed.payee.clone(),
        lines: parsed
            .lines
            .into_iter()
            .map(|line| ReceiptLineOut {
                label: line.label,
                amount_minor: line.amount_minor,
                reason: reason_out(line.reason),
            })
            .collect(),
        problems: parsed.problems.into_iter().map(problem_out).collect(),
        rate_needs: parsed
            .rate_needs
            .into_iter()
            .map(|need| RateNeedOut { from_code: need.code, rate_date: day(need.date) })
            .collect(),
    }
}

/// Parses `page` for a purchase made on or before `today`; an unmarked amount is in the main
/// currency `currency_code`, a bare "$" in `dollar_code` (the user's most used dollar).
pub fn parse_on(
    page: OcrPageInput,
    today: NaiveDate,
    currency_code: &str,
    dollar_code: &str,
) -> Result<ReceiptParseOut, FfiError> {
    let (parsed, currency) = parse_with(&page.into(), today, currency_code, dollar_code, Vec::new())?;
    Ok(into_out(parsed, currency))
}

fn parse_with(
    page: &OcrPage,
    today: NaiveDate,
    currency_code: &str,
    dollar_code: &str,
    day_rates: Vec<receipt::parse::DayRate>,
) -> Result<(receipt::Parse, &'static store::currency::Currency), FfiError> {
    let currency = store::currency::lookup(currency_code)
        .ok_or_else(|| FfiError::invalid(ErrorCode::UnknownCurrency { code: currency_code.to_string() }))?;
    let options = receipt::Options {
        today,
        exponent: currency.exponent,
        symbol: currency.symbol.to_string(),
        currency: currency.code.to_string(),
        dollar: dollar_code.to_string(),
        day_rates,
    };
    Ok((receipt::parse(page, &options), currency))
}

/// The store's day rates for the pairs a first reading found (decision 53, rule 2).
fn day_rates_for(
    conn: &rusqlite::Connection,
    needs: &[receipt::parse::RateNeed],
    main: &str,
) -> Result<Vec<receipt::parse::DayRate>, FfiError> {
    let mut rates = Vec::new();
    for need in needs {
        if let Some(stored) = store::read::currency::day_rate(conn, &need.code, main, &day(need.date))? {
            rates.push(receipt::parse::DayRate { code: need.code.clone(), date: need.date, rate: stored.rate });
        }
    }
    Ok(rates)
}

#[allow(clippy::disallowed_methods)]
fn now() -> DateTime<Utc> {
    Utc::now()
}

/// The rows of a photo or screenshot of expenses, read from its OCR lines. Dates in the future
/// of today in `zone_id` are misreads. An unmarked amount is in the main currency
/// `currency_code`; a bare "$" is `dollar_code` (`Store::most_used_dollar`), marked unsure.
#[uniffi::export]
pub fn parse_receipt(
    page: OcrPageInput,
    zone_id: String,
    currency_code: String,
    dollar_code: String,
) -> Result<ReceiptParseOut, FfiError> {
    let zone = zone::DeviceZone::parse(&zone_id)
        .ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: zone_id.clone() }))?;
    let today = zone
        .local_date(&now().to_rfc3339())
        .ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: zone_id.clone() }))?;
    parse_on(page, today, &currency_code, &dollar_code)
}

/// The dollars a bare "$" may be, in the order the review's menu lists them.
#[uniffi::export]
pub fn dollar_currencies() -> Vec<String> {
    receipt::currency::DOLLARS.iter().map(|code| (*code).to_string()).collect()
}

#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct ReceiptNoteOut {
    pub text: String,
    /// The row's part was shortened with "…" ("note shortened").
    pub shortened: bool,
    /// False only when the shared note alone leaves no room (see `receipt_shared_note_max_chars`).
    pub fits: bool,
}

/// The note a reviewed row saves: the "note for every row", then the row's own note, the row's
/// part shortened with "…" to fit the 64 characters (decision 27).
#[uniffi::export]
pub fn receipt_note(shared_note: String, row_note: String) -> ReceiptNoteOut {
    let composed = receipt::note::compose(&shared_note, &row_note);
    ReceiptNoteOut { text: composed.text, shortened: composed.shortened, fits: composed.fits }
}

/// How many of a payee's latest tagged expenses decide its usual tags (decision 50).
#[uniffi::export]
pub fn payee_usual_window() -> u32 {
    u32::try_from(store::read::tag_suggestions::USUAL_WINDOW).unwrap_or(u32::MAX)
}

/// The longest "note for every row" that leaves room for every row's note.
#[uniffi::export]
pub fn receipt_shared_note_max_chars() -> u32 {
    u32::try_from(receipt::note::MAX_SHARED_NOTE_CHARS).unwrap_or(u32::MAX)
}

/// One included row of the review: its amount and currency, and how it reaches the main
/// currency.
#[derive(uniffi::Record)]
pub struct ReviewAmountInput {
    pub amount_minor: i64,
    pub currency_code: String,
    /// The row's rate to the main currency (ignored for a main-currency row).
    pub rate: Option<String>,
    /// The printed main amount (it wins over `rate`).
    pub main_amount_minor: Option<i64>,
}

/// One currency's sum.
#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct ReviewCurrencySumOut {
    pub currency_code: String,
    /// `None` when the sum does not fit.
    pub sum_minor: Option<i64>,
}

/// The review's live sums: the header, the reconciliation line and the save button.
#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct ReviewTotalsOut {
    pub count: u32,
    /// The rows in the page's currency; `None` when the sum does not fit.
    pub sum_minor: Option<i64>,
    /// Rows in another currency, not in `sum_minor`.
    pub other_currency_count: u32,
    /// `sum_minor` minus the printed total (signed), when a total was printed.
    pub difference_minor: Option<i64>,
    pub matches_total: bool,
    /// Each currency's sum, in the order the rows first use it (the header: "$15.49 + ₱245.00").
    pub by_currency: Vec<ReviewCurrencySumOut>,
    /// Every row in the main currency ("≈ ₱1,234.00"); `None` while a row has no rate.
    pub main_minor: Option<i64>,
    /// Each row in the main currency, in the order given; `None` for a row without a rate.
    pub row_main_minor: Vec<Option<i64>>,
}

/// A row's amount in the main currency: itself, its printed main amount, or converted at its
/// rate (rounded once, half away from zero).
fn main_of(row: &ReviewAmountInput, main: Option<&store::currency::Currency>) -> Option<i64> {
    let main = main?;
    let currency = store::currency::lookup(&row.currency_code)?;
    if currency.code == main.code {
        return Some(row.amount_minor);
    }
    if let Some(printed) = row.main_amount_minor {
        return Some(printed);
    }
    let amount = u64::try_from(row.amount_minor).ok()?;
    let converted = store::expression::convert(amount, currency.exponent, row.rate.as_deref()?, main.exponent).ok()?;
    i64::try_from(converted).ok()
}

/// The included rows' total in the page's `currency_code` and the difference from a printed
/// total, each currency's sum, and the rows in the main currency `main_code` (decision 53).
#[uniffi::export]
pub fn receipt_review_totals(
    rows: Vec<ReviewAmountInput>,
    currency_code: String,
    main_code: String,
    printed_total_minor: Option<i64>,
) -> ReviewTotalsOut {
    let main = store::currency::lookup(&main_code);
    let row_main: Vec<Option<i64>> = rows.iter().map(|row| main_of(row, main)).collect();
    let amounts: Vec<receipt::review::Amount> = rows
        .into_iter()
        .zip(&row_main)
        .map(|(row, main_minor)| receipt::review::Amount {
            amount_minor: row.amount_minor,
            currency_code: row.currency_code,
            main_minor: *main_minor,
        })
        .collect();
    let totals = receipt::review::totals(&amounts, &currency_code, printed_total_minor);
    ReviewTotalsOut {
        count: totals.count,
        sum_minor: totals.sum_minor,
        other_currency_count: totals.other_currency_rows,
        difference_minor: totals.difference_minor,
        matches_total: totals.matches_total,
        by_currency: totals
            .by_currency
            .into_iter()
            .map(|sum| ReviewCurrencySumOut { currency_code: sum.currency_code, sum_minor: sum.sum_minor })
            .collect(),
        main_minor: totals.main_minor,
        row_main_minor: row_main,
    }
}

/// What a payee's history suggests (decision 50): the setting `akon-money:payee-tag-mode:v1`.
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum PayeeTagModeInput {
    UsualTags,
    MostUsedTag,
    MostCommonSet,
}

impl From<PayeeTagModeInput> for PayeeTagMode {
    fn from(input: PayeeTagModeInput) -> Self {
        match input {
            PayeeTagModeInput::UsualTags => Self::UsualTags,
            PayeeTagModeInput::MostUsedTag => Self::MostUsedTag,
            PayeeTagModeInput::MostCommonSet => Self::MostCommonSet,
        }
    }
}

/// What a row is to the tag suggestions (decision 45).
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum SuggestKindInput {
    Item,
    /// A confirmation's fee row.
    Fee,
    Tax,
    /// A receipt's service charge.
    Service,
}

/// One row or note to suggest tags for: the note, a scan's payee, the row kind.
#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct SuggestQueryInput {
    pub note: String,
    pub payee: Option<String>,
    pub kind: SuggestKindInput,
    /// The expense being edited, left out of the memory.
    pub exclude_expense_id: Option<i64>,
    pub source: SuggestSourceInput,
}

/// Which entry path asks (decision 67): only the editor's whole note part stands in for a payee.
#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum SuggestSourceInput {
    Scan,
    Editor,
}

/// Why a tag is suggested: a code with its values; Kotlin builds the sentence.
#[derive(uniffi::Enum, Debug, Clone, PartialEq, Eq)]
pub enum SuggestReasonOut {
    TagName,
    /// `set`: one tag of a set that goes together, used `count` times.
    LearnedPayee {
        payee: String,
        count: u32,
        set: bool,
    },
    LearnedPayeeFee {
        payee: String,
        count: u32,
        set: bool,
    },
    /// `date` is `YYYY-MM-DD` in the device zone.
    SameItem {
        date: String,
    },
    Similar {
        note: String,
    },
    Store,
    /// Decision 67: a named tag with its companions and the payee's other learned tags; every
    /// tag of the group carries the same parts.
    Merged {
        parts: Vec<ReasonPartOut>,
    },
}

/// One part of a merged reason, in order.
#[derive(uniffi::Enum, Debug, Clone, PartialEq, Eq)]
pub enum ReasonPartOut {
    /// "your tag name".
    TagName,
    /// "usually with CC Payment": the companions' names.
    Companions {
        tags: Vec<String>,
    },
    LearnedPayee {
        payee: String,
        count: u32,
        set: bool,
    },
}

impl From<ReasonPart> for ReasonPartOut {
    fn from(part: ReasonPart) -> Self {
        match part {
            ReasonPart::TagName => Self::TagName,
            ReasonPart::Companions { tags } => Self::Companions { tags },
            ReasonPart::LearnedPayee { payee, count, set } => Self::LearnedPayee { payee, count, set },
        }
    }
}

#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct SuggestedTagOut {
    pub tag_id: i64,
    pub reason: SuggestReasonOut,
}

impl From<SuggestQueryInput> for SuggestQuery {
    fn from(input: SuggestQueryInput) -> Self {
        Self {
            note: input.note,
            payee: input.payee,
            exclude_expense_id: input.exclude_expense_id,
            source: match input.source {
                SuggestSourceInput::Scan => SuggestSource::Scan,
                SuggestSourceInput::Editor => SuggestSource::Editor,
            },
            kind: match input.kind {
                SuggestKindInput::Item => SuggestKind::Item,
                SuggestKindInput::Fee => SuggestKind::Fee,
                SuggestKindInput::Tax => SuggestKind::Tax,
                SuggestKindInput::Service => SuggestKind::Service,
            },
        }
    }
}

impl From<SuggestedTag> for SuggestedTagOut {
    fn from(found: SuggestedTag) -> Self {
        Self {
            tag_id: found.tag_id,
            reason: match found.reason {
                SuggestReason::TagName => SuggestReasonOut::TagName,
                SuggestReason::LearnedPayee { payee, count, set } => {
                    SuggestReasonOut::LearnedPayee { payee, count, set }
                }
                SuggestReason::LearnedPayeeFee { payee, count, set } => {
                    SuggestReasonOut::LearnedPayeeFee { payee, count, set }
                }
                SuggestReason::SameItem { date } => {
                    SuggestReasonOut::SameItem { date: date.format(DATE_FORMAT).to_string() }
                }
                SuggestReason::Similar { note } => SuggestReasonOut::Similar { note },
                SuggestReason::Store => SuggestReasonOut::Store,
                SuggestReason::Merged { parts } => {
                    SuggestReasonOut::Merged { parts: parts.into_iter().map(ReasonPartOut::from).collect() }
                }
            },
        }
    }
}

#[derive(uniffi::Record)]
pub struct DuplicateQueryInput {
    pub amount_minor: i64,
    /// `None` is the main currency.
    pub currency_code: Option<String>,
    /// The row's date (`YYYY-MM-DD`) or instant, as it would be saved.
    pub spent_at: String,
    /// The row's own note, without the "note for every row".
    pub note: String,
    /// The "note for every row" (its words never make two notes agree).
    pub shared_note: Option<String>,
}

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum DuplicateMatchOut {
    /// The item words agree.
    Likely,
    /// No item words to compare: same amount and a close date only.
    Possible,
}

/// A row of a batch of photos that looks like a row of an earlier photo of the same batch.
#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct BatchDuplicateOut {
    pub row_index: u32,
    pub matched: DuplicateMatchOut,
    pub earlier_row: u32,
}

/// How readable a page is by the blurry rule: its median line score and the score below which it
/// is too blurry.
#[derive(uniffi::Record, Debug, Clone, PartialEq)]
pub struct ReceiptReadabilityOut {
    pub median: Option<f64>,
    pub minimum: f64,
}

/// The readability of a page (the Technical progress detail of a blurry photo).
#[uniffi::export]
pub fn receipt_readability(page: OcrPageInput) -> ReceiptReadabilityOut {
    let page: OcrPage = page.into();
    let found = receipt::parse::readability(&page);
    ReceiptReadabilityOut { median: found.median, minimum: found.minimum }
}

#[derive(uniffi::Record)]
pub struct ReceiptDuplicateOut {
    pub row_index: u32,
    pub matched: DuplicateMatchOut,
    pub expense: ExpenseRecordOut,
}

fn match_out(matched: DuplicateMatch) -> DuplicateMatchOut {
    match matched {
        DuplicateMatch::Likely => DuplicateMatchOut::Likely,
        DuplicateMatch::Possible => DuplicateMatchOut::Possible,
    }
}

fn duplicate_queries(rows: Vec<DuplicateQueryInput>) -> Result<Vec<DuplicateQuery>, FfiError> {
    rows.into_iter()
        .map(|row| {
            let amount_minor = u64::try_from(row.amount_minor)
                .ok()
                .filter(|amount| *amount > 0)
                .ok_or_else(|| FfiError::invalid(ErrorCode::AmountNotPositive))?;
            Ok(DuplicateQuery {
                amount_minor,
                currency_code: row.currency_code,
                spent_at: row.spent_at,
                note: row.note,
                shared_note: row.shared_note,
            })
        })
        .collect()
}

pub(crate) fn zone_of(zone_id: &str) -> Result<zone::DeviceZone, FfiError> {
    zone::DeviceZone::parse(zone_id)
        .ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: zone_id.to_string() }))
}

#[uniffi::export]
impl Store {
    /// The rows of a photo or screenshot of expenses in the main currency, with a bare "$" read
    /// as the most used dollar and each pair decided by the stored rate of its day (decision 53):
    /// a first reading finds the pairs, a second one uses their rates.
    pub fn read_receipt(&self, page: OcrPageInput, zone_id: String) -> Result<ReceiptParseOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let today = zone
            .local_date(&now().to_rfc3339())
            .ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: zone_id.clone() }))?;
        let conn = self.conn()?;
        let main = store::write::currency::main_currency(&conn)?.code;
        let dollar = store::read::currency::most_used_dollar(&conn)?;
        let page: OcrPage = page.into();
        let (first, currency) = parse_with(&page, today, main, &dollar, Vec::new())?;
        if first.rate_needs.is_empty() {
            return Ok(into_out(first, currency));
        }
        let rates = day_rates_for(&conn, &first.rate_needs, main)?;
        if rates.is_empty() {
            return Ok(into_out(first, currency));
        }
        let (second, currency) = parse_with(&page, today, main, &dollar, rates)?;
        Ok(into_out(second, currency))
    }

    /// The one tag-suggestion core (decision 48) for every entry path: for each query, at most
    /// `limit` tags (never cutting a payee's set), best first, each with its reason; `store_name` is the receipt's "note for
    /// every row". `payee_mode` says what a payee's history suggests (decision 50). The index is
    /// kept between calls and rebuilt after any write.
    pub fn suggest_tags(
        &self,
        queries: Vec<SuggestQueryInput>,
        store_name: Option<String>,
        zone_id: String,
        limit: u32,
        payee_mode: PayeeTagModeInput,
    ) -> Result<Vec<Vec<SuggestedTagOut>>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let queries: Vec<SuggestQuery> = queries.into_iter().map(SuggestQuery::from).collect();
        let found = self.suggest_with(&queries, store_name.as_deref(), &zone, payee_mode.into())?;
        let limit = usize::try_from(limit).unwrap_or(usize::MAX);
        Ok(found
            .into_iter()
            .map(|row| {
                store::read::tag_suggestions::limited(row, limit).into_iter().map(SuggestedTagOut::from).collect()
            })
            .collect())
    }

    /// The rows that look already added (same amount and currency, a date within one day; likely
    /// when the item words agree, possible when there are none to compare), each with the expense
    /// it looks like. An amount of 0 or less is `AmountNotPositive`.
    pub fn find_duplicates(
        &self,
        rows: Vec<DuplicateQueryInput>,
        zone_id: String,
    ) -> Result<Vec<ReceiptDuplicateOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let main = store::write::currency::main_currency(&conn)?.code;
        let queries = duplicate_queries(rows)?;
        Ok(store::read::receipt_matches::duplicates(&conn, &queries, &zone)?
            .into_iter()
            .map(|duplicate| ReceiptDuplicateOut {
                row_index: u32::try_from(duplicate.row_index).unwrap_or(u32::MAX),
                matched: match_out(duplicate.matched),
                expense: ExpenseRecordOut::in_zone(duplicate.expense, &zone, main),
            })
            .collect())
    }

    /// The rows of a batch of photos that look like a row of an earlier photo of the same batch
    /// (`photos[i]` is row i's photo; rows without a photo are never matched), by the same rule as
    /// [`Store::find_duplicates`]; only an earlier row with `candidates[i]` (it will be saved) is
    /// matched. An amount of 0 or less is `AmountNotPositive`.
    pub fn find_duplicates_in_batch(
        &self,
        rows: Vec<DuplicateQueryInput>,
        photos: Vec<u32>,
        candidates: Vec<bool>,
        zone_id: String,
    ) -> Result<Vec<BatchDuplicateOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let main = store::write::currency::main_currency(&conn)?.code;
        let queries = duplicate_queries(rows)?;
        Ok(store::read::receipt_matches::within_batch(&queries, &photos, &candidates, main, &zone)?
            .into_iter()
            .map(|duplicate| BatchDuplicateOut {
                row_index: u32::try_from(duplicate.row_index).unwrap_or(u32::MAX),
                matched: match_out(duplicate.matched),
                earlier_row: u32::try_from(duplicate.earlier_row).unwrap_or(u32::MAX),
            })
            .collect())
    }

    /// Saves every reviewed row in one transaction, each through the normal create path: all or
    /// nothing (decision 6).
    pub fn save_expense_drafts(
        &self,
        drafts: Vec<NewExpenseInput>,
        zone_id: String,
    ) -> Result<Vec<ExpenseRecordOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        let main = store::write::currency::main_currency(&conn)?.code;
        let rows: Vec<store::models::NewExpense> = drafts.into_iter().map(Into::into).collect();
        Ok(store::write::expenses::create_many(&mut conn, &rows, now())?
            .into_iter()
            .map(|record| ExpenseRecordOut::in_zone(record, &zone, main))
            .collect())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn line(text: &str, row: usize, left: f64) -> OcrLineInput {
        let top = 60.0 + 44.0 * row as f64;
        let right = left + 18.0 * text.chars().count() as f64;
        let corner = |x_px: f64, y_px: f64| OcrPointInput { x_px, y_px };
        OcrLineInput {
            text: text.into(),
            score: 0.97,
            corners: vec![corner(left, top), corner(right, top), corner(right, top + 30.0), corner(left, top + 30.0)],
        }
    }

    #[test]
    fn dates_and_times_cross_as_iso_text() {
        let page = OcrPageInput {
            width: 800,
            height: 300,
            lines: vec![
                line("12/28/2026 07:45 PM", 0, 40.0),
                line("HALO-HALO", 1, 40.0),
                line("120.00", 1, 652.0),
                line("TOTAL", 2, 40.0),
                line("120.00", 2, 652.0),
            ],
        };
        let parsed = parse_on(page, NaiveDate::from_ymd_opt(2026, 12, 30).unwrap(), "PHP", "USD").unwrap();
        assert_eq!((parsed.date.as_deref(), parsed.time.as_deref()), (Some("2026-12-28"), Some("19:45")));
        assert_eq!(parsed.rows[0].date.as_deref(), Some("2026-12-28"));
        assert!(parsed.problems.is_empty());
    }

    #[test]
    fn every_flag_reason_and_problem_crosses_as_its_own_variant() {
        let flags = [
            RowFlag::AboveTotal,
            RowFlag::MaybeBalance,
            RowFlag::MaybeCredit,
            RowFlag::MaybeSummary,
            RowFlag::MaybeDuplicateLine,
            RowFlag::UnparsedLine,
            RowFlag::VatInside,
            RowFlag::MoneyReceived,
            RowFlag::TransferFailed,
            RowFlag::NotCompleted,
            RowFlag::FractionNotHeld,
        ];
        let reasons = [
            LineReason::Total,
            LineReason::Subtotal,
            LineReason::VatBreakdown,
            LineReason::Tender,
            LineReason::Credit,
            LineReason::ItemCount,
            LineReason::Discount,
            LineReason::Balance,
            LineReason::UnitPrice,
            LineReason::Quantity,
            LineReason::Points,
            LineReason::Rounding,
            LineReason::Zero,
            LineReason::Repeated,
            LineReason::Waived,
            LineReason::StatusBar,
            LineReason::Converted,
        ];
        let problems = [
            Problem::Unreadable,
            Problem::NoRows,
            Problem::NoDate,
            Problem::RowsDifferFromTotal,
            Problem::SeveralReceipts,
            Problem::AmbiguousSigns,
            Problem::RowsAfterTotal,
            Problem::PossibleBalances,
            Problem::MoneyReceived,
            Problem::TransferFailed,
            Problem::NotCompleted,
            Problem::UnclearTransaction,
        ];
        for flag in flags {
            assert_eq!(format!("{:?}", flag_out(flag)), format!("{flag:?}"));
        }
        for reason in reasons {
            assert_eq!(format!("{:?}", reason_out(reason)), format!("{reason:?}"));
        }
        for problem in problems {
            assert_eq!(format!("{:?}", problem_out(problem)), format!("{problem:?}"));
        }
        let distinct = |names: Vec<String>| names.iter().collect::<std::collections::BTreeSet<_>>().len();
        assert_eq!(distinct(flags.iter().map(|flag| format!("{:?}", flag_out(*flag))).collect()), flags.len());
        assert_eq!(
            distinct(reasons.iter().map(|reason| format!("{:?}", reason_out(*reason))).collect()),
            reasons.len()
        );
        assert_eq!(
            distinct(problems.iter().map(|problem| format!("{:?}", problem_out(*problem))).collect()),
            problems.len()
        );
    }

    fn row(amount_minor: i64, code: &str) -> ReviewAmountInput {
        ReviewAmountInput { amount_minor, currency_code: code.into(), rate: None, main_amount_minor: None }
    }

    #[test]
    fn review_totals_cross_with_the_difference_signed() {
        let totals = receipt_review_totals(
            vec![row(123_400, "PHP"), row(1_000, "USD")],
            "PHP".into(),
            "PHP".into(),
            Some(121_400),
        );
        assert_eq!(
            totals,
            ReviewTotalsOut {
                count: 2,
                sum_minor: Some(123_400),
                other_currency_count: 1,
                difference_minor: Some(2_000),
                matches_total: false,
                by_currency: vec![
                    ReviewCurrencySumOut { currency_code: "PHP".into(), sum_minor: Some(123_400) },
                    ReviewCurrencySumOut { currency_code: "USD".into(), sum_minor: Some(1_000) },
                ],
                main_minor: None,
                row_main_minor: vec![Some(123_400), None],
            }
        );
    }

    #[test]
    fn review_totals_convert_each_row_in_rust_and_a_printed_main_amount_wins() {
        let rated = |amount_minor: i64, code: &str, rate: &str| ReviewAmountInput {
            rate: Some(rate.into()),
            ..row(amount_minor, code)
        };
        let printed = ReviewAmountInput { main_amount_minor: Some(89_900), ..rated(1_549, "USD", "58.15") };
        let totals = receipt_review_totals(
            vec![row(24_500, "PHP"), printed, rated(1_200, "JPY", "0.372"), rated(11_800, "EUR", "63.10")],
            "PHP".into(),
            "PHP".into(),
            None,
        );
        assert_eq!(totals.row_main_minor, [Some(24_500), Some(89_900), Some(44_640), Some(744_580)]);
        assert_eq!(totals.main_minor, Some(903_620));
    }

    #[test]
    fn a_scanned_row_crosses_with_its_currency_and_the_exact_rate_of_its_printed_main_amount() {
        let page = OcrPageInput {
            width: 800,
            height: 300,
            lines: vec![
                line("Dec 27, 2026", 0, 40.0),
                line("Netflix USD", 1, 40.0),
                line("15.49", 1, 670.0),
                line("PHP", 2, 40.0),
                line("899.00", 2, 652.0),
                line("Burger", 3, 40.0),
                line("$12.50", 3, 652.0),
            ],
        };
        let parsed = parse_on(page, NaiveDate::from_ymd_opt(2026, 12, 30).unwrap(), "PHP", "SGD").unwrap();
        let netflix = &parsed.rows[0];
        assert_eq!(
            (netflix.note.as_str(), netflix.amount_minor, netflix.currency_code.as_str()),
            ("Netflix", 1_549, "USD")
        );
        assert_eq!(netflix.currency_source, ReceiptCurrencySourceOut::Line);
        assert_eq!(netflix.main_amount_minor, Some(89_900));
        assert_eq!(netflix.exact_rate.as_deref(), Some("58.0374"));
        let burger = &parsed.rows[1];
        assert_eq!((burger.currency_code.as_str(), burger.currency_source), ("USD", ReceiptCurrencySourceOut::Rows));
        assert!(!burger.currency_unsure, "a bare $ beside a USD row is that dollar");
        assert!(!netflix.currency_unsure);
        assert_eq!(burger.exact_rate, None);
        assert!(parsed.lines.iter().any(|line| line.reason == ReceiptLineReasonOut::Converted));
        assert_eq!(dollar_currencies()[0], "USD");
    }

    #[test]
    fn a_discount_line_crosses_with_its_sign() {
        let page = OcrPageInput {
            width: 800,
            height: 300,
            lines: vec![
                line("BAG SHOP", 0, 40.0),
                line("LEATHER BAG", 1, 40.0),
                line("1,000.00", 1, 616.0),
                line("DISCOUNT 50%", 2, 40.0),
                line("-500.00", 2, 634.0),
                line("TOTAL", 3, 40.0),
                line("500.00", 3, 652.0),
            ],
        };
        let parsed = parse_on(page, NaiveDate::from_ymd_opt(2026, 12, 30).unwrap(), "PHP", "USD").unwrap();
        let discount = parsed.lines.iter().find(|line| line.reason == ReceiptLineReasonOut::Discount).unwrap();
        assert_eq!(discount.amount_minor, -50_000);
        let total = parsed.lines.iter().find(|line| line.reason == ReceiptLineReasonOut::Total).unwrap();
        assert_eq!(total.amount_minor, 50_000);
    }
}
