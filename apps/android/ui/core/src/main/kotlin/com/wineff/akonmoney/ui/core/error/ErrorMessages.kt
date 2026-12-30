package com.wineff.akonmoney.ui.core.error

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import com.wineff.akonmoney.domain.error.BackupValueProblem
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SavedRateProblem
import com.wineff.akonmoney.ui.core.R

@Composable
fun errorMessage(code: ErrorCode): String = errorMessage(LocalResources.current, code)

fun errorMessage(resources: Resources, code: ErrorCode): String = with(resources) {
    entryMessage(code) ?: tagMessage(code) ?: currencyMessage(code) ?: backupMessage(code)
        ?: csvFileMessage(code) ?: csvRowMessage(code) ?: csvRateMessage(code) ?: syncMessage(code)
        ?: systemMessage(code)
}

private fun Resources.entryMessage(code: ErrorCode): String? = when (code) {
    ErrorCode.AmountInvalid -> getString(R.string.error_amount_invalid)
    ErrorCode.AmountNotPositive -> getString(R.string.error_amount_not_positive)
    ErrorCode.AmountTooLarge -> getString(R.string.error_amount_too_large)
    ErrorCode.DivideByZero -> getString(R.string.error_divide_by_zero)
    ErrorCode.RateInvalid -> getString(R.string.error_rate_invalid)
    ErrorCode.ConversionRoundsToZero -> getString(R.string.error_conversion_rounds_to_zero)
    is ErrorCode.NoteTooLong -> plural(R.plurals.error_note_too_long, code.maxChars)
    ErrorCode.DateInvalid -> getString(R.string.error_date_invalid)
    ErrorCode.IncomeNotPositive -> getString(R.string.error_income_not_positive)
    ErrorCode.RangesRequired -> getString(R.string.error_ranges_required)
    else -> null
}

private fun Resources.tagMessage(code: ErrorCode): String? = when (code) {
    ErrorCode.TagNameRequired -> getString(R.string.error_tag_name_required)
    ErrorCode.CategoryNameRequired -> getString(R.string.error_category_name_required)
    ErrorCode.TagIdNegative -> getString(R.string.error_tag_id_negative)
    ErrorCode.TagNameTaken -> getString(R.string.error_tag_name_taken)
    ErrorCode.TagIdOrNameTaken -> getString(R.string.error_tag_id_or_name_taken)
    ErrorCode.SavedScenariosUnreadable -> getString(R.string.error_saved_scenarios_unreadable)
    ErrorCode.ScenarioNameRequired -> getString(R.string.error_scenario_name_required)
    else -> null
}

private fun Resources.currencyMessage(code: ErrorCode): String? = when (code) {
    is ErrorCode.UnknownCurrency -> getString(R.string.error_unknown_currency, code.code)
    is ErrorCode.RateRequired -> getString(R.string.error_rate_required, code.currency)
    is ErrorCode.RateMissing -> getString(R.string.error_rate_missing, code.currency, code.date)
    is ErrorCode.ExpenseDateUnreadable -> getString(R.string.error_expense_date_unreadable, code.expenseId)
    is ErrorCode.MainCurrencyNeedsDates -> getString(R.string.error_main_currency_needs_dates)
    ErrorCode.RateServiceUnreachable -> getString(R.string.error_rate_service_unreachable)
    is ErrorCode.RateServiceRefused -> getString(R.string.error_rate_service_refused, code.status)
    ErrorCode.RateAnswerInvalid -> getString(R.string.error_rate_answer_invalid)
    else -> null
}

private fun Resources.backupMessage(code: ErrorCode): String? = when (code) {
    is ErrorCode.SchemaTooNew -> getString(R.string.error_schema_too_new, code.version, code.supported)
    ErrorCode.BackupUnreadable -> getString(R.string.error_backup_unreadable)
    ErrorCode.BackupIntegrityFailed, ErrorCode.BackupForeignKeysFailed -> getString(R.string.error_backup_damaged)
    is ErrorCode.BackupSchemaUnsupported -> getString(R.string.error_backup_schema_unsupported, code.version)
    is ErrorCode.BackupSchemaMismatch -> getString(R.string.error_backup_schema_unsupported, code.found)
    is ErrorCode.BackupTableMissing -> getString(R.string.error_backup_table_missing, code.table)
    is ErrorCode.BackupExpenseValue -> getString(expenseValueMessage(code.problem), code.expenseId, code.column)
    is ErrorCode.BackupSavedRateValue -> getString(savedRateValueMessage(code.problem), code.rateId, code.column)
    ErrorCode.BackupMainCurrencyUnknown -> getString(R.string.error_backup_main_currency_unknown)
    else -> null
}

private fun expenseValueMessage(problem: BackupValueProblem): Int = when (problem) {
    BackupValueProblem.NonInteger -> R.string.error_backup_expense_non_integer
    BackupValueProblem.Unknown -> R.string.error_backup_expense_unknown
    BackupValueProblem.ExponentOutOfRange -> R.string.error_backup_expense_out_of_range
    BackupValueProblem.Malformed -> R.string.error_backup_expense_malformed
    BackupValueProblem.Unreadable -> R.string.error_backup_expense_unreadable
}

