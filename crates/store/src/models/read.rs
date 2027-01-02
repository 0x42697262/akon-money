//! Query-side (read) models: results returned to the app.

use chrono::NaiveDate;
use serde::{Deserialize, Serialize};

/// A tag, as shown in the UI.
#[derive(Debug, Clone, Serialize)]
pub struct Tag {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub category: String,
    /// When true this tag marks a transfer (e.g. Savings) — money moved to
    /// yourself, not consumed — so tagged transactions are excluded from
    /// spending metrics.
    pub is_transfer: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct TagUsage {
    pub tag_id: i64,
    pub uses: u64,
}

/// A stored expense plus its tags and its rendered amounts, for the UI.
#[derive(Debug, Clone, Serialize)]
pub struct ExpenseRecord {
    pub id: i64,
    pub amount_minor: i64,
    pub currency_code: String,
    pub currency_exponent: u32,
    pub notes: String,
    pub spent_at: String,
    pub created_at: String,
    pub updated_at: String,
    pub tags: Vec<Tag>,
    /// e.g. "₱123.45" — rendered server-side so every surface agrees.
    pub amount_display: String,
    pub main_amount_minor: i64,
    pub main_currency_code: String,
    pub main_currency_exponent: u32,
    pub main_amount_display: String,
    pub exchange_rate: String,
    pub rate_source: String,
    pub rate_date: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct RateNeed {
    pub from_code: String,
    pub rate_date: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct StoredRate {
    pub from_code: String,
    pub to_code: String,
    pub rate_date: String,
    pub rate: String,
    pub source: String,
}

/// Sort order for the history list.
#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Sort {
    Newest,
    Oldest,
    HighestAmount,
    LowestAmount,
}

/// Query for the history list: search, filters, sort, pagination.
#[derive(Debug, Clone, Deserialize)]
pub struct ExpenseQuery {
    #[serde(default)]
    pub search: Option<String>,
    #[serde(default)]
    pub tag_ids: Vec<i64>,
    /// Tags to exclude: rows carrying ANY of these are dropped (tri-state filter).
    #[serde(default)]
    pub exclude_tag_ids: Vec<i64>,
    #[serde(default)]
    pub from: Option<String>,
    #[serde(default)]
    pub to: Option<String>,
    /// Inclusive lower bound on `main_amount_minor`.
    #[serde(default)]
    pub min_amount_minor: Option<u64>,
    /// Inclusive upper bound on `main_amount_minor`.
    #[serde(default)]
    pub max_amount_minor: Option<u64>,
    /// ISO weekdays of the local wall date (1 = Monday … 7 = Sunday); empty = any day.
    #[serde(default)]
    pub weekdays: Vec<u8>,
    pub sort: Sort,
    pub page: u32,
    pub page_size: u32,
}

/// Spending per local day for a query; transfers are counted apart and left out of `spent_minor`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct DaySummary {
    pub date: String,
    pub spent_minor: u64,
    pub count: u32,
    pub transfer_count: u32,
    pub transfer_minor: u64,
    /// The part of `spent_minor` that is a recurring bill (see `read::recurring`).
    pub recurring_minor: u64,
}

/// A page of results plus the total count (for pagination controls).
#[derive(Debug, Clone, Serialize)]
pub struct Page<T> {
    pub items: Vec<T>,
    pub total: u32,
    pub page: u32,
    pub page_size: u32,
}

/// Size of the on-disk DB file + row counts, for the Settings screen.
#[derive(Debug, Clone, Serialize)]
pub struct DbStats {
    pub size_bytes: u64,
    pub expense_count: u64,
    pub tag_count: u64,
}

/// Row counts of a validated, not yet migrated backup candidate.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct BackupSummary {
    pub expense_count: u64,
    pub tag_count: u64,
    pub schema_version: i64,
}

/// What a restore changed on the way in.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct RestoreOutcome {
    /// Rows whose `spent_at` was repaired (see [`crate::spent_at::repaired`]).
    pub repaired_dates: u64,
}

