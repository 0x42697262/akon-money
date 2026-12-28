use store::error::{BackupValueProblem, ErrorCode, SavedRateProblem, StoreError};
use sync::error::TamperCheck;
use sync::kind::EntityKind;

/// Every failure crosses the boundary as its [`ErrorCode`] (what Kotlin shows) and a `detail`
/// (English, for the debug log only).
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("{detail}")]
    Validation { code: ErrorCode, detail: String },
    #[error("{detail}")]
    NotFound { code: ErrorCode, detail: String },
    #[error("{detail}")]
    Storage { code: ErrorCode, detail: String },
}

impl FfiError {
    /// A validation failure raised by the facade itself.
    pub fn invalid(code: ErrorCode) -> Self {
        let detail = code.to_string();
        Self::Validation { code, detail }
    }

    /// A storage failure raised by the facade itself.
    pub fn storage(code: ErrorCode) -> Self {
        let detail = code.to_string();
        Self::Storage { code, detail }
    }
}

impl From<StoreError> for FfiError {
    fn from(error: StoreError) -> Self {
        let code = error.code();
        let detail = error.to_string();
        match error {
            StoreError::Validation(_) => FfiError::Validation { code, detail },
            StoreError::NotFound => FfiError::NotFound { code, detail },
            StoreError::Db(_)
            | StoreError::Io(_)
            | StoreError::UnreadableDate { .. }
            | StoreError::Sync(_)
            | StoreError::Corrupt
            | StoreError::Keystore => FfiError::Storage { code, detail },
        }
    }
}

#[uniffi::remote(Enum)]
pub enum BackupValueProblem {
    NonInteger,
    Unknown,
    ExponentOutOfRange,
    Malformed,
    Unreadable,
}

#[uniffi::remote(Enum)]
pub enum SavedRateProblem {
    Unknown,
    Malformed,
}

#[uniffi::remote(Enum)]
pub enum ErrorCode {
    AmountInvalid,
    AmountNotPositive,
    AmountTooLarge,
    DivideByZero,
    RateInvalid,
    ConversionRoundsToZero,
    NoteTooLong { max_chars: i64 },
    DateInvalid,
    TagNameRequired,
    CategoryNameRequired,
    TagIdNegative,
    TagNameTaken,
    TagIdOrNameTaken,
    UnknownCurrency { code: String },
    RateRequired { currency: String },
    RateMissing { currency: String, date: String },
    ExpenseDateUnreadable { expense_id: i64 },
    MainCurrencyNeedsDates { expense_id: i64 },
    AppStateKeyBlank,
    SavedScenariosUnreadable,
    ScenarioNameRequired,
    SchemaTooNew { version: i64, supported: i64 },
    BackupUnreadable { cause: String },
    BackupIntegrityFailed { result: String },
    BackupForeignKeysFailed,
    BackupSchemaUnsupported { version: i64 },
    BackupSchemaMismatch { expected: i64, found: i64 },
    BackupTableMissing { table: String },
    BackupExpenseValue { expense_id: i64, column: String, problem: BackupValueProblem },
    BackupSavedRateValue { rate_id: i64, column: String, problem: SavedRateProblem },
    BackupMainCurrencyUnknown,
    CsvNotUtf8,
    CsvEmpty,
    CsvUnterminatedQuote,
    CsvColumnMissing { column: String },
    CsvFieldRequired { line: i64, column: String },
    CsvUnknownCurrency { line: i64, code: String },
    CsvExponentInvalid { line: i64 },
    CsvExponentMismatch { line: i64, declared: i64, currency: String, exponent: i64 },
    CsvExponentTooLarge { line: i64, max: i64 },
    CsvAmountInvalid { line: i64 },
    CsvAmountTooPrecise { line: i64, exponent: i64 },
    CsvAmountTooLarge { line: i64 },
    CsvDateInvalid { line: i64 },
    CsvUnknownRateSource { line: i64, rate_source: String },
    CsvRateSourceRequired { line: i64 },
    CsvUnknownMainCurrency { line: i64, code: String },
    CsvMainAmountInvalid { line: i64 },
    CsvMainCurrencyMismatch { line: i64, row_main: String, main: String },
    CsvMainAmountMismatch { line: i64, expected: i64, converted: i64 },
    CsvRateSourceNotForMain { line: i64, rate_source: String, main: String },
    CsvMainAmountNotAmount { line: i64, main_amount: i64, amount: i64, main: String },
    CsvRateRequired { line: i64, currency: String, main: String },
    CsvSameSourceForeign { line: i64, main: String },
    CsvRateInvalid { line: i64 },
    CsvRateDateInvalid { line: i64 },
    CsvMainColumnsRequired { line: i64, currency: String },
    CsvUnknownTagId { id: i64 },
    CsvExportEmpty,
    CsvColumnsRequired,
    ZoneUnknown { zone_id: String },
    ReportDateInvalid { value: String },
    RangesRequired,
    IncomeMonthInvalid { value: String },
    IncomeNotPositive,
    NotFound,
    StorageFailed,
    FileFailed,
    ConnectionUnavailable,
    SyncPassphraseTooShort { min: i64 },
    SyncPassphraseTooLong { max: i64 },
    SyncPassphraseBlocklisted,
    SyncPassphraseWeak,
    SyncPassphraseUnchanged,
    SyncAccountNameInvalid { min: i64, max: i64 },
    SyncAccountNameTaken,
    SyncAlreadyRegistered,
    SyncInviteInvalid,
    SyncRegistrationClosed,
    SyncLoginFailed,
    SyncRecoveryKeyTypo,
    SyncRecoveryKeyLastGroupWrong,
    SyncRecoveryKeyUnavailable,
    SyncRecoveryFailed,
    SyncServerKeyMismatch,
    SyncTamperSuspected { check: TamperCheck },
    SyncKeyEpochChanged,
    SyncDeviceRevoked,
    SyncDeviceLimitReached { max: i64 },
    SyncReauthRequired,
    SyncClockPoisoned,
    SyncDeviceClockWrong,
    SyncValueTooLarge { kind: EntityKind },
    SyncAccountDeleted,
    SyncAppTooOld,
    SyncQuotaExceeded,
    SyncRateLimited { retry_after_s: i64 },
    SyncUnavailable { retry_after_s: i64 },
    SyncNetworkFailed,
    SyncServerFailed,
    SyncCryptoFailed,
    SyncKeystoreFailed,
    SyncResetPassphraseReused,
    SyncResetKeepNeedsConfirmation,
    SyncNotConfigured,
    SyncNotSignedIn,
    SyncIdentityUnknown,
    SyncSignInReplacesData,
    SyncAccountEmpty,
}

