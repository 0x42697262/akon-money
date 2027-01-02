package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.data.expense.inputOf
import com.wineff.akonmoney.data.tag.payeeTagMode
import com.wineff.akonmoney.data.tag.toDomain
import com.wineff.akonmoney.data.tag.toInput
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanBatchDuplicate
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCurrencySource
import com.wineff.akonmoney.domain.model.ScanCurrencySum
import com.wineff.akonmoney.domain.model.ScanDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateMatch
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanLine
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanReadability
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.ScanVat
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.ffi.DuplicateQueryInput
import com.wineff.akonmoney.ffi.OcrLineInput
import com.wineff.akonmoney.ffi.OcrPageInput
import com.wineff.akonmoney.ffi.OcrPointInput
import com.wineff.akonmoney.ffi.ReceiptParseOut
import com.wineff.akonmoney.ffi.ReviewAmountInput
import com.wineff.akonmoney.ffi.SuggestSourceInput
import java.time.LocalDate
import java.time.LocalTime

internal class ScanRepositoryImpl(
    private val runner: CoreRunner,
    private val fetchRate: suspend (String, LocalDate) -> Boolean = { _, _ -> false },
) : ScanRepository {
    private val sharedMax: Int by lazy { runner.onSession { core.receiptSharedNoteMaxChars() } }
    private val dollars: List<String> by lazy { runner.onSession { core.dollarCurrencies() } }

    override suspend fun parse(page: OcrPage, currencyCode: String): ScanParse {
        val input = page.toInput()
        val first = runner.call { store.readReceipt(input, zoneId()).toDomain(currencyCode) }
        val fetched = first.rateNeeds.map { need -> fetched(need) }
        if (fetched.none { it }) return first
        return runner.call { store.readReceipt(input, zoneId()).toDomain(currencyCode) }
    }

    private suspend fun fetched(need: RateNeed): Boolean = try {
        fetchRate(need.currencyCode, need.date)
    } catch (_: DomainError) {
        false
    }

    override fun dollarCodes(): List<String> = dollars

    override suspend fun recentCurrencies(): List<String> =
        runner.call { store.recentCurrencies(RECENT_CURRENCIES.toUInt()) }

    override suspend fun notes(sharedNote: String, rowNotes: List<String>): List<ScanNote> = runner.call {
        rowNotes.map { row -> core.receiptNote(sharedNote, row).let { ScanNote(it.text, it.shortened, it.fits) } }
    }

    override fun sharedNoteMaxChars(): Int = sharedMax

    override suspend fun suggestTags(queries: List<TagQuery>, storeName: String?): List<List<TagSuggestion>> =
        runner.call {
            store.suggestTags(
                queries.map {
                    it.toInput(SuggestSourceInput.SCAN)
                },
                storeName,
                zoneId(),
                SCAN_SUGGESTIONS.toUInt(),
                payeeTagMode(),
            ).map { row ->
                row.mapNotNull { it.toDomain() }
            }
        }

    override suspend fun duplicates(queries: List<ScanDuplicateQuery>): List<ScanDuplicate> = runner.call {
        val inputs =
            queries.map {
                DuplicateQueryInput(it.amountMinor, it.currencyCode, it.date.toString(), it.note, it.sharedNote)
            }
        store.findDuplicates(inputs, zoneId()).map {
            ScanDuplicate(
                it.rowIndex.toInt(),
                sameNamed<ScanDuplicateMatch>(it.matched),
                it.expense.toDomain(currencies),
            )
        }
    }

    override suspend fun batchDuplicates(
        queries: List<ScanDuplicateQuery>,
        photos: List<Int>,
        candidates: List<Boolean>,
    ): List<ScanBatchDuplicate> = runner.call {
        val inputs = queries.map {
            DuplicateQueryInput(it.amountMinor, it.currencyCode, it.date.toString(), it.note, it.sharedNote)
        }
        store.findDuplicatesInBatch(inputs, photos.map { it.toUInt() }, candidates, zoneId()).map {
            ScanBatchDuplicate(
                it.rowIndex.toInt(),
                sameNamed<ScanDuplicateMatch>(it.matched),
                it.earlierRow.toInt(),
            )
        }
    }

    override fun readability(page: OcrPage): ScanReadability =
        runner.onSession { core.receiptReadability(page.toInput()) }.let { ScanReadability(it.median, it.minimum) }

    override suspend fun totals(rows: List<ScanAmount>, currencyCode: String, printedTotalMinor: Long?): ScanTotals =
        runner.call {
            val out =
                core.receiptReviewTotals(
                    rows.map { ReviewAmountInput(it.amountMinor, it.currencyCode, it.rate, it.mainAmountMinor) },
                    currencyCode,
                    store.mainCurrency().code,
                    printedTotalMinor,
                )
            ScanTotals(
                count = out.count.toInt(),
                sumMinor = out.sumMinor,
                otherCurrencyCount = out.otherCurrencyCount.toInt(),
                differenceMinor = out.differenceMinor,
                matchesTotal = out.matchesTotal,
                byCurrency = out.byCurrency.map { ScanCurrencySum(it.currencyCode, it.sumMinor) },
                mainMinor = out.mainMinor,
                rowMainMinor = out.rowMainMinor,
            )
        }

    override suspend fun saveAll(drafts: List<ExpenseDraft>): List<Expense> = runner.write {
        store.saveExpenseDrafts(drafts.map { inputOf(it) }, zoneId()).map { it.toDomain(currencies) }
    }
}

