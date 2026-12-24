package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ffi.BackupValueProblem
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.InternalException
import com.wineff.akonmoney.ffi.SavedRateProblem
import java.io.FileNotFoundException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import com.wineff.akonmoney.domain.error.BackupValueProblem as DomainProblem
import com.wineff.akonmoney.domain.error.SavedRateProblem as DomainSavedRateProblem
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private const val LINE = 3L
private const val SECOND = 4L
private const val ID = 7L
private const val SYNTHETIC_PATH = "content://synthetic.provider/document/private-name.db"

private fun expectedProblem(problem: BackupValueProblem): DomainProblem = when (problem) {
    BackupValueProblem.NON_INTEGER -> DomainProblem.NonInteger
    BackupValueProblem.UNKNOWN -> DomainProblem.Unknown
    BackupValueProblem.EXPONENT_OUT_OF_RANGE -> DomainProblem.ExponentOutOfRange
    BackupValueProblem.MALFORMED -> DomainProblem.Malformed
    BackupValueProblem.UNREADABLE -> DomainProblem.Unreadable
}

private fun expectedSavedRateProblem(problem: SavedRateProblem): DomainSavedRateProblem = when (problem) {
    SavedRateProblem.UNKNOWN -> DomainSavedRateProblem.Unknown
    SavedRateProblem.MALFORMED -> DomainSavedRateProblem.Malformed
}

