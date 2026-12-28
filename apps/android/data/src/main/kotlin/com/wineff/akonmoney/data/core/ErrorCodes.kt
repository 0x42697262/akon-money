package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.domain.error.BackupValueProblem
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SavedRateProblem
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.error.SyncTamperCheck
import com.wineff.akonmoney.ffi.BackupValueProblem as FfiBackupValueProblem
import com.wineff.akonmoney.ffi.EntityKind as FfiEntityKind
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode
import com.wineff.akonmoney.ffi.SavedRateProblem as FfiSavedRateProblem
import com.wineff.akonmoney.ffi.TamperCheck as FfiTamperCheck

private fun FfiBackupValueProblem.toDomain(): BackupValueProblem = when (this) {
    FfiBackupValueProblem.NON_INTEGER -> BackupValueProblem.NonInteger
    FfiBackupValueProblem.UNKNOWN -> BackupValueProblem.Unknown
    FfiBackupValueProblem.EXPONENT_OUT_OF_RANGE -> BackupValueProblem.ExponentOutOfRange
    FfiBackupValueProblem.MALFORMED -> BackupValueProblem.Malformed
    FfiBackupValueProblem.UNREADABLE -> BackupValueProblem.Unreadable
}

private fun FfiSavedRateProblem.toDomain(): SavedRateProblem = when (this) {
    FfiSavedRateProblem.UNKNOWN -> SavedRateProblem.Unknown
    FfiSavedRateProblem.MALFORMED -> SavedRateProblem.Malformed
}

internal fun FfiErrorCode.toDomain(): ErrorCode =
    validationCode() ?: backupCode() ?: csvCode() ?: syncCode() ?: facadeCode()

private fun FfiErrorCode.validationCode(): ErrorCode? = when (this) {
    FfiErrorCode.AmountInvalid -> ErrorCode.AmountInvalid
    FfiErrorCode.AmountNotPositive -> ErrorCode.AmountNotPositive
    FfiErrorCode.AmountTooLarge -> ErrorCode.AmountTooLarge
    FfiErrorCode.DivideByZero -> ErrorCode.DivideByZero
    FfiErrorCode.RateInvalid -> ErrorCode.RateInvalid
    FfiErrorCode.ConversionRoundsToZero -> ErrorCode.ConversionRoundsToZero
    is FfiErrorCode.NoteTooLong -> ErrorCode.NoteTooLong(maxChars)
    FfiErrorCode.DateInvalid -> ErrorCode.DateInvalid
    else -> tagCode()
}

private fun FfiErrorCode.tagCode(): ErrorCode? = when (this) {
    FfiErrorCode.TagNameRequired -> ErrorCode.TagNameRequired
    FfiErrorCode.CategoryNameRequired -> ErrorCode.CategoryNameRequired
    FfiErrorCode.TagIdNegative -> ErrorCode.TagIdNegative
    FfiErrorCode.TagNameTaken -> ErrorCode.TagNameTaken
    FfiErrorCode.TagIdOrNameTaken -> ErrorCode.TagIdOrNameTaken
    else -> currencyCode()
}

private fun FfiErrorCode.currencyCode(): ErrorCode? = when (this) {
    is FfiErrorCode.UnknownCurrency -> ErrorCode.UnknownCurrency(code)
    is FfiErrorCode.RateRequired -> ErrorCode.RateRequired(currency)
    is FfiErrorCode.RateMissing -> ErrorCode.RateMissing(currency, date)
    is FfiErrorCode.ExpenseDateUnreadable -> ErrorCode.ExpenseDateUnreadable(expenseId)
    is FfiErrorCode.MainCurrencyNeedsDates -> ErrorCode.MainCurrencyNeedsDates(expenseId)
    FfiErrorCode.AppStateKeyBlank -> ErrorCode.AppStateKeyBlank
    FfiErrorCode.SavedScenariosUnreadable -> ErrorCode.SavedScenariosUnreadable
    FfiErrorCode.ScenarioNameRequired -> ErrorCode.ScenarioNameRequired
    is FfiErrorCode.SchemaTooNew -> ErrorCode.SchemaTooNew(version, supported)
    else -> null
}

