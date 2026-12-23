package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ffi.BackupValueProblem
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.InternalException
import java.io.FileNotFoundException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private const val LINE = 3L
private const val SECOND = 4L
private const val ID = 7L
private const val STATUS = 404
private const val SYNTHETIC_PATH = "content://synthetic.provider/document/private-name.db"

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
        FfiErrorCode.SchemaTooNew(LINE, SECOND) to ErrorCode.SchemaTooNew(LINE, SECOND),
        FfiErrorCode.BackupUnreadable("file is not a database") to ErrorCode.BackupUnreadable,
        FfiErrorCode.BackupIntegrityFailed("page 2") to ErrorCode.BackupIntegrityFailed,
        FfiErrorCode.BackupForeignKeysFailed to ErrorCode.BackupForeignKeysFailed,
        FfiErrorCode.BackupSchemaUnsupported(LINE) to ErrorCode.BackupSchemaUnsupported(LINE),
        FfiErrorCode.BackupSchemaMismatch(LINE, SECOND) to ErrorCode.BackupSchemaMismatch(LINE, SECOND),
        FfiErrorCode.BackupTableMissing("expenses") to ErrorCode.BackupTableMissing("expenses"),
        FfiErrorCode.BackupExpenseValue(ID, "spent_at", BackupValueProblem.UNREADABLE) to
            ErrorCode.BackupExpenseValue(ID, "spent_at"),
        FfiErrorCode.BackupSavedRateValue(ID, "from_code", BackupValueProblem.UNKNOWN) to
            ErrorCode.BackupSavedRateValue(ID, "from_code"),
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

    @Test
    fun `log names are stable snake case without values`() {
        assertEquals("csv_unknown_currency", ErrorCode.CsvUnknownCurrency(LINE, "XXX").logName())
        assertEquals("amount_not_positive", ErrorCode.AmountNotPositive.logName())
        assertEquals("rate_service_refused", ErrorCode.RateServiceRefused(STATUS).logName())
    }
}