private fun savedRateValueMessage(problem: SavedRateProblem): Int = when (problem) {
    SavedRateProblem.Unknown -> R.string.error_backup_saved_rate_unknown
    SavedRateProblem.Malformed -> R.string.error_backup_saved_rate_malformed
}

private fun Resources.csvFileMessage(code: ErrorCode): String? = when (code) {
    ErrorCode.CsvNotUtf8 -> getString(R.string.error_csv_not_utf8)
    ErrorCode.CsvEmpty -> getString(R.string.error_csv_empty)
    ErrorCode.CsvUnterminatedQuote -> getString(R.string.error_csv_unterminated_quote)
    is ErrorCode.CsvColumnMissing -> getString(R.string.error_csv_column_missing, code.column)
    is ErrorCode.CsvUnknownTagId -> getString(R.string.error_csv_unknown_tag_id, code.id)
    ErrorCode.CsvExportEmpty -> getString(R.string.error_csv_export_empty)
    ErrorCode.CsvColumnsRequired -> getString(R.string.error_csv_columns_required)
    else -> null
}

private fun Resources.csvRowMessage(code: ErrorCode): String? = when (code) {
    is ErrorCode.CsvFieldRequired -> getString(R.string.error_csv_field_required, code.line, code.column)

    is ErrorCode.CsvUnknownCurrency -> getString(R.string.error_csv_unknown_currency, code.line, code.code)

    is ErrorCode.CsvExponentInvalid -> getString(R.string.error_csv_exponent_invalid, code.line)

    is ErrorCode.CsvExponentMismatch ->
        getString(R.string.error_csv_exponent_mismatch, code.line, code.declared, code.currency, code.exponent)

    is ErrorCode.CsvExponentTooLarge -> getString(R.string.error_csv_exponent_too_large, code.line, code.max)

    is ErrorCode.CsvAmountInvalid -> getString(R.string.error_csv_amount_invalid, code.line)

    is ErrorCode.CsvAmountTooPrecise ->
        plural(R.plurals.error_csv_amount_too_precise, code.exponent, code.line, code.exponent)

    is ErrorCode.CsvAmountTooLarge -> getString(R.string.error_csv_amount_too_large, code.line)

    is ErrorCode.CsvDateInvalid -> getString(R.string.error_csv_date_invalid, code.line)

    else -> null
}

private fun Resources.csvRateMessage(code: ErrorCode): String? = csvRateColumnMessage(code) ?: csvRateRowMessage(code)

private fun Resources.csvRateColumnMessage(code: ErrorCode): String? = when (code) {
    is ErrorCode.CsvUnknownRateSource -> getString(R.string.error_csv_unknown_rate_source, code.line, code.rateSource)
    is ErrorCode.CsvRateSourceRequired -> getString(R.string.error_csv_rate_source_required, code.line)
    is ErrorCode.CsvUnknownMainCurrency -> getString(R.string.error_csv_unknown_main_currency, code.line, code.code)
    is ErrorCode.CsvMainAmountInvalid -> getString(R.string.error_csv_main_amount_invalid, code.line)
    is ErrorCode.CsvRateInvalid -> getString(R.string.error_csv_rate_invalid, code.line)
    is ErrorCode.CsvRateDateInvalid -> getString(R.string.error_csv_rate_date_invalid, code.line)
    else -> null
}

private fun Resources.csvRateRowMessage(code: ErrorCode): String? = when (code) {
    is ErrorCode.CsvMainCurrencyMismatch ->
        getString(R.string.error_csv_main_currency_mismatch, code.line, code.rowMain, code.main)

    is ErrorCode.CsvMainAmountMismatch ->
        getString(R.string.error_csv_main_amount_mismatch, code.line, code.expected, code.converted)

    is ErrorCode.CsvRateSourceNotForMain ->
        getString(R.string.error_csv_rate_source_not_for_main, code.line, code.rateSource, code.main)

    is ErrorCode.CsvMainAmountNotAmount ->
        getString(R.string.error_csv_main_amount_not_amount, code.line, code.mainAmount, code.amount, code.main)

    is ErrorCode.CsvRateRequired -> getString(R.string.error_csv_rate_required, code.line, code.currency, code.main)

    is ErrorCode.CsvSameSourceForeign -> getString(R.string.error_csv_same_source_foreign, code.line, code.main)

    is ErrorCode.CsvMainColumnsRequired ->
        getString(R.string.error_csv_main_columns_required, code.line, code.currency)

    else -> null
}

private fun Resources.syncMessage(code: ErrorCode): String? =
    syncPassphraseMessage(code) ?: syncKeyMessage(code) ?: syncServerMessage(code) ?: syncStateMessage(code)