private fun expectedDomain(code: FfiErrorCode): ErrorCode = when (code) {
    FfiErrorCode.AmountInvalid -> ErrorCode.AmountInvalid

    FfiErrorCode.AmountNotPositive -> ErrorCode.AmountNotPositive

    FfiErrorCode.AmountTooLarge -> ErrorCode.AmountTooLarge

    FfiErrorCode.DivideByZero -> ErrorCode.DivideByZero

    FfiErrorCode.RateInvalid -> ErrorCode.RateInvalid

    FfiErrorCode.ConversionRoundsToZero -> ErrorCode.ConversionRoundsToZero

    is FfiErrorCode.NoteTooLong -> ErrorCode.NoteTooLong(code.maxChars)

    FfiErrorCode.DateInvalid -> ErrorCode.DateInvalid

    FfiErrorCode.TagNameRequired -> ErrorCode.TagNameRequired

    FfiErrorCode.CategoryNameRequired -> ErrorCode.CategoryNameRequired

    FfiErrorCode.TagIdNegative -> ErrorCode.TagIdNegative

    FfiErrorCode.TagNameTaken -> ErrorCode.TagNameTaken

    FfiErrorCode.TagIdOrNameTaken -> ErrorCode.TagIdOrNameTaken

    is FfiErrorCode.UnknownCurrency -> ErrorCode.UnknownCurrency(code.code)

    is FfiErrorCode.RateRequired -> ErrorCode.RateRequired(code.currency)

    is FfiErrorCode.RateMissing -> ErrorCode.RateMissing(code.currency, code.date)

    is FfiErrorCode.ExpenseDateUnreadable -> ErrorCode.ExpenseDateUnreadable(code.expenseId)

    is FfiErrorCode.MainCurrencyNeedsDates -> ErrorCode.MainCurrencyNeedsDates(code.expenseId)

    FfiErrorCode.AppStateKeyBlank -> ErrorCode.AppStateKeyBlank

    FfiErrorCode.SavedScenariosUnreadable -> ErrorCode.SavedScenariosUnreadable

    FfiErrorCode.ScenarioNameRequired -> ErrorCode.ScenarioNameRequired

    is FfiErrorCode.SchemaTooNew -> ErrorCode.SchemaTooNew(code.version, code.supported)

    is FfiErrorCode.BackupUnreadable -> ErrorCode.BackupUnreadable

    is FfiErrorCode.BackupIntegrityFailed -> ErrorCode.BackupIntegrityFailed

    FfiErrorCode.BackupForeignKeysFailed -> ErrorCode.BackupForeignKeysFailed

    is FfiErrorCode.BackupSchemaUnsupported -> ErrorCode.BackupSchemaUnsupported(code.version)

    is FfiErrorCode.BackupSchemaMismatch -> ErrorCode.BackupSchemaMismatch(code.expected, code.found)

    is FfiErrorCode.BackupTableMissing -> ErrorCode.BackupTableMissing(code.table)

    is FfiErrorCode.BackupExpenseValue ->
        ErrorCode.BackupExpenseValue(code.expenseId, code.column, expectedProblem(code.problem))

    is FfiErrorCode.BackupSavedRateValue ->
        ErrorCode.BackupSavedRateValue(code.rateId, code.column, expectedSavedRateProblem(code.problem))

    FfiErrorCode.BackupMainCurrencyUnknown -> ErrorCode.BackupMainCurrencyUnknown

    FfiErrorCode.CsvNotUtf8 -> ErrorCode.CsvNotUtf8

    FfiErrorCode.CsvEmpty -> ErrorCode.CsvEmpty

    FfiErrorCode.CsvUnterminatedQuote -> ErrorCode.CsvUnterminatedQuote

    is FfiErrorCode.CsvColumnMissing -> ErrorCode.CsvColumnMissing(code.column)

    is FfiErrorCode.CsvUnknownTagId -> ErrorCode.CsvUnknownTagId(code.id)

    FfiErrorCode.CsvExportEmpty -> ErrorCode.CsvExportEmpty

    FfiErrorCode.CsvColumnsRequired -> ErrorCode.CsvColumnsRequired

    is FfiErrorCode.CsvFieldRequired -> ErrorCode.CsvFieldRequired(code.line, code.column)

    is FfiErrorCode.CsvUnknownCurrency -> ErrorCode.CsvUnknownCurrency(code.line, code.code)

    is FfiErrorCode.CsvExponentInvalid -> ErrorCode.CsvExponentInvalid(code.line)

    is FfiErrorCode.CsvExponentMismatch ->
        ErrorCode.CsvExponentMismatch(code.line, code.declared, code.currency, code.exponent)

    is FfiErrorCode.CsvExponentTooLarge -> ErrorCode.CsvExponentTooLarge(code.line, code.max)

    is FfiErrorCode.CsvAmountInvalid -> ErrorCode.CsvAmountInvalid(code.line)

    is FfiErrorCode.CsvAmountTooPrecise -> ErrorCode.CsvAmountTooPrecise(code.line, code.exponent)

    is FfiErrorCode.CsvAmountTooLarge -> ErrorCode.CsvAmountTooLarge(code.line)

    is FfiErrorCode.CsvDateInvalid -> ErrorCode.CsvDateInvalid(code.line)

    is FfiErrorCode.CsvUnknownRateSource -> ErrorCode.CsvUnknownRateSource(code.line, code.rateSource)

    is FfiErrorCode.CsvRateSourceRequired -> ErrorCode.CsvRateSourceRequired(code.line)

    is FfiErrorCode.CsvUnknownMainCurrency -> ErrorCode.CsvUnknownMainCurrency(code.line, code.code)

    is FfiErrorCode.CsvMainAmountInvalid -> ErrorCode.CsvMainAmountInvalid(code.line)

    is FfiErrorCode.CsvRateInvalid -> ErrorCode.CsvRateInvalid(code.line)

    is FfiErrorCode.CsvRateDateInvalid -> ErrorCode.CsvRateDateInvalid(code.line)

    is FfiErrorCode.CsvMainCurrencyMismatch -> ErrorCode.CsvMainCurrencyMismatch(code.line, code.rowMain, code.main)

    is FfiErrorCode.CsvMainAmountMismatch -> ErrorCode.CsvMainAmountMismatch(code.line, code.expected, code.converted)

    is FfiErrorCode.CsvRateSourceNotForMain -> ErrorCode.CsvRateSourceNotForMain(code.line, code.rateSource, code.main)

    is FfiErrorCode.CsvMainAmountNotAmount ->
        ErrorCode.CsvMainAmountNotAmount(code.line, code.mainAmount, code.amount, code.main)

    is FfiErrorCode.CsvRateRequired -> ErrorCode.CsvRateRequired(code.line, code.currency, code.main)

    is FfiErrorCode.CsvSameSourceForeign -> ErrorCode.CsvSameSourceForeign(code.line, code.main)

    is FfiErrorCode.CsvMainColumnsRequired -> ErrorCode.CsvMainColumnsRequired(code.line, code.currency)

    is FfiErrorCode.ZoneUnknown -> ErrorCode.ZoneUnknown

    is FfiErrorCode.ReportDateInvalid -> ErrorCode.ReportDateInvalid

    FfiErrorCode.RangesRequired -> ErrorCode.RangesRequired

    is FfiErrorCode.IncomeMonthInvalid -> ErrorCode.IncomeMonthInvalid

    FfiErrorCode.IncomeNotPositive -> ErrorCode.IncomeNotPositive

    FfiErrorCode.NotFound -> ErrorCode.NotFound

    FfiErrorCode.FileFailed -> ErrorCode.FileFailed

    FfiErrorCode.ConnectionUnavailable -> ErrorCode.ConnectionUnavailable

    FfiErrorCode.StorageFailed -> ErrorCode.StorageFailed
}