private fun FfiErrorCode.backupCode(): ErrorCode? = when (this) {
    is FfiErrorCode.BackupUnreadable -> ErrorCode.BackupUnreadable
    is FfiErrorCode.BackupIntegrityFailed -> ErrorCode.BackupIntegrityFailed
    FfiErrorCode.BackupForeignKeysFailed -> ErrorCode.BackupForeignKeysFailed
    is FfiErrorCode.BackupSchemaUnsupported -> ErrorCode.BackupSchemaUnsupported(version)
    is FfiErrorCode.BackupSchemaMismatch -> ErrorCode.BackupSchemaMismatch(expected, found)
    is FfiErrorCode.BackupTableMissing -> ErrorCode.BackupTableMissing(table)
    is FfiErrorCode.BackupExpenseValue -> ErrorCode.BackupExpenseValue(expenseId, column, problem.toDomain())
    is FfiErrorCode.BackupSavedRateValue -> ErrorCode.BackupSavedRateValue(rateId, column, problem.toDomain())
    FfiErrorCode.BackupMainCurrencyUnknown -> ErrorCode.BackupMainCurrencyUnknown
    else -> null
}

private fun FfiErrorCode.csvCode(): ErrorCode? = csvFileCode() ?: csvRowCode() ?: csvRateCode()

private fun FfiErrorCode.csvFileCode(): ErrorCode? = when (this) {
    FfiErrorCode.CsvNotUtf8 -> ErrorCode.CsvNotUtf8
    FfiErrorCode.CsvEmpty -> ErrorCode.CsvEmpty
    FfiErrorCode.CsvUnterminatedQuote -> ErrorCode.CsvUnterminatedQuote
    is FfiErrorCode.CsvColumnMissing -> ErrorCode.CsvColumnMissing(column)
    is FfiErrorCode.CsvUnknownTagId -> ErrorCode.CsvUnknownTagId(id)
    FfiErrorCode.CsvExportEmpty -> ErrorCode.CsvExportEmpty
    FfiErrorCode.CsvColumnsRequired -> ErrorCode.CsvColumnsRequired
    else -> null
}

private fun FfiErrorCode.csvRowCode(): ErrorCode? = when (this) {
    is FfiErrorCode.CsvFieldRequired -> ErrorCode.CsvFieldRequired(line, column)
    is FfiErrorCode.CsvUnknownCurrency -> ErrorCode.CsvUnknownCurrency(line, code)
    is FfiErrorCode.CsvExponentInvalid -> ErrorCode.CsvExponentInvalid(line)
    is FfiErrorCode.CsvExponentMismatch -> ErrorCode.CsvExponentMismatch(line, declared, currency, exponent)
    is FfiErrorCode.CsvExponentTooLarge -> ErrorCode.CsvExponentTooLarge(line, max)
    is FfiErrorCode.CsvAmountInvalid -> ErrorCode.CsvAmountInvalid(line)
    is FfiErrorCode.CsvAmountTooPrecise -> ErrorCode.CsvAmountTooPrecise(line, exponent)
    is FfiErrorCode.CsvAmountTooLarge -> ErrorCode.CsvAmountTooLarge(line)
    is FfiErrorCode.CsvDateInvalid -> ErrorCode.CsvDateInvalid(line)
    else -> null
}

private fun FfiErrorCode.csvRateCode(): ErrorCode? = csvRateColumnCode() ?: csvRateRowCode()

private fun FfiErrorCode.csvRateColumnCode(): ErrorCode? = when (this) {
    is FfiErrorCode.CsvUnknownRateSource -> ErrorCode.CsvUnknownRateSource(line, rateSource)
    is FfiErrorCode.CsvRateSourceRequired -> ErrorCode.CsvRateSourceRequired(line)
    is FfiErrorCode.CsvUnknownMainCurrency -> ErrorCode.CsvUnknownMainCurrency(line, code)
    is FfiErrorCode.CsvMainAmountInvalid -> ErrorCode.CsvMainAmountInvalid(line)
    is FfiErrorCode.CsvRateInvalid -> ErrorCode.CsvRateInvalid(line)
    is FfiErrorCode.CsvRateDateInvalid -> ErrorCode.CsvRateDateInvalid(line)
    else -> null
}

