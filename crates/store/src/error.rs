//! Store error type and the closed catalog of failures a user can see. The `ffi` crate maps both
//! to `FfiError` at the UniFFI boundary; Kotlin turns each [`ErrorCode`] into a catalog message.

use thiserror::Error;

use crate::constants::{
    CSV_HEADER_AMOUNT_MINOR, CSV_HEADER_CURRENCY_CODE, CSV_HEADER_CURRENCY_EXPONENT, CSV_HEADER_EXCHANGE_RATE,
    CSV_HEADER_MAIN_AMOUNT_MINOR, CSV_HEADER_MAIN_CURRENCY_CODE, CSV_HEADER_RATE_DATE, CSV_HEADER_RATE_SOURCE,
    CSV_HEADER_SPENT_AT, MAX_CURRENCY_EXPONENT,
};

const SAME_SOURCE: &str = "same";

/// What is wrong with one stored expense value of a refused backup.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BackupValueProblem {
    NonInteger,
    Unknown,
    ExponentOutOfRange,
    Malformed,
    Unreadable,
}

/// What is wrong with one saved exchange rate of a refused backup.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SavedRateProblem {
    Unknown,
    Malformed,
}

impl SavedRateProblem {
    fn describe(self, column: &str) -> String {
        match self {
            Self::Unknown => BackupValueProblem::Unknown.describe(column),
            Self::Malformed => BackupValueProblem::Malformed.describe(column),
        }
    }
}

impl BackupValueProblem {
    fn describe(self, column: &str) -> String {
        match self {
            Self::NonInteger => format!("a non-integer {column}"),
            Self::Unknown => format!("an unknown {column}"),
            Self::ExponentOutOfRange => format!("a {column} outside 0-{MAX_CURRENCY_EXPONENT}"),
            Self::Malformed => format!("a malformed {column}"),
            Self::Unreadable => format!("an unreadable {column}"),
        }
    }
}