class ErrorCodeMappingTest {
    private val pairs: List<Pair<FfiErrorCode, ErrorCode>> = listOf(
        FfiErrorCode.AmountInvalid to ErrorCode.AmountInvalid,
        FfiErrorCode.AmountNotPositive to ErrorCode.AmountNotPositive,
        FfiErrorCode.AmountTooLarge to ErrorCode.AmountTooLarge,
        FfiErrorCode.DivideByZero to ErrorCode.DivideByZero,
        FfiErrorCode.RateInvalid to ErrorCode.RateInvalid,
        FfiErrorCode.ConversionRoundsToZero to ErrorCode.ConversionRoundsToZero,
        FfiErrorCode.NoteTooLong(ID) to ErrorCode.NoteTooLong(ID),
        FfiErrorCode.DateInvalid to ErrorCode.DateInvalid,
        FfiErrorCode.TagNameRequired to ErrorCode.TagNameRequired,
        FfiErrorCode.CategoryNameRequired to ErrorCode.CategoryNameRequired,
        FfiErrorCode.TagIdNegative to ErrorCode.TagIdNegative,
        FfiErrorCode.TagNameTaken to ErrorCode.TagNameTaken,
        FfiErrorCode.TagIdOrNameTaken to ErrorCode.TagIdOrNameTaken,
        FfiErrorCode.UnknownCurrency("XXX") to ErrorCode.UnknownCurrency("XXX"),
        FfiErrorCode.RateRequired("USD") to ErrorCode.RateRequired("USD"),
        FfiErrorCode.RateMissing("USD", "2026-07-07") to ErrorCode.RateMissing("USD", "2026-07-07"),
        FfiErrorCode.ExpenseDateUnreadable(ID) to ErrorCode.ExpenseDateUnreadable(ID),
        FfiErrorCode.MainCurrencyNeedsDates(ID) to ErrorCode.MainCurrencyNeedsDates(ID),
        FfiErrorCode.AppStateKeyBlank to ErrorCode.AppStateKeyBlank,
        FfiErrorCode.SavedScenariosUnreadable to ErrorCode.SavedScenariosUnreadable,
        FfiErrorCode.ScenarioNameRequired to ErrorCode.ScenarioNameRequired,
        FfiErrorCode.SchemaTooNew(LINE, SECOND) to ErrorCode.SchemaTooNew(LINE, SECOND),
        FfiErrorCode.BackupUnreadable("file is not a database") to ErrorCode.BackupUnreadable,
        FfiErrorCode.BackupIntegrityFailed("page 2") to ErrorCode.BackupIntegrityFailed,
        FfiErrorCode.BackupForeignKeysFailed to ErrorCode.BackupForeignKeysFailed,
        FfiErrorCode.BackupSchemaUnsupported(LINE) to ErrorCode.BackupSchemaUnsupported(LINE),
        FfiErrorCode.BackupSchemaMismatch(LINE, SECOND) to ErrorCode.BackupSchemaMismatch(LINE, SECOND),
        FfiErrorCode.BackupTableMissing("expenses") to ErrorCode.BackupTableMissing("expenses"),
        FfiErrorCode.BackupExpenseValue(ID, "spent_at", BackupValueProblem.UNREADABLE) to
            ErrorCode.BackupExpenseValue(ID, "spent_at", DomainProblem.Unreadable),
        FfiErrorCode.BackupExpenseValue(ID, "amount_minor", BackupValueProblem.NON_INTEGER) to
            ErrorCode.BackupExpenseValue(ID, "amount_minor", DomainProblem.NonInteger),
        FfiErrorCode.BackupExpenseValue(ID, "currency_exponent", BackupValueProblem.EXPONENT_OUT_OF_RANGE) to
            ErrorCode.BackupExpenseValue(ID, "currency_exponent", DomainProblem.ExponentOutOfRange),
        FfiErrorCode.BackupSavedRateValue(ID, "from_code", SavedRateProblem.UNKNOWN) to
            ErrorCode.BackupSavedRateValue(ID, "from_code", DomainSavedRateProblem.Unknown),
        FfiErrorCode.BackupSavedRateValue(ID, "rate_date", SavedRateProblem.MALFORMED) to
            ErrorCode.BackupSavedRateValue(ID, "rate_date", DomainSavedRateProblem.Malformed),
        FfiErrorCode.BackupMainCurrencyUnknown to ErrorCode.BackupMainCurrencyUnknown,
        FfiErrorCode.CsvNotUtf8 to ErrorCode.CsvNotUtf8,
        FfiErrorCode.CsvEmpty to ErrorCode.CsvEmpty,
        FfiErrorCode.CsvUnterminatedQuote to ErrorCode.CsvUnterminatedQuote,
        FfiErrorCode.CsvColumnMissing("tags") to ErrorCode.CsvColumnMissing("tags"),
        FfiErrorCode.CsvFieldRequired(LINE, "spent_at") to ErrorCode.CsvFieldRequired(LINE, "spent_at"),
        FfiErrorCode.CsvUnknownCurrency(LINE, "XXX") to ErrorCode.CsvUnknownCurrency(LINE, "XXX"),
        FfiErrorCode.CsvExponentInvalid(LINE) to ErrorCode.CsvExponentInvalid(LINE),
        FfiErrorCode.CsvExponentMismatch(LINE, 2, "JPY", 0) to ErrorCode.CsvExponentMismatch(LINE, 2, "JPY", 0),
        FfiErrorCode.CsvExponentTooLarge(LINE, ID) to ErrorCode.CsvExponentTooLarge(LINE, ID),
        FfiErrorCode.CsvAmountInvalid(LINE) to ErrorCode.CsvAmountInvalid(LINE),
        FfiErrorCode.CsvAmountTooPrecise(LINE, 2) to ErrorCode.CsvAmountTooPrecise(LINE, 2),
        FfiErrorCode.CsvAmountTooLarge(LINE) to ErrorCode.CsvAmountTooLarge(LINE),
        FfiErrorCode.CsvDateInvalid(LINE) to ErrorCode.CsvDateInvalid(LINE),
        FfiErrorCode.CsvUnknownRateSource(LINE, "bank") to ErrorCode.CsvUnknownRateSource(LINE, "bank"),
        FfiErrorCode.CsvRateSourceRequired(LINE) to ErrorCode.CsvRateSourceRequired(LINE),
        FfiErrorCode.CsvUnknownMainCurrency(LINE, "QQQ") to ErrorCode.CsvUnknownMainCurrency(LINE, "QQQ"),
        FfiErrorCode.CsvMainAmountInvalid(LINE) to ErrorCode.CsvMainAmountInvalid(LINE),
        FfiErrorCode.CsvMainCurrencyMismatch(LINE, "USD", "PHP") to
            ErrorCode.CsvMainCurrencyMismatch(LINE, "USD", "PHP"),
        FfiErrorCode.CsvMainAmountMismatch(LINE, ID, SECOND) to ErrorCode.CsvMainAmountMismatch(LINE, ID, SECOND),
        FfiErrorCode.CsvRateSourceNotForMain(LINE, "ecb", "PHP") to
            ErrorCode.CsvRateSourceNotForMain(LINE, "ecb", "PHP"),
        FfiErrorCode.CsvMainAmountNotAmount(LINE, ID, SECOND, "PHP") to
            ErrorCode.CsvMainAmountNotAmount(LINE, ID, SECOND, "PHP"),
        FfiErrorCode.CsvRateRequired(LINE, "USD", "PHP") to ErrorCode.CsvRateRequired(LINE, "USD", "PHP"),
        FfiErrorCode.CsvSameSourceForeign(LINE, "PHP") to ErrorCode.CsvSameSourceForeign(LINE, "PHP"),
        FfiErrorCode.CsvRateInvalid(LINE) to ErrorCode.CsvRateInvalid(LINE),
        FfiErrorCode.CsvRateDateInvalid(LINE) to ErrorCode.CsvRateDateInvalid(LINE),
        FfiErrorCode.CsvMainColumnsRequired(LINE, "USD") to ErrorCode.CsvMainColumnsRequired(LINE, "USD"),
        FfiErrorCode.CsvUnknownTagId(ID) to ErrorCode.CsvUnknownTagId(ID),
        FfiErrorCode.CsvExportEmpty to ErrorCode.CsvExportEmpty,
        FfiErrorCode.CsvColumnsRequired to ErrorCode.CsvColumnsRequired,
        FfiErrorCode.ZoneUnknown("Mars/Olympus") to ErrorCode.ZoneUnknown,
        FfiErrorCode.ReportDateInvalid("someday") to ErrorCode.ReportDateInvalid,
        FfiErrorCode.RangesRequired to ErrorCode.RangesRequired,
        FfiErrorCode.IncomeMonthInvalid("2026-13") to ErrorCode.IncomeMonthInvalid,
        FfiErrorCode.IncomeNotPositive to ErrorCode.IncomeNotPositive,
        FfiErrorCode.NotFound to ErrorCode.NotFound,
        FfiErrorCode.StorageFailed to ErrorCode.StorageFailed,
        FfiErrorCode.FileFailed to ErrorCode.FileFailed,
        FfiErrorCode.ConnectionUnavailable to ErrorCode.ConnectionUnavailable,
    )