private fun FfiErrorCode.csvRateRowCode(): ErrorCode? = when (this) {
    is FfiErrorCode.CsvMainCurrencyMismatch -> ErrorCode.CsvMainCurrencyMismatch(line, rowMain, main)
    is FfiErrorCode.CsvMainAmountMismatch -> ErrorCode.CsvMainAmountMismatch(line, expected, converted)
    is FfiErrorCode.CsvRateSourceNotForMain -> ErrorCode.CsvRateSourceNotForMain(line, rateSource, main)
    is FfiErrorCode.CsvMainAmountNotAmount -> ErrorCode.CsvMainAmountNotAmount(line, mainAmount, amount, main)
    is FfiErrorCode.CsvRateRequired -> ErrorCode.CsvRateRequired(line, currency, main)
    is FfiErrorCode.CsvSameSourceForeign -> ErrorCode.CsvSameSourceForeign(line, main)
    is FfiErrorCode.CsvMainColumnsRequired -> ErrorCode.CsvMainColumnsRequired(line, currency)
    else -> null
}

private fun FfiErrorCode.facadeCode(): ErrorCode = when (this) {
    is FfiErrorCode.ZoneUnknown -> ErrorCode.ZoneUnknown
    is FfiErrorCode.ReportDateInvalid -> ErrorCode.ReportDateInvalid
    FfiErrorCode.RangesRequired -> ErrorCode.RangesRequired
    is FfiErrorCode.IncomeMonthInvalid -> ErrorCode.IncomeMonthInvalid
    FfiErrorCode.IncomeNotPositive -> ErrorCode.IncomeNotPositive
    FfiErrorCode.NotFound -> ErrorCode.NotFound
    FfiErrorCode.FileFailed -> ErrorCode.FileFailed
    FfiErrorCode.ConnectionUnavailable -> ErrorCode.ConnectionUnavailable
    else -> ErrorCode.StorageFailed
}

private fun FfiTamperCheck.toDomain(): SyncTamperCheck = when (this) {
    FfiTamperCheck.SEQ_GAP -> SyncTamperCheck.SeqGap
    FfiTamperCheck.ROLLBACK -> SyncTamperCheck.Rollback
    FfiTamperCheck.DEVICE_SEQ -> SyncTamperCheck.DeviceSeq
    FfiTamperCheck.OWN_OPS -> SyncTamperCheck.OwnOps
    FfiTamperCheck.HEADER -> SyncTamperCheck.Header
    FfiTamperCheck.AEAD -> SyncTamperCheck.Aead
}

internal fun FfiEntityKind.toDomain(): SyncEntityKind = when (this) {
    FfiEntityKind.EXPENSE -> SyncEntityKind.Expense
    FfiEntityKind.TAG -> SyncEntityKind.Tag
    FfiEntityKind.SETTING -> SyncEntityKind.Setting
    FfiEntityKind.RATE -> SyncEntityKind.Rate
}

private fun FfiErrorCode.syncCode(): ErrorCode? =
    syncPassphraseCode() ?: syncKeyCode() ?: syncServerCode() ?: syncStateCode()

private fun FfiErrorCode.syncPassphraseCode(): ErrorCode? = when (this) {
    is FfiErrorCode.SyncPassphraseTooShort -> ErrorCode.SyncPassphraseTooShort(min)
    is FfiErrorCode.SyncPassphraseTooLong -> ErrorCode.SyncPassphraseTooLong(max)
    FfiErrorCode.SyncPassphraseBlocklisted -> ErrorCode.SyncPassphraseBlocklisted
    FfiErrorCode.SyncPassphraseWeak -> ErrorCode.SyncPassphraseWeak
    FfiErrorCode.SyncPassphraseUnchanged -> ErrorCode.SyncPassphraseUnchanged
    is FfiErrorCode.SyncAccountNameInvalid -> ErrorCode.SyncAccountNameInvalid(min, max)
    FfiErrorCode.SyncAccountNameTaken -> ErrorCode.SyncAccountNameTaken
    FfiErrorCode.SyncAlreadyRegistered -> ErrorCode.SyncAlreadyRegistered
    FfiErrorCode.SyncInviteInvalid -> ErrorCode.SyncInviteInvalid
    FfiErrorCode.SyncRegistrationClosed -> ErrorCode.SyncRegistrationClosed
    FfiErrorCode.SyncLoginFailed -> ErrorCode.SyncLoginFailed
    else -> null
}