internal fun OcrPage.toInput(): OcrPageInput = OcrPageInput(
    width = width.toUInt(),
    height = height.toUInt(),
    lines = lines.map { line -> OcrLineInput(line.text, line.score, line.corners.map { OcrPointInput(it.x, it.y) }) },
)

internal fun ReceiptParseOut.toDomain(mainCode: String = currencyCode): ScanParse = ScanParse(
    rows =
    rows.map { row ->
        ScanRow(
            kind = sameNamed<ScanRowKind>(row.kind),
            name = row.name,
            note = row.note,
            amountMinor = row.amountMinor,
            date = row.date?.let(::dateOrNull),
            included = row.included,
            flags = row.flags.map { sameNamed<ScanRowFlag>(it) },
            currencyCode = row.currencyCode,
            currencySource = sameNamed<ScanCurrencySource>(row.currencySource),
            currencyUnsure = row.currencyUnsure,
            mainAmountMinor = row.mainAmountMinor,
            exactRate = row.exactRate,
        )
    },
    currencyCode = currencyCode,
    date = date?.let(::dateOrNull),
    time = time?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
    storeName = storeName?.takeIf { it.isNotBlank() },
    totalMinor = totalMinor,
    totalPrinted = totalPrinted,
    vat = sameNamed<ScanVat>(vat),
    discountSeen = discounts.isNotEmpty(),
    lines = lines.map { ScanLine(it.label, it.amountMinor, sameNamed<ScanLineReason>(it.reason)) },
    problems = problems.map { sameNamed<ScanProblem>(it) },
    confirmation = confirmation?.let { sameNamed<ScanConfirmation>(it) },
    payee = payee?.takeIf { it.isNotBlank() },
    mainCurrencyCode = mainCode,
    rateNeeds = rateNeeds.mapNotNull { need -> dateOrNull(need.rateDate)?.let { RateNeed(need.fromCode, it) } },
)

private fun dateOrNull(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()

private const val WORD_SEPARATOR = '_'
private const val SCAN_SUGGESTIONS = 8
private const val RECENT_CURRENCIES = 3

internal inline fun <reified T : Enum<T>> sameNamed(value: Enum<*>): T = enumValueOf<T>(
    value.name.split(WORD_SEPARATOR).joinToString("") { word ->
        word.lowercase().replaceFirstChar { it.uppercase() }
    },
)