    @Test
    fun `every ffi code maps to the domain code with its values`() {
        pairs.forEach { (ffi, domain) ->
            assertEquals(domain, expectedDomain(ffi), ffi.toString())
            val error = FfiException.Validation(ffi, "detail").toDomainError()
            assertEquals(domain, error.code, ffi.toString())
        }
    }

    @Test
    fun `each ffi kind keeps its kind and its code`() {
        val validation = FfiException.Validation(FfiErrorCode.CsvDateInvalid(LINE), "line 3").toDomainError()
        assertEquals(ErrorCode.CsvDateInvalid(LINE), assertIs<DomainError.Validation>(validation).code)
        val missing = FfiException.NotFound(FfiErrorCode.NotFound, "not found").toDomainError()
        assertEquals(ErrorCode.NotFound, assertIs<DomainError.NotFound>(missing).code)
        val unreadable = FfiException.Storage(FfiErrorCode.ExpenseDateUnreadable(ID), "expense 7").toDomainError()
        assertEquals(ErrorCode.ExpenseDateUnreadable(ID), assertIs<DomainError.Storage>(unreadable).code)
    }

    @Test
    fun `a file failure is a file code whose detail leaves out the document name`() {
        val error = FileNotFoundException(SYNTHETIC_PATH).toDomainError()

        assertEquals(ErrorCode.FileFailed, assertIs<DomainError.Storage>(error).code)
        assertFalse(error.message.contains("private-name"), error.message)
    }

    @Test
    fun `an unexpected store failure is a storage code`() {
        assertEquals(ErrorCode.StorageFailed, InternalException("store panicked").toDomainError().code)
    }

    @Test
    fun `values the store returns in an unexpected shape are a stored data code`() {
        assertEquals(ErrorCode.StoredDataMalformed, assertFailsWith<DomainError.Storage> { storeDate("07/07") }.code)
        assertEquals(ErrorCode.StoredDataMalformed, assertFailsWith<DomainError.Storage> { storeMonth("2026") }.code)
        assertEquals(
            ErrorCode.StoredDataMalformed,
            assertFailsWith<DomainError.Storage> { RateOriginCodes.parse("bank") }.code,
        )
    }
}