#[uniffi::remote(Enum)]
pub enum TamperCheck {
    SeqGap,
    Rollback,
    DeviceSeq,
    OwnOps,
    Header,
    Aead,
}

#[uniffi::remote(Enum)]
pub enum EntityKind {
    Expense,
    Tag,
    Setting,
    Rate,
}

#[cfg(test)]
mod tests {
    use store::error::{ErrorCode, StoreError};

    use crate::error::FfiError;

    #[test]
    fn validation_carries_its_code_and_the_detail() {
        let mapped = FfiError::from(StoreError::Validation(ErrorCode::AmountNotPositive));
        assert!(matches!(
            mapped,
            FfiError::Validation { code: ErrorCode::AmountNotPositive, ref detail } if detail == "amount must be positive"
        ));
        let line = FfiError::from(StoreError::Validation(ErrorCode::CsvDateInvalid { line: 4 }));
        assert!(matches!(line, FfiError::Validation { code: ErrorCode::CsvDateInvalid { line: 4 }, .. }));
    }

    #[test]
    fn not_found_and_db_errors_map_to_their_kinds_and_codes() {
        assert!(matches!(FfiError::from(StoreError::NotFound), FfiError::NotFound { code: ErrorCode::NotFound, .. }));
        let db = StoreError::Db(rusqlite::Error::InvalidQuery);
        assert!(matches!(FfiError::from(db), FfiError::Storage { code: ErrorCode::StorageFailed, .. }));
        let io = StoreError::Io(std::io::Error::other("synthetic"));
        assert!(matches!(FfiError::from(io), FfiError::Storage { code: ErrorCode::FileFailed, .. }));
        let unreadable = FfiError::from(StoreError::UnreadableDate { expense_id: 7 });
        assert!(matches!(
            unreadable,
            FfiError::Storage { code: ErrorCode::ExpenseDateUnreadable { expense_id: 7 }, ref detail }
                if detail == "expense 7 has an unreadable date"
        ));
    }
}