private fun Resources.syncPassphraseMessage(code: ErrorCode): String? = when (code) {
    is ErrorCode.SyncPassphraseTooShort -> getString(R.string.error_sync_passphrase_too_short, code.min)
    is ErrorCode.SyncPassphraseTooLong -> getString(R.string.error_sync_passphrase_too_long, code.max)
    ErrorCode.SyncPassphraseBlocklisted -> getString(R.string.error_sync_passphrase_blocklisted)
    ErrorCode.SyncPassphraseWeak -> getString(R.string.error_sync_passphrase_weak)
    ErrorCode.SyncPassphraseUnchanged -> getString(R.string.error_sync_passphrase_unchanged)
    is ErrorCode.SyncAccountNameInvalid -> getString(R.string.error_sync_account_name_invalid, code.min, code.max)
    ErrorCode.SyncAccountNameTaken -> getString(R.string.error_sync_account_name_taken)
    ErrorCode.SyncAlreadyRegistered -> getString(R.string.error_sync_already_registered)
    ErrorCode.SyncInviteInvalid -> getString(R.string.error_sync_invite_invalid)
    ErrorCode.SyncRegistrationClosed -> getString(R.string.error_sync_registration_closed)
    ErrorCode.SyncLoginFailed -> getString(R.string.error_sync_login_failed)
    else -> null
}

private fun Resources.syncKeyMessage(code: ErrorCode): String? = when (code) {
    ErrorCode.SyncRecoveryKeyTypo -> getString(R.string.error_sync_recovery_key_typo)
    ErrorCode.SyncRecoveryKeyLastGroupWrong -> getString(R.string.error_sync_recovery_key_last_group_wrong)
    ErrorCode.SyncRecoveryKeyUnavailable -> getString(R.string.error_sync_recovery_key_unavailable)
    ErrorCode.SyncRecoveryFailed -> getString(R.string.error_sync_recovery_failed)
    ErrorCode.SyncServerKeyMismatch -> getString(R.string.error_sync_server_key_mismatch)
    is ErrorCode.SyncTamperSuspected -> getString(R.string.error_sync_tamper_suspected)
    ErrorCode.SyncKeyEpochChanged -> getString(R.string.error_sync_key_epoch_changed)
    ErrorCode.SyncDeviceRevoked -> getString(R.string.error_sync_device_revoked)
    is ErrorCode.SyncDeviceLimitReached -> getString(R.string.error_sync_device_limit_reached, code.max)
    ErrorCode.SyncReauthRequired -> getString(R.string.error_sync_reauth_required)
    else -> null
}

private fun Resources.syncServerMessage(code: ErrorCode): String? = when (code) {
    ErrorCode.SyncClockPoisoned -> getString(R.string.error_sync_clock_poisoned)
    ErrorCode.SyncDeviceClockWrong -> getString(R.string.error_sync_device_clock_wrong)
    is ErrorCode.SyncValueTooLarge -> getString(R.string.error_sync_value_too_large)
    ErrorCode.SyncAccountDeleted -> getString(R.string.error_sync_account_deleted)
    ErrorCode.SyncAppTooOld -> getString(R.string.error_sync_app_too_old)
    ErrorCode.SyncQuotaExceeded -> getString(R.string.error_sync_quota_exceeded)
    is ErrorCode.SyncRateLimited -> getString(R.string.error_sync_rate_limited, code.retryAfterS)
    is ErrorCode.SyncUnavailable -> getString(R.string.error_sync_unavailable, code.retryAfterS)
    ErrorCode.SyncNetworkFailed -> getString(R.string.error_sync_network_failed)
    ErrorCode.SyncServerFailed -> getString(R.string.error_sync_server_failed)
    else -> null
}

private fun Resources.syncStateMessage(code: ErrorCode): String? = when (code) {
    ErrorCode.SyncCryptoFailed -> getString(R.string.error_sync_crypto_failed)
    ErrorCode.SyncKeystoreFailed -> getString(R.string.error_sync_keystore_failed)
    ErrorCode.SyncResetPassphraseReused -> getString(R.string.error_sync_reset_passphrase_reused)
    ErrorCode.SyncResetKeepNeedsConfirmation -> getString(R.string.error_sync_reset_keep_needs_confirmation)
    ErrorCode.SyncNotConfigured -> getString(R.string.error_sync_not_configured)
    ErrorCode.SyncNotSignedIn -> getString(R.string.error_sync_not_signed_in)
    ErrorCode.SyncIdentityUnknown -> getString(R.string.error_sync_identity_unknown)
    ErrorCode.SyncSignInReplacesData -> getString(R.string.error_sync_sign_in_replaces_data)
    ErrorCode.SyncAccountEmpty -> getString(R.string.error_sync_account_empty)
    else -> null
}

private fun Resources.systemMessage(code: ErrorCode): String = when (code) {
    ErrorCode.NotFound -> getString(R.string.error_not_found)
    ErrorCode.FileFailed -> getString(R.string.error_file_failed)
    ErrorCode.StoredDataMalformed -> getString(R.string.error_stored_data_malformed)
    ErrorCode.StoredValueMalformed -> getString(R.string.error_stored_value_malformed)
    ErrorCode.ScanReaderFailed -> getString(R.string.error_scan_reader_failed)
    else -> getString(R.string.error_generic)
}

private fun Resources.plural(id: Int, count: Long, vararg args: Any): String {
    val quantity = count.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    return if (args.isEmpty()) getQuantityString(id, quantity, count) else getQuantityString(id, quantity, *args)
}