private fun FfiErrorCode.syncKeyCode(): ErrorCode? = when (this) {
    FfiErrorCode.SyncRecoveryKeyTypo -> ErrorCode.SyncRecoveryKeyTypo
    FfiErrorCode.SyncRecoveryKeyLastGroupWrong -> ErrorCode.SyncRecoveryKeyLastGroupWrong
    FfiErrorCode.SyncRecoveryKeyUnavailable -> ErrorCode.SyncRecoveryKeyUnavailable
    FfiErrorCode.SyncRecoveryFailed -> ErrorCode.SyncRecoveryFailed
    FfiErrorCode.SyncServerKeyMismatch -> ErrorCode.SyncServerKeyMismatch
    is FfiErrorCode.SyncTamperSuspected -> ErrorCode.SyncTamperSuspected(check.toDomain())
    FfiErrorCode.SyncKeyEpochChanged -> ErrorCode.SyncKeyEpochChanged
    FfiErrorCode.SyncDeviceRevoked -> ErrorCode.SyncDeviceRevoked
    is FfiErrorCode.SyncDeviceLimitReached -> ErrorCode.SyncDeviceLimitReached(max)
    FfiErrorCode.SyncReauthRequired -> ErrorCode.SyncReauthRequired
    else -> null
}

private fun FfiErrorCode.syncServerCode(): ErrorCode? = when (this) {
    FfiErrorCode.SyncClockPoisoned -> ErrorCode.SyncClockPoisoned
    FfiErrorCode.SyncDeviceClockWrong -> ErrorCode.SyncDeviceClockWrong
    is FfiErrorCode.SyncValueTooLarge -> ErrorCode.SyncValueTooLarge(kind.toDomain())
    FfiErrorCode.SyncAccountDeleted -> ErrorCode.SyncAccountDeleted
    FfiErrorCode.SyncAppTooOld -> ErrorCode.SyncAppTooOld
    FfiErrorCode.SyncQuotaExceeded -> ErrorCode.SyncQuotaExceeded
    is FfiErrorCode.SyncRateLimited -> ErrorCode.SyncRateLimited(retryAfterS)
    is FfiErrorCode.SyncUnavailable -> ErrorCode.SyncUnavailable(retryAfterS)
    FfiErrorCode.SyncNetworkFailed -> ErrorCode.SyncNetworkFailed
    FfiErrorCode.SyncServerFailed -> ErrorCode.SyncServerFailed
    else -> null
}

private fun FfiErrorCode.syncStateCode(): ErrorCode? = when (this) {
    FfiErrorCode.SyncCryptoFailed -> ErrorCode.SyncCryptoFailed
    FfiErrorCode.SyncKeystoreFailed -> ErrorCode.SyncKeystoreFailed
    FfiErrorCode.SyncResetPassphraseReused -> ErrorCode.SyncResetPassphraseReused
    FfiErrorCode.SyncResetKeepNeedsConfirmation -> ErrorCode.SyncResetKeepNeedsConfirmation
    FfiErrorCode.SyncNotConfigured -> ErrorCode.SyncNotConfigured
    FfiErrorCode.SyncNotSignedIn -> ErrorCode.SyncNotSignedIn
    FfiErrorCode.SyncIdentityUnknown -> ErrorCode.SyncIdentityUnknown
    FfiErrorCode.SyncSignInReplacesData -> ErrorCode.SyncSignInReplacesData
    FfiErrorCode.SyncAccountEmpty -> ErrorCode.SyncAccountEmpty
    else -> null
}
