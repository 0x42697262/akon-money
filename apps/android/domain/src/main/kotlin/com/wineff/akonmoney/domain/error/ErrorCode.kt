package com.wineff.akonmoney.domain.error

sealed interface ErrorCode {
    data object AmountInvalid : ErrorCode

    data object AmountNotPositive : ErrorCode

    data object AmountTooLarge : ErrorCode

    data object DivideByZero : ErrorCode

    data object RateInvalid : ErrorCode

    data object ConversionRoundsToZero : ErrorCode

    data class NoteTooLong(val maxChars: Long) : ErrorCode

    data object DateInvalid : ErrorCode

    data object TagNameRequired : ErrorCode

    data object CategoryNameRequired : ErrorCode

    data object TagIdNegative : ErrorCode

    data object TagNameTaken : ErrorCode

    data object TagIdOrNameTaken : ErrorCode

    data class UnknownCurrency(val code: String) : ErrorCode

    data class RateRequired(val currency: String) : ErrorCode

    data class RateMissing(val currency: String, val date: String) : ErrorCode

    data class ExpenseDateUnreadable(val expenseId: Long) : ErrorCode

    data class MainCurrencyNeedsDates(val expenseId: Long) : ErrorCode

    data object AppStateKeyBlank : ErrorCode

    data object SavedScenariosUnreadable : ErrorCode

    data object ScenarioNameRequired : ErrorCode

    data class SchemaTooNew(val version: Long, val supported: Long) : ErrorCode

    data object BackupUnreadable : ErrorCode

    data object BackupIntegrityFailed : ErrorCode

    data object BackupForeignKeysFailed : ErrorCode

    data class BackupSchemaUnsupported(val version: Long) : ErrorCode

    data class BackupSchemaMismatch(val expected: Long, val found: Long) : ErrorCode

    data class BackupTableMissing(val table: String) : ErrorCode

    data class BackupExpenseValue(val expenseId: Long, val column: String, val problem: BackupValueProblem) :
        ErrorCode

    data class BackupSavedRateValue(val rateId: Long, val column: String, val problem: SavedRateProblem) :
        ErrorCode

    data object BackupMainCurrencyUnknown : ErrorCode

    data object CsvNotUtf8 : ErrorCode

    data object CsvEmpty : ErrorCode

    data object CsvUnterminatedQuote : ErrorCode

    data class CsvColumnMissing(val column: String) : ErrorCode

    data class CsvFieldRequired(val line: Long, val column: String) : ErrorCode

    data class CsvUnknownCurrency(val line: Long, val code: String) : ErrorCode

    data class CsvExponentInvalid(val line: Long) : ErrorCode

    data class CsvExponentMismatch(val line: Long, val declared: Long, val currency: String, val exponent: Long) :
        ErrorCode

    data class CsvExponentTooLarge(val line: Long, val max: Long) : ErrorCode

    data class CsvAmountInvalid(val line: Long) : ErrorCode

    data class CsvAmountTooPrecise(val line: Long, val exponent: Long) : ErrorCode

    data class CsvAmountTooLarge(val line: Long) : ErrorCode

    data class CsvDateInvalid(val line: Long) : ErrorCode

    data class CsvUnknownRateSource(val line: Long, val rateSource: String) : ErrorCode

    data class CsvRateSourceRequired(val line: Long) : ErrorCode

    data class CsvUnknownMainCurrency(val line: Long, val code: String) : ErrorCode

    data class CsvMainAmountInvalid(val line: Long) : ErrorCode

    data class CsvMainCurrencyMismatch(val line: Long, val rowMain: String, val main: String) : ErrorCode

    data class CsvMainAmountMismatch(val line: Long, val expected: Long, val converted: Long) : ErrorCode

    data class CsvRateSourceNotForMain(val line: Long, val rateSource: String, val main: String) : ErrorCode