/// One failure the user can see, with the values its message needs. `Display` is the English
/// detail for the debug log; it never includes amounts, notes or tag names.
#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum ErrorCode {
    #[error("enter an amount like 245 or 120+35*2")]
    AmountInvalid,
    #[error("amount must be positive")]
    AmountNotPositive,
    #[error("amount is too large")]
    AmountTooLarge,
    #[error("cannot divide by zero")]
    DivideByZero,
    #[error("exchange rate must be a positive number like 63.81")]
    RateInvalid,
    #[error("converted amount rounds to zero")]
    ConversionRoundsToZero,
    #[error("note exceeds the maximum length of {max_chars} characters")]
    NoteTooLong { max_chars: i64 },
    #[error("invalid date")]
    DateInvalid,
    #[error("tag name is required")]
    TagNameRequired,
    #[error("category name is required")]
    CategoryNameRequired,
    #[error("tag ID must be a non-negative integer")]
    TagIdNegative,
    #[error("a tag with that name already exists")]
    TagNameTaken,
    #[error("a tag with that ID or name already exists")]
    TagIdOrNameTaken,
    #[error("unknown currency: {code}")]
    UnknownCurrency { code: String },
    #[error("exchange rate required for {currency}")]
    RateRequired { currency: String },
    #[error("missing rate for {currency} on {date}")]
    RateMissing { currency: String, date: String },
    #[error("expense {expense_id} has an unreadable date")]
    ExpenseDateUnreadable { expense_id: i64 },
    #[error("expense {expense_id} needs a date before the main currency can change")]
    MainCurrencyNeedsDates { expense_id: i64 },
    #[error("app state key must not be blank")]
    AppStateKeyBlank,
    #[error("the saved what-ifs are not in the format this app reads, so they are left unchanged")]
    SavedScenariosUnreadable,
    #[error("a what-if needs a name")]
    ScenarioNameRequired,
    #[error("database schema version {version} is newer than supported version {supported}")]
    SchemaTooNew { version: i64, supported: i64 },
    #[error("invalid backup: {cause}")]
    BackupUnreadable { cause: String },
    #[error("invalid backup: integrity check failed: {result}")]
    BackupIntegrityFailed { result: String },
    #[error("invalid backup: foreign key check failed")]
    BackupForeignKeysFailed,
    #[error("invalid backup: unsupported schema version {version}")]
    BackupSchemaUnsupported { version: i64 },
    #[error("invalid backup: expected schema version {expected}, found {found}")]
    BackupSchemaMismatch { expected: i64, found: i64 },
    #[error("invalid backup: missing '{table}' table")]
    BackupTableMissing { table: String },
    #[error("invalid backup: expense {expense_id} has {}", .problem.describe(.column))]
    BackupExpenseValue { expense_id: i64, column: String, problem: BackupValueProblem },
    #[error("invalid backup: saved exchange rate {rate_id} has {}", .problem.describe(.column))]
    BackupSavedRateValue { rate_id: i64, column: String, problem: SavedRateProblem },
    #[error("invalid backup: the main currency setting is not a known currency")]
    BackupMainCurrencyUnknown,
    #[error("CSV must be UTF-8")]
    CsvNotUtf8,
    #[error("CSV is empty")]
    CsvEmpty,
    #[error("CSV has an unterminated quoted field")]
    CsvUnterminatedQuote,
    #[error("CSV requires '{column}' column")]
    CsvColumnMissing { column: String },
    #[error("line {line}: {column} is required")]
    CsvFieldRequired { line: i64, column: String },
    #[error("line {line}: unknown currency: {code}")]
    CsvUnknownCurrency { line: i64, code: String },
    #[error("line {line}: {CSV_HEADER_CURRENCY_EXPONENT} is invalid")]
    CsvExponentInvalid { line: i64 },
    #[error("line {line}: {CSV_HEADER_CURRENCY_EXPONENT} {declared} does not match {currency} ({exponent})")]
    CsvExponentMismatch { line: i64, declared: i64, currency: String, exponent: i64 },
    #[error("line {line}: {CSV_HEADER_CURRENCY_EXPONENT} is too large")]
    CsvExponentTooLarge { line: i64, max: i64 },
    #[error("line {line}: {CSV_HEADER_AMOUNT_MINOR} is invalid")]
    CsvAmountInvalid { line: i64 },
    #[error("line {line}: {CSV_HEADER_AMOUNT_MINOR} has too many decimal places")]
    CsvAmountTooPrecise { line: i64, exponent: i64 },
    #[error("line {line}: {CSV_HEADER_AMOUNT_MINOR} is too large")]
    CsvAmountTooLarge { line: i64 },
    #[error("line {line}: {CSV_HEADER_SPENT_AT} must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD")]
    CsvDateInvalid { line: i64 },
    #[error("line {line}: unknown {CSV_HEADER_RATE_SOURCE}: {rate_source}")]
    CsvUnknownRateSource { line: i64, rate_source: String },
    #[error("line {line}: {CSV_HEADER_RATE_SOURCE} is required with an {CSV_HEADER_EXCHANGE_RATE}")]
    CsvRateSourceRequired { line: i64 },
    #[error("line {line}: unknown {CSV_HEADER_MAIN_CURRENCY_CODE}: {code}")]
    CsvUnknownMainCurrency { line: i64, code: String },
    #[error("line {line}: {CSV_HEADER_MAIN_AMOUNT_MINOR} is invalid")]
    CsvMainAmountInvalid { line: i64 },
    #[error(
        "line {line}: {CSV_HEADER_MAIN_CURRENCY_CODE} {row_main} does not match the main currency {main}; switch the main currency before importing"
    )]
    CsvMainCurrencyMismatch { line: i64, row_main: String, main: String },
    #[error("line {line}: {CSV_HEADER_MAIN_AMOUNT_MINOR} does not match the exchange rate")]
    CsvMainAmountMismatch { line: i64, expected: i64, converted: i64 },
    #[error("line {line}: {CSV_HEADER_RATE_SOURCE} {rate_source} does not fit a {main} row; check its {CSV_HEADER_CURRENCY_CODE}")]
    CsvRateSourceNotForMain { line: i64, rate_source: String, main: String },
    #[error(
        "line {line}: {CSV_HEADER_MAIN_AMOUNT_MINOR} does not match {CSV_HEADER_AMOUNT_MINOR} of a {main} row; check its {CSV_HEADER_CURRENCY_CODE}"
    )]
    CsvMainAmountNotAmount { line: i64, main_amount: i64, amount: i64, main: String },
    #[error("line {line}: {currency} rows need an exchange rate; only {main} rows can be imported")]
    CsvRateRequired { line: i64, currency: String, main: String },
    #[error("line {line}: {CSV_HEADER_RATE_SOURCE} '{SAME_SOURCE}' is only for {main} rows")]
    CsvSameSourceForeign { line: i64, main: String },
    #[error("line {line}: {CSV_HEADER_EXCHANGE_RATE} is invalid")]
    CsvRateInvalid { line: i64 },
    #[error("line {line}: {CSV_HEADER_RATE_DATE} must be YYYY-MM-DD or YYYY/MM/DD")]
    CsvRateDateInvalid { line: i64 },
    #[error(
        "line {line}: {currency} rows with an {CSV_HEADER_EXCHANGE_RATE} need {CSV_HEADER_MAIN_AMOUNT_MINOR} and {CSV_HEADER_MAIN_CURRENCY_CODE}"
    )]
    CsvMainColumnsRequired { line: i64, currency: String },
    #[error("unknown tag ID '{id}'")]
    CsvUnknownTagId { id: i64 },
    #[error("CSV export is empty")]
    CsvExportEmpty,
    #[error("select at least one CSV column")]
    CsvColumnsRequired,
    #[error("unknown time zone: {zone_id}")]
    ZoneUnknown { zone_id: String },
    #[error("invalid date: {value}")]
    ReportDateInvalid { value: String },
    #[error("pick at least one date range")]
    RangesRequired,
    #[error("invalid income month: {value}")]
    IncomeMonthInvalid { value: String },
    #[error("income must be positive")]
    IncomeNotPositive,
    #[error("not found")]
    NotFound,
    #[error("database error")]
    StorageFailed,
    #[error("file error")]
    FileFailed,
    #[error("database connection is unavailable after an earlier failure")]
    ConnectionUnavailable,
}