/// A CSV export column choice.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CsvColumnKey {
    Id,
    AmountDisplay,
    AmountMinor,
    CurrencyCode,
    CurrencyExponent,
    Notes,
    SpentAt,
    Tags,
    ExchangeRate,
    RateSource,
    RateDate,
    MainAmountMinor,
    MainCurrencyCode,
}

/// One configured CSV export column: which field, under what header, and any
/// per-column formatting toggles.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CsvColumnConfig {
    pub key: CsvColumnKey,
    pub header: String,
    #[serde(default)]
    pub tags_as_ids: bool,
    #[serde(default)]
    pub amount_minor_divided: bool,
    #[serde(default)]
    pub spent_at_date_only: bool,
    /// Write the main amount divided by the main currency's exponent, under the default header
    /// `main_amount` so an import reads it back as a decimal.
    #[serde(default)]
    pub main_amount_divided: bool,
}

/// Which expenses a CSV export keeps: local dates in the device zone (inclusive), any of the
/// included tags, none of the excluded tags, and one currency. The default keeps every row.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct CsvExportFilter {
    pub from: Option<NaiveDate>,
    pub to: Option<NaiveDate>,
    pub include_tag_ids: Vec<i64>,
    pub exclude_tag_ids: Vec<i64>,
    pub currency_code: Option<String>,
}

/// The field separator of a CSV export.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum CsvSeparator {
    #[default]
    Comma,
    Semicolon,
    Tab,
}

/// What the export screen shows before saving: the header and first rows as the file has them,
/// the row count, the file size in bytes, and the currencies in use (most used first).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CsvExportSummary {
    pub preview: String,
    pub row_count: u64,
    pub size_bytes: u64,
    pub currencies: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct AppStateEntry {
    pub key: String,
    pub version: i64,
    pub value: String,
    pub updated_at: String,
}

/// How a saved what-if rule changes its tag; the old app's kebab-case `type`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum SavedRuleKind {
    Multiplier,
    CapMonthly,
    ZeroMonths,
}

/// One rule of a saved what-if: the tag by name and the value in the old app's unit.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SavedScenarioRule {
    pub category: String,
    pub kind: SavedRuleKind,
    pub value: f64,
}

/// One saved what-if of `akon-money:metrics:saved-scenarios:v1`.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SavedScenario {
    pub name: String,
    pub rules: Vec<SavedScenarioRule>,
}

/// What a row is to the tag suggestions: an item, or a fee, tax or service charge, which match
/// tags named for them and their own payee memory (decision 45).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SuggestKind {
    Item,
    Fee,
    Tax,
    Service,
}

/// One row or note to suggest tags for (`read::tag_suggestions`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SuggestQuery {
    /// The note as it would be saved, or as typed so far.
    pub note: String,
    /// The payee or biller a scan read (decision 39); `None` in the editor.
    pub payee: Option<String>,
    pub kind: SuggestKind,
    /// The expense being edited: its own note and tags never suggest (the Edit form).
    pub exclude_expense_id: Option<i64>,
    /// Which entry path asks: only the editor's whole note part stands in for a payee in a merge
    /// (decision 67).
    pub source: SuggestSource,
}

/// The entry path of a suggestion query (decision 67).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SuggestSource {
    /// The Scan review: a confirmation's rows with a payee, a receipt's item rows without one.
    Scan,
    /// The manual editor (Add expense, Edit).
    Editor,
}

/// What a payee's history suggests (decision 50, the setting `akon-money:payee-tag-mode:v1`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum PayeeTagMode {
    /// Every tag on more than half of the payee's last tagged expenses, at most a few; else the
    /// one most used tag.
    #[default]
    UsualTags,
    /// The 0.12.0 rule: the payee's tags, most used first.
    MostUsedTag,
    /// The exact tag set used most often for the payee, the latest on a tie.
    MostCommonSet,
}

