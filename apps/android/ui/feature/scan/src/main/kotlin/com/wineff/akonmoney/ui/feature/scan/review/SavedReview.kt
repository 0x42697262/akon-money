package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.ScanCurrencySource
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.bestGroup
import com.wineff.akonmoney.domain.scan.ScanResult
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalTime

enum class DuplicateChoice { Open, Skipped, Kept }

data class SavedRow(
    val id: Long,
    val kind: ScanRowKind,
    val ownNote: String,
    val customNote: String?,
    val amountMinor: Long,
    val currencyCode: String,
    val date: LocalDate?,
    val time: LocalTime?,
    val tagIds: ArrayList<Long>,
    val suggested: Boolean,
    val included: Boolean,
    val flags: ArrayList<ScanRowFlag>,
    val rate: String? = null,
    val rateSource: RateOrigin? = null,
    val rateDate: LocalDate? = null,
    val duplicate: DuplicateChoice = DuplicateChoice.Open,
    val reason: TagReason? = null,
    val payee: String? = null,
    val dismissed: Boolean = false,
    val foundCurrency: String? = null,
    val unsure: Boolean = false,
    val mainAmountMinor: Long? = null,
    val exactRate: String? = null,
    val inherited: Boolean = false,
    val assumed: Boolean = false,
    val unrated: Boolean = false,
) : Serializable {
    val saved: Boolean get() = included && duplicate != DuplicateChoice.Skipped

    val exchangeRate: ExchangeRate?
        get() {
            val source = rateSource
            val day = rateDate
            return if (rate != null && source != null && day != null) ExchangeRate(rate, source, day) else null
        }

    fun withRate(value: ExchangeRate?): SavedRow =
        copy(rate = value?.rate, rateSource = value?.source, rateDate = value?.date)

    fun inCurrency(code: String, amount: Long): SavedRow = copy(
        currencyCode = code,
        amountMinor = amount,
        unsure = false,
        inherited = false,
        assumed = false,
        unrated = false,
        mainAmountMinor = null,
        exactRate = null,
    ).withRate(null)

    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedLine(val label: String, val amountMinor: Long, val reason: ScanLineReason, val added: Boolean = false) :
    Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedReview(
    val requestKey: String,
    val currencyCode: String,
    val date: LocalDate?,
    val time: LocalTime?,
    val totalMinor: Long?,
    val totalPrinted: Boolean,
    val discountSeen: Boolean,
    val problems: ArrayList<ScanProblem>,
    val storeName: String?,
    val sharedNote: String,
    val sharedNoteOpen: Boolean,
    val rows: ArrayList<SavedRow>,
    val lines: ArrayList<SavedLine>,
    val nextId: Long,
    val confirmation: Boolean = false,
    val mainCode: String? = null,
) : Serializable {
    val mainCurrency: String get() = mainCode ?: currencyCode

    fun withRows(next: List<SavedRow>): SavedReview = copy(rows = ArrayList(next))

    fun mapRows(change: (SavedRow) -> SavedRow): SavedReview = withRows(rows.map(change))

    fun mapRow(id: Long, change: (SavedRow) -> SavedRow): SavedReview = mapRows { if (it.id == id) change(it) else it }

    companion object {
        private const val serialVersionUID: Long = 1L
        private const val REQUEST_PREFIX = "scan-"

        fun of(result: ScanResult): SavedReview {
            val parse = result.parse
            val rows =
                parse.rows.mapIndexed { index, row ->
                    val best = result.suggestions.getOrNull(index).orEmpty().bestGroup(
                        charge =
                        row.kind != ScanRowKind.Item,
                    )
                    val code = row.currencyCode ?: parse.currencyCode
                    SavedRow(
                        id = index.toLong() + 1,
                        kind = row.kind,
                        ownNote = row.note,
                        customNote = null,
                        amountMinor = row.amountMinor,
                        currencyCode = code,
                        date = row.date,
                        time = if (row.date != null && row.date == parse.date) parse.time else null,
                        tagIds = ArrayList(best.map { it.tagId }),
                        suggested = best.isNotEmpty(),
                        included = row.included,
                        flags = ArrayList(row.flags),
                        reason = best.firstOrNull()?.reason,
                        payee = parse.payee.takeIf { parse.confirmation != null },
                        foundCurrency = code.takeIf { row.currencySource != ScanCurrencySource.Main },
                        unsure = row.currencySource == ScanCurrencySource.Dollar,
                        inherited = row.currencyUnsure && row.currencySource == ScanCurrencySource.Rows,
                        assumed = row.currencyUnsure && row.currencySource == ScanCurrencySource.Main,
                        unrated = row.currencyUnsure && row.currencySource == ScanCurrencySource.Line,
                        mainAmountMinor = row.mainAmountMinor,
                        exactRate = row.exactRate,
                    )
                }
            val store = parse.storeName?.trim().orEmpty()
            return SavedReview(
                requestKey = REQUEST_PREFIX + result.id,
                currencyCode = parse.currencyCode,
                date = parse.date,
                time = parse.time,
                totalMinor = parse.totalMinor,
                totalPrinted = parse.totalPrinted,
                discountSeen = parse.discountSeen,
                problems = ArrayList(parse.problems),
                storeName = store.ifEmpty { null },
                sharedNote = store,
                sharedNoteOpen = store.isNotEmpty(),
                rows = ArrayList(rows),
                lines = ArrayList(parse.lines.map { SavedLine(it.label, it.amountMinor, it.reason) }),
                nextId = rows.size.toLong() + 1,
                confirmation = parse.confirmation != null,
                mainCode = parse.mainCurrencyCode,
            )
        }
    }
}