/// Converts a count or line number to the `i64` an [`ErrorCode`] carries, saturating.
pub fn as_param<T: TryInto<i64>>(value: T) -> i64 {
    value.try_into().unwrap_or(i64::MAX)
}

#[derive(Debug, Error)]
pub enum StoreError {
    /// Input failed a domain rule.
    #[error("{0}")]
    Validation(ErrorCode),
    /// No row matched.
    #[error("not found")]
    NotFound,
    /// Underlying SQLite error.
    #[error("database error: {0}")]
    Db(#[from] rusqlite::Error),
    /// A stored expense has a `spent_at` value that is not a readable date.
    #[error("expense {expense_id} has an unreadable date")]
    UnreadableDate { expense_id: i64 },
    /// Filesystem failure while reading or writing a backup file.
    #[error("file error: {0}")]
    Io(#[from] std::io::Error),
    /// A sync rule refused the write (`docs/sync-protocol.md` §16 client codes). Phase 5 gives these
    /// their own `ErrorCode` variants; until then nothing reaches them, since nothing is captured
    /// before sign-up.
    #[error("sync: {0}")]
    Sync(#[from] sync::error::SyncError),
    /// A sync table holds a value this app cannot read back.
    #[error("unreadable sync data")]
    Corrupt,
}

impl StoreError {
    /// The catalog entry the user sees for this failure.
    pub fn code(&self) -> ErrorCode {
        match self {
            Self::Validation(code) => code.clone(),
            Self::NotFound => ErrorCode::NotFound,
            Self::Db(_) => ErrorCode::StorageFailed,
            Self::UnreadableDate { expense_id } => ErrorCode::ExpenseDateUnreadable { expense_id: *expense_id },
            Self::Io(_) => ErrorCode::FileFailed,
            Self::Sync(_) | Self::Corrupt => ErrorCode::StorageFailed,
        }
    }
}