/// Why a tag is suggested: a code with the values its sentence needs (no English in Rust).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SuggestReason {
    /// A word of the payee or the note is the tag's name ("MP2"); for a fee, tax or service
    /// row, the tag's name says fee, tax or service ("Fees").
    TagName,
    /// The payee's past expenses carry this tag `count` times ("you used this for Meralco (3
    /// times)"); with `set`, this tag is one of a set that goes together, and every tag of the set
    /// was used at least `count` times ("you used these for Meralco (3 times)"): the least used
    /// tag's count for usual tags, the exact set's uses for the most common combination.
    LearnedPayee { payee: String, count: u32, set: bool },
    /// The payee's past fee, tax or service rows carry this tag (or this set) `count` times.
    LearnedPayeeFee { payee: String, count: u32, set: bool },
    /// A part of a past note has the same words; `date` is that expense's local date.
    SameItem { date: chrono::NaiveDate },
    /// A part of a past note shares at least half of the words; `note` is that part as printed.
    Similar { note: String },
    /// A part of a past note is the receipt's store name ("note for every row").
    Store,
    /// Decision 67: a tag named like a word of the payee or the note, merged with the tags that
    /// usually go with it and the payee's learned tags. Every tag of the group carries the same
    /// reason, whose parts say where its tags come from, in order.
    Merged { parts: Vec<ReasonPart> },
}

/// One part of a merged reason (decision 67).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ReasonPart {
    /// The group's first tag is named like a word of the payee or the note ("your tag name").
    TagName,
    /// Tags on more than half of the named tag's last expenses, by name ("usually with CC
    /// Payment").
    Companions { tags: Vec<String> },
    /// The payee's learned tags that the name and its companions leave out, as in
    /// [`SuggestReason::LearnedPayee`].
    LearnedPayee { payee: String, count: u32, set: bool },
}

/// One suggested tag, best first; `expense_id` is the past expense whose tags these are, for the
/// rules that follow one expense (same item, similar, store).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SuggestedTag {
    pub tag_id: i64,
    pub reason: SuggestReason,
    pub expense_id: Option<i64>,
}

/// One "Usually next" prediction (decisions 57, 58, 62): an expense usually saved with one saved
/// today, missing today, with its usual amount and tag set.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UsualNext {
    /// The predicted member's id (16 hex digits): what a dismissal counts against.
    pub member: String,
    /// The member's latest note, as saved.
    pub note: String,
    /// The most common amount of its recent saves (the latest on a tie), in its own currency.
    pub amount_minor: i64,
    pub currency_code: String,
    pub currency_exponent: u32,
    /// The usual tag set in the payee tag mode (decision 58).
    pub tag_ids: Vec<i64>,
    /// How many past sessions held both it and the expense saved today.
    pub count: u32,
    /// The note of the expense saved today that it usually comes with.
    pub with_note: String,
}

/// One imported row to check against existing expenses.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct DuplicateQuery {
    pub amount_minor: u64,
    /// `None` is the main currency.
    pub currency_code: Option<String>,
    /// The row's date (`YYYY-MM-DD`) or instant, as it would be saved.
    pub spent_at: String,
    /// The row's own note, without the "note for every row".
    pub note: String,
    /// The "note for every row" (a store name), whose words never make two notes similar.
    pub shared_note: Option<String>,
}

/// How strongly an imported row looks already added.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum DuplicateMatch {
    /// Same amount and currency, a close date, and the item words agree.
    Likely,
    /// Same amount and currency and a close date; the row or the expense has no item words to
    /// compare.
    Possible,
}

/// A row of a batch of photos that looks like a row of an earlier photo of the same batch.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct BatchDuplicate {
    pub row_index: usize,
    pub matched: DuplicateMatch,
    /// The index of the earlier photo's row it looks like.
    pub earlier_row: usize,
}

/// An imported row that looks already added, and the expense it looks like.
#[derive(Debug, Clone, Serialize)]
pub struct Duplicate {
    pub row_index: usize,
    pub matched: DuplicateMatch,
    pub expense: ExpenseRecord,
}
