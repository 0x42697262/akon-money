package com.wineff.akonmoney.ui.core.error

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.BackupValueProblem
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SavedRateProblem
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.error.SyncTamperCheck
import com.wineff.akonmoney.ui.core.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

private const val LINE = 3L
private const val ID = 7L
private const val SCHEMA = 9L
private const val SUPPORTED = 7L
private const val NOTE_LIMIT = 64L
private const val HTTP_NOT_FOUND = 404
private const val SYNC_VALUE = 12L
private const val SYNC_MAX = 64L

private enum class Reads { Specific, Generic }

private fun expectedReading(code: ErrorCode): Reads = when (code) {
    ErrorCode.AmountInvalid -> Reads.Specific
    ErrorCode.AmountNotPositive -> Reads.Specific
    ErrorCode.AmountTooLarge -> Reads.Specific
    ErrorCode.DivideByZero -> Reads.Specific
    ErrorCode.RateInvalid -> Reads.Specific
    ErrorCode.ConversionRoundsToZero -> Reads.Specific
    is ErrorCode.NoteTooLong -> Reads.Specific
    ErrorCode.DateInvalid -> Reads.Specific
    ErrorCode.TagNameRequired -> Reads.Specific
    ErrorCode.CategoryNameRequired -> Reads.Specific
    ErrorCode.TagIdNegative -> Reads.Specific
    ErrorCode.TagNameTaken -> Reads.Specific
    ErrorCode.TagIdOrNameTaken -> Reads.Specific
    is ErrorCode.UnknownCurrency -> Reads.Specific
    is ErrorCode.RateRequired -> Reads.Specific
    is ErrorCode.RateMissing -> Reads.Specific
    is ErrorCode.ExpenseDateUnreadable -> Reads.Specific
    is ErrorCode.MainCurrencyNeedsDates -> Reads.Specific
    ErrorCode.AppStateKeyBlank -> Reads.Generic
    ErrorCode.SavedScenariosUnreadable -> Reads.Specific
    ErrorCode.ScenarioNameRequired -> Reads.Specific
    is ErrorCode.SchemaTooNew -> Reads.Specific
    ErrorCode.BackupUnreadable -> Reads.Specific
    ErrorCode.BackupIntegrityFailed -> Reads.Specific
    ErrorCode.BackupForeignKeysFailed -> Reads.Specific
    is ErrorCode.BackupSchemaUnsupported -> Reads.Specific
    is ErrorCode.BackupSchemaMismatch -> Reads.Specific
    is ErrorCode.BackupTableMissing -> Reads.Specific
    is ErrorCode.BackupExpenseValue -> Reads.Specific
    is ErrorCode.BackupSavedRateValue -> Reads.Specific
    ErrorCode.BackupMainCurrencyUnknown -> Reads.Specific
    ErrorCode.CsvNotUtf8 -> Reads.Specific
    ErrorCode.CsvEmpty -> Reads.Specific
    ErrorCode.CsvUnterminatedQuote -> Reads.Specific
    is ErrorCode.CsvColumnMissing -> Reads.Specific
    is ErrorCode.CsvFieldRequired -> Reads.Specific
    is ErrorCode.CsvUnknownCurrency -> Reads.Specific
    is ErrorCode.CsvExponentInvalid -> Reads.Specific
    is ErrorCode.CsvExponentMismatch -> Reads.Specific
    is ErrorCode.CsvExponentTooLarge -> Reads.Specific
    is ErrorCode.CsvAmountInvalid -> Reads.Specific
    is ErrorCode.CsvAmountTooPrecise -> Reads.Specific
    is ErrorCode.CsvAmountTooLarge -> Reads.Specific
    is ErrorCode.CsvDateInvalid -> Reads.Specific
    is ErrorCode.CsvUnknownRateSource -> Reads.Specific
    is ErrorCode.CsvRateSourceRequired -> Reads.Specific
    is ErrorCode.CsvUnknownMainCurrency -> Reads.Specific
    is ErrorCode.CsvMainAmountInvalid -> Reads.Specific
    is ErrorCode.CsvMainCurrencyMismatch -> Reads.Specific
    is ErrorCode.CsvMainAmountMismatch -> Reads.Specific
    is ErrorCode.CsvRateSourceNotForMain -> Reads.Specific
    is ErrorCode.CsvMainAmountNotAmount -> Reads.Specific
    is ErrorCode.CsvRateRequired -> Reads.Specific
    is ErrorCode.CsvSameSourceForeign -> Reads.Specific
    is ErrorCode.CsvRateInvalid -> Reads.Specific
    is ErrorCode.CsvRateDateInvalid -> Reads.Specific
    is ErrorCode.CsvMainColumnsRequired -> Reads.Specific
    is ErrorCode.CsvUnknownTagId -> Reads.Specific
    ErrorCode.CsvExportEmpty -> Reads.Specific
    ErrorCode.CsvColumnsRequired -> Reads.Specific
    ErrorCode.ZoneUnknown -> Reads.Generic
    ErrorCode.ReportDateInvalid -> Reads.Generic
    ErrorCode.RangesRequired -> Reads.Specific
    ErrorCode.IncomeMonthInvalid -> Reads.Generic
    ErrorCode.IncomeNotPositive -> Reads.Specific
    ErrorCode.NotFound -> Reads.Specific
    ErrorCode.StorageFailed -> Reads.Generic
    ErrorCode.FileFailed -> Reads.Specific
    ErrorCode.ConnectionUnavailable -> Reads.Generic
    ErrorCode.StoredDataMalformed -> Reads.Specific
    ErrorCode.StoredValueMalformed -> Reads.Specific
    ErrorCode.RateServiceUnreachable -> Reads.Specific
    is ErrorCode.RateServiceRefused -> Reads.Specific
    ErrorCode.RateAnswerInvalid -> Reads.Specific
    ErrorCode.ScanReaderFailed -> Reads.Specific
    is ErrorCode.SyncPassphraseTooShort -> Reads.Specific
    is ErrorCode.SyncPassphraseTooLong -> Reads.Specific
    ErrorCode.SyncPassphraseBlocklisted -> Reads.Specific
    ErrorCode.SyncPassphraseWeak -> Reads.Specific
    ErrorCode.SyncPassphraseUnchanged -> Reads.Specific
    is ErrorCode.SyncAccountNameInvalid -> Reads.Specific
    ErrorCode.SyncAccountNameTaken -> Reads.Specific
    ErrorCode.SyncAlreadyRegistered -> Reads.Specific
    ErrorCode.SyncInviteInvalid -> Reads.Specific
    ErrorCode.SyncRegistrationClosed -> Reads.Specific
    ErrorCode.SyncLoginFailed -> Reads.Specific
    ErrorCode.SyncRecoveryKeyTypo -> Reads.Specific
    ErrorCode.SyncRecoveryKeyLastGroupWrong -> Reads.Specific
    ErrorCode.SyncRecoveryKeyUnavailable -> Reads.Specific
    ErrorCode.SyncRecoveryFailed -> Reads.Specific
    ErrorCode.SyncServerKeyMismatch -> Reads.Specific
    is ErrorCode.SyncTamperSuspected -> Reads.Specific
    ErrorCode.SyncKeyEpochChanged -> Reads.Specific
    ErrorCode.SyncDeviceRevoked -> Reads.Specific
    is ErrorCode.SyncDeviceLimitReached -> Reads.Specific
    ErrorCode.SyncReauthRequired -> Reads.Specific
    ErrorCode.SyncClockPoisoned -> Reads.Specific
    ErrorCode.SyncDeviceClockWrong -> Reads.Specific
    is ErrorCode.SyncValueTooLarge -> Reads.Specific
    ErrorCode.SyncAccountDeleted -> Reads.Specific
    ErrorCode.SyncAppTooOld -> Reads.Specific
    ErrorCode.SyncQuotaExceeded -> Reads.Specific
    is ErrorCode.SyncRateLimited -> Reads.Specific
    is ErrorCode.SyncUnavailable -> Reads.Specific
    ErrorCode.SyncNetworkFailed -> Reads.Specific
    ErrorCode.SyncServerFailed -> Reads.Specific
    ErrorCode.SyncCryptoFailed -> Reads.Specific
    ErrorCode.SyncKeystoreFailed -> Reads.Specific
    ErrorCode.SyncResetPassphraseReused -> Reads.Specific
    ErrorCode.SyncResetKeepNeedsConfirmation -> Reads.Specific
    ErrorCode.SyncNotConfigured -> Reads.Specific
    ErrorCode.SyncNotSignedIn -> Reads.Specific
    ErrorCode.SyncIdentityUnknown -> Reads.Specific
    ErrorCode.SyncSignInReplacesData -> Reads.Specific
    ErrorCode.SyncAccountEmpty -> Reads.Specific
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ErrorMessagesTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun assertMessages(vararg expected: Pair<ErrorCode, String>) {
        val generic = resources.getString(R.string.error_generic)
        expected.forEach { (code, message) ->
            assertEquals(message, errorMessage(resources, code), code.toString())
            val reading = if (message == generic) Reads.Generic else Reads.Specific
            assertEquals(expectedReading(code), reading, code.toString())
        }
    }

    @Test
    fun `amount and entry codes read as their rule`() {
        assertMessages(
            ErrorCode.AmountInvalid to "Enter an amount like 245 or 120+35*2",
            ErrorCode.AmountNotPositive to "Amount must be positive",
            ErrorCode.AmountTooLarge to "Amount is too large",
            ErrorCode.DivideByZero to "Can’t divide by zero",
            ErrorCode.RateInvalid to "Exchange rate must be a positive number like 63.81",
            ErrorCode.ConversionRoundsToZero to "Converted amount rounds to zero",
            ErrorCode.NoteTooLong(NOTE_LIMIT) to "Notes can be at most 64 characters",
            ErrorCode.NoteTooLong(1) to "Notes can be at most 1 character",
            ErrorCode.DateInvalid to "That date isn’t valid",
            ErrorCode.IncomeNotPositive to "Income must be positive",
            ErrorCode.RangesRequired to "Pick at least one date range",
        )
    }

    @Test
    fun `tag codes read as their rule`() {
        assertMessages(
            ErrorCode.TagNameRequired to "Tag name is required",
            ErrorCode.CategoryNameRequired to "Category name is required",
            ErrorCode.TagIdNegative to "Tag ID must be a non-negative integer",
            ErrorCode.TagNameTaken to "A tag with that name already exists",
            ErrorCode.TagIdOrNameTaken to "A tag with that ID or name already exists",
            ErrorCode.SavedScenariosUnreadable to
                "Your saved what-ifs are in a format this app can’t read, so they were left as they are.",
            ErrorCode.ScenarioNameRequired to "Give the what-if a name",
        )
    }

    @Test
    fun `currency and rate codes name the currency, date and status`() {
        assertMessages(
            ErrorCode.UnknownCurrency("XXX") to "Unknown currency: XXX",
            ErrorCode.RateRequired("USD") to "USD needs an exchange rate",
            ErrorCode.RateMissing("USD", "2026-07-07") to "No exchange rate for USD on 2026-07-07",
            ErrorCode.ExpenseDateUnreadable(ID) to "Expense 7 has a date the app can’t read",
            ErrorCode.MainCurrencyNeedsDates(ID) to
                "Some expenses need a date first. Pick their dates in More › Needs a date, then try again.",
            ErrorCode.RateServiceUnreachable to "Couldn’t reach the exchange rate service",
            ErrorCode.RateServiceRefused(HTTP_NOT_FOUND) to
                "The exchange rate service answered with an error (HTTP 404)",
            ErrorCode.RateAnswerInvalid to "The exchange rate service sent an answer the app can’t read",
        )
    }

    @Test
    fun `backup codes name the version, table, row and column`() {
        assertMessages(
            ErrorCode.SchemaTooNew(SCHEMA, SUPPORTED) to
                "This data comes from a newer app version (schema v9; this app reads up to v7)",
            ErrorCode.BackupUnreadable to "This file isn’t a backup the app can read",
            ErrorCode.BackupIntegrityFailed to "This backup is damaged",
            ErrorCode.BackupForeignKeysFailed to "This backup is damaged",
            ErrorCode.BackupSchemaUnsupported(SCHEMA) to "This backup’s schema v9 isn’t supported",
            ErrorCode.BackupSchemaMismatch(SUPPORTED, SCHEMA) to "This backup’s schema v9 isn’t supported",
            ErrorCode.BackupTableMissing("expenses") to "This backup has no expenses table",
            ErrorCode.BackupExpenseValue(ID, "amount_minor", BackupValueProblem.NonInteger) to
                "This backup can’t be restored: expense 7 has a non-integer amount_minor",
            ErrorCode.BackupExpenseValue(ID, "currency_code", BackupValueProblem.Unknown) to
                "This backup can’t be restored: expense 7 has an unknown currency_code",
            ErrorCode.BackupExpenseValue(ID, "currency_exponent", BackupValueProblem.ExponentOutOfRange) to
                "This backup can’t be restored: expense 7 has a currency_exponent outside the supported range",
            ErrorCode.BackupExpenseValue(ID, "rate_date", BackupValueProblem.Malformed) to
                "This backup can’t be restored: expense 7 has a malformed rate_date",
            ErrorCode.BackupExpenseValue(ID, "spent_at", BackupValueProblem.Unreadable) to
                "This backup can’t be restored: expense 7 has an unreadable spent_at",
            ErrorCode.BackupSavedRateValue(ID, "from_code", SavedRateProblem.Unknown) to
                "This backup can’t be restored: saved exchange rate 7 has an unknown from_code",
            ErrorCode.BackupSavedRateValue(ID, "rate_date", SavedRateProblem.Malformed) to
                "This backup can’t be restored: saved exchange rate 7 has a malformed rate_date",
            ErrorCode.BackupMainCurrencyUnknown to
                "This backup can’t be restored: its main currency isn’t a known currency",
        )
    }

    @Test
    fun `csv file codes read as their rule`() {
        assertMessages(
            ErrorCode.CsvNotUtf8 to "The CSV file must be UTF-8",
            ErrorCode.CsvEmpty to "The CSV file is empty",
            ErrorCode.CsvUnterminatedQuote to "The CSV file has an unterminated quoted field",
            ErrorCode.CsvColumnMissing("tags") to "The CSV file needs a tags column",
            ErrorCode.CsvUnknownTagId(ID) to "Unknown tag ID 7",
            ErrorCode.CsvExportEmpty to "There’s nothing to export",
            ErrorCode.CsvColumnsRequired to "Select at least one CSV column",
        )
    }

    @Test
    fun `csv row codes name the line and the value`() {
        assertMessages(
            ErrorCode.CsvFieldRequired(LINE, "spent_at") to "Line 3: spent_at is required",
            ErrorCode.CsvUnknownCurrency(LINE, "XXX") to "Line 3: unknown currency XXX",
            ErrorCode.CsvExponentInvalid(LINE) to "Line 3: currency_exponent is invalid",
            ErrorCode.CsvExponentMismatch(LINE, 2, "JPY", 0) to "Line 3: currency_exponent 2 doesn’t match JPY (0)",
            ErrorCode.CsvExponentTooLarge(LINE, 18) to "Line 3: currency_exponent can be at most 18",
            ErrorCode.CsvAmountInvalid(LINE) to "Line 3: amount_minor is invalid",
            ErrorCode.CsvAmountTooPrecise(LINE, 2) to "Line 3: amount_minor has more than 2 decimal places",
            ErrorCode.CsvAmountTooPrecise(LINE, 1) to "Line 3: amount_minor has more than 1 decimal place",
            ErrorCode.CsvAmountTooLarge(LINE) to "Line 3: amount_minor is too large",
            ErrorCode.CsvDateInvalid(LINE) to "Line 3: spent_at must be RFC3339, YYYY-MM-DD, or YYYY/MM/DD",
        )
    }

    @Test
    fun `csv rate column codes name the line and the value`() {
        assertMessages(
            ErrorCode.CsvUnknownRateSource(LINE, "bank") to "Line 3: unknown rate_source bank",
            ErrorCode.CsvRateSourceRequired(LINE) to "Line 3: rate_source is required with an exchange_rate",
            ErrorCode.CsvUnknownMainCurrency(LINE, "QQQ") to "Line 3: unknown main_currency_code QQQ",
            ErrorCode.CsvMainAmountInvalid(LINE) to "Line 3: main_amount_minor is invalid",
            ErrorCode.CsvRateInvalid(LINE) to "Line 3: exchange_rate is invalid",
            ErrorCode.CsvRateDateInvalid(LINE) to "Line 3: rate_date must be YYYY-MM-DD or YYYY/MM/DD",
        )
    }

    @Test
    fun `csv rate row codes name the line, currencies and amounts`() {
        assertMessages(
            ErrorCode.CsvMainCurrencyMismatch(LINE, "USD", "PHP") to
                "Line 3: main_currency_code USD doesn’t match the main currency PHP; " +
                "switch the main currency before importing",
            ErrorCode.CsvMainAmountMismatch(LINE, 127_627, 127_626) to
                "Line 3: main_amount_minor 127627 doesn’t match 127626 from the exchange rate",
            ErrorCode.CsvRateSourceNotForMain(LINE, "ecb", "PHP") to
                "Line 3: rate_source ecb doesn’t fit a PHP row; check its currency_code",
            ErrorCode.CsvMainAmountNotAmount(LINE, 999, 1_234, "PHP") to
                "Line 3: main_amount_minor 999 doesn’t match amount_minor 1234 of a PHP row; check its currency_code",
            ErrorCode.CsvRateRequired(LINE, "USD", "PHP") to
                "Line 3: USD rows need an exchange rate; only PHP rows can be imported",
            ErrorCode.CsvSameSourceForeign(LINE, "PHP") to "Line 3: rate_source same is only for PHP rows",
            ErrorCode.CsvMainColumnsRequired(LINE, "USD") to
                "Line 3: USD rows with an exchange_rate need main_amount_minor and main_currency_code",
        )
    }

    @Test
    fun `sync codes read as their cause and what to do`() {
        assertMessages(
            ErrorCode.SyncPassphraseTooShort(SYNC_VALUE) to
                "Use at least 12 characters",
            ErrorCode.SyncPassphraseTooLong(SYNC_MAX) to
                "Use at most 64 characters",
            ErrorCode.SyncPassphraseBlocklisted to
                "This is on a list of common passwords. Pick something else.",
            ErrorCode.SyncPassphraseWeak to
                "This passphrase is too easy to guess. Add another word.",
            ErrorCode.SyncPassphraseUnchanged to
                "The new passphrase is the same as the current one",
            ErrorCode.SyncAccountNameInvalid(SYNC_VALUE, SYNC_MAX) to
                "Account names have 12 to 64 characters",
            ErrorCode.SyncAccountNameTaken to
                "That account name is taken. Choose another.",
            ErrorCode.SyncAlreadyRegistered to
                "Your account was created. Sign in to continue.",
            ErrorCode.SyncLoginFailed to
                "Wrong account name or passphrase",
            ErrorCode.SyncRecoveryKeyTypo to
                "This key has a typo. Check each group against your copy.",
            ErrorCode.SyncRecoveryKeyLastGroupWrong to
                "That isn’t the last group. Check your copy.",
            ErrorCode.SyncRecoveryKeyUnavailable to
                "This recovery key can’t be shown again. Create a new one.",
            ErrorCode.SyncRecoveryFailed to
                "Wrong account name or recovery key",
            ErrorCode.SyncServerKeyMismatch to
                "The sync server isn’t the one this app trusts. Sync stopped.",
            ErrorCode.SyncTamperSuspected(SyncTamperCheck.Rollback) to
                "The sync server sent data that doesn’t add up. Sync stopped to protect your data.",
            ErrorCode.SyncKeyEpochChanged to
                "Your account’s keys changed. Sign in again to keep syncing.",
            ErrorCode.SyncDeviceRevoked to
                "This device was signed out. Sign in again to keep syncing.",
            ErrorCode.SyncDeviceLimitReached(SYNC_VALUE) to
                "Your account already has 12 devices. Remove one first.",
            ErrorCode.SyncReauthRequired to
                "Enter your passphrase again to continue",
            ErrorCode.SyncClockPoisoned to
                "Some data has a date far in the future. Rotate keys to fix it.",
            ErrorCode.SyncDeviceClockWrong to
                "This phone’s clock is wrong. Set the correct time and try again.",
            ErrorCode.SyncValueTooLarge(SyncEntityKind.Setting) to
                "A value is too large to sync",
            ErrorCode.SyncAccountDeleted to
                "This account was deleted on another device",
            ErrorCode.SyncAppTooOld to
                "Update the app to keep syncing",
            ErrorCode.SyncQuotaExceeded to
                "Your account is out of space on the sync server",
            ErrorCode.SyncRateLimited(SYNC_VALUE) to
                "Too many tries. Try again in 12 s.",
            ErrorCode.SyncUnavailable(SYNC_VALUE) to
                "The sync server is busy. Try again in 12 s.",
            ErrorCode.SyncNetworkFailed to
                "Couldn’t reach the sync server. Check your connection.",
            ErrorCode.SyncServerFailed to
                "The sync server refused the request",
            ErrorCode.SyncCryptoFailed to
                "Encryption failed on this phone. Try again.",
            ErrorCode.SyncKeystoreFailed to
                "This phone’s secure key storage failed. Try again.",
            ErrorCode.SyncResetPassphraseReused to
                "Choose a passphrase other than the one you just used",
            ErrorCode.SyncResetKeepNeedsConfirmation to
                "Confirm that you want to keep this passphrase",
            ErrorCode.SyncNotConfigured to
                "Sync isn’t available in this build",
            ErrorCode.SyncNotSignedIn to
                "Sign in to sync",
            ErrorCode.SyncIdentityUnknown to
                "This phone’s sync sign-in can’t be read. Sign in again; your data stays.",
            ErrorCode.SyncSignInReplacesData to
                "Signing in replaces this phone’s data. A backup is saved first.",
            ErrorCode.SyncAccountEmpty to
                "This account has no data yet. This phone’s data becomes the account’s.",
        )
    }

    @Test
    fun `registration refusals say what happened and who to ask`() {
        assertMessages(
            ErrorCode.SyncInviteInvalid to
                "This server needs a valid invite code. An empty, mistyped, used or expired one " +
                "doesn’t work: ask the server’s owner for a new one.",
            ErrorCode.SyncRegistrationClosed to
                "This server isn’t taking new accounts. Ask the server’s owner.",
        )
    }

    @Test
    fun `system codes read as their cause and internal ones as the generic message`() {
        assertMessages(
            ErrorCode.NotFound to "That item no longer exists",
            ErrorCode.FileFailed to "Couldn’t read or write the file",
            ErrorCode.StoredDataMalformed to "Some saved data couldn’t be read",
            ErrorCode.StoredValueMalformed to "A saved setting couldn’t be read",
            ErrorCode.ScanReaderFailed to
                "The text reader stopped on this phone. Try again, or add the expenses by hand.",
            ErrorCode.StorageFailed to "Something went wrong",
            ErrorCode.ConnectionUnavailable to "Something went wrong",
            ErrorCode.AppStateKeyBlank to "Something went wrong",
            ErrorCode.ZoneUnknown to "Something went wrong",
            ErrorCode.ReportDateInvalid to "Something went wrong",
            ErrorCode.IncomeMonthInvalid to "Something went wrong",
        )
    }
}