    data class CsvMainAmountNotAmount(val line: Long, val mainAmount: Long, val amount: Long, val main: String) :
        ErrorCode

    data class CsvRateRequired(val line: Long, val currency: String, val main: String) : ErrorCode

    data class CsvSameSourceForeign(val line: Long, val main: String) : ErrorCode

    data class CsvRateInvalid(val line: Long) : ErrorCode

    data class CsvRateDateInvalid(val line: Long) : ErrorCode

    data class CsvMainColumnsRequired(val line: Long, val currency: String) : ErrorCode

    data class CsvUnknownTagId(val id: Long) : ErrorCode

    data object CsvExportEmpty : ErrorCode

    data object CsvColumnsRequired : ErrorCode

    data object ZoneUnknown : ErrorCode

    data object ReportDateInvalid : ErrorCode

    data object RangesRequired : ErrorCode

    data object IncomeMonthInvalid : ErrorCode

    data object IncomeNotPositive : ErrorCode

    data object NotFound : ErrorCode

    data object StorageFailed : ErrorCode

    data object FileFailed : ErrorCode

    data object ConnectionUnavailable : ErrorCode

    data object StoredDataMalformed : ErrorCode

    data object StoredValueMalformed : ErrorCode

    data object RateServiceUnreachable : ErrorCode

    data class RateServiceRefused(val status: Int) : ErrorCode

    data object RateAnswerInvalid : ErrorCode

    data object ScanReaderFailed : ErrorCode

    data class SyncPassphraseTooShort(val min: Long) : ErrorCode

    data class SyncPassphraseTooLong(val max: Long) : ErrorCode

    data object SyncPassphraseBlocklisted : ErrorCode

    data object SyncPassphraseWeak : ErrorCode

    data object SyncPassphraseUnchanged : ErrorCode

    data class SyncAccountNameInvalid(val min: Long, val max: Long) : ErrorCode

    data object SyncAccountNameTaken : ErrorCode

    data object SyncAlreadyRegistered : ErrorCode

    data object SyncInviteInvalid : ErrorCode

    data object SyncRegistrationClosed : ErrorCode

    data object SyncLoginFailed : ErrorCode

    data object SyncRecoveryKeyTypo : ErrorCode

    data object SyncRecoveryKeyLastGroupWrong : ErrorCode

    data object SyncRecoveryKeyUnavailable : ErrorCode

    data object SyncRecoveryFailed : ErrorCode

    data object SyncServerKeyMismatch : ErrorCode

    data class SyncTamperSuspected(val check: SyncTamperCheck) : ErrorCode

    data object SyncKeyEpochChanged : ErrorCode

    data object SyncDeviceRevoked : ErrorCode

    data class SyncDeviceLimitReached(val max: Long) : ErrorCode

    data object SyncReauthRequired : ErrorCode

    data object SyncClockPoisoned : ErrorCode

    data object SyncDeviceClockWrong : ErrorCode

    data class SyncValueTooLarge(val kind: SyncEntityKind) : ErrorCode

    data object SyncAccountDeleted : ErrorCode

    data object SyncAppTooOld : ErrorCode

    data object SyncQuotaExceeded : ErrorCode

    data class SyncRateLimited(val retryAfterS: Long) : ErrorCode

    data class SyncUnavailable(val retryAfterS: Long) : ErrorCode

    data object SyncNetworkFailed : ErrorCode

    data object SyncServerFailed : ErrorCode

    data object SyncCryptoFailed : ErrorCode

    data object SyncKeystoreFailed : ErrorCode

    data object SyncResetPassphraseReused : ErrorCode

    data object SyncResetKeepNeedsConfirmation : ErrorCode

    data object SyncNotConfigured : ErrorCode

    data object SyncNotSignedIn : ErrorCode

    data object SyncIdentityUnknown : ErrorCode

    data object SyncSignInReplacesData : ErrorCode

    data object SyncAccountEmpty : ErrorCode
}
