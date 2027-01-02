package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.minorToFixedInput
import com.wineff.akonmoney.ui.feature.scan.ScanConstants
import java.time.LocalDate
import kotlin.math.abs

internal data class ReviewInputs(
    val review: SavedReview,
    val derived: ReviewDerived,
    val flags: ReviewUiFlags,
    val tags: List<Tag>,
    val groups: List<TagGroup>,
    val categories: List<String>,
    val currencies: List<Currency>,
    val sharedMax: Int,
    val today: LocalDate,
    val menus: CurrencyMenus = CurrencyMenus(),
)

internal data class BatchInputs(
    val batch: SavedBatchReview,
    val derived: ReviewDerived,
    val flags: ReviewUiFlags,
    val tags: ReviewTagData,
    val currencies: List<Currency>,
    val sharedMax: Int,
    val today: LocalDate,
    val menus: CurrencyMenus,
    val thumbnails: Map<String, ScanPreview>,
    val layout: ScanReviewLayout,
)

internal data class CurrencyMenus(val recent: List<String> = emptyList(), val dollars: List<String> = emptyList())

internal object ReviewStates {
    private val NOTICES =
        setOf(
            ScanProblem.Unreadable,
            ScanProblem.SeveralReceipts,
            ScanProblem.AmbiguousSigns,
            ScanProblem.RowsAfterTotal,
            ScanProblem.PossibleBalances,
            ScanProblem.MoneyReceived,
            ScanProblem.TransferFailed,
            ScanProblem.NotCompleted,
            ScanProblem.UnclearTransaction,
        )

    fun input(minor: Long, exponent: Int): String = minorToFixedInput(minor, exponent)

    fun buildBatch(inputs: BatchInputs): ReviewState {
        val batch = inputs.batch
        val sections = sectionsOf(inputs)
        val photos = photoUis(inputs, sections)
        val single = sections.values.singleOrNull()
        if (!batch.several && single != null) return single.copy(photos = photos, layout = inputs.layout)
        val built = sections.values.filterNotNull()
        val all = inputs.derived.batchTotals
        val main = batch.ready.firstOrNull()?.mainCurrency ?: inputs.currencies.firstOrNull()?.code.orEmpty()
        val mainCurrency = currencyOf(inputs.currencies, main)
        val rows = built.flatMap { it.rows }
        return ReviewState(
            load = ReviewLoad.Content,
            requestKey = built.firstOrNull()?.requestKey.orEmpty(),
            today = inputs.today,
            savedCount = built.sumOf { it.savedCount },
            sumText = batchSum(inputs, all, mainCurrency),
            severalCurrencies = (all?.byCurrency?.size ?: 0) > 1,
            mainTotalText =
            all?.mainMinor?.takeIf {
                batch.ready.any { review -> review.rows.any { it.saved && it.currencyCode != main } }
            }
                ?.let { money(it, mainCurrency) },
            sharedNoteMax = inputs.sharedMax,
            rows = rows,
            duplicateCount = built.sumOf { it.duplicateCount },
            batchDuplicateCount = built.sumOf { it.batchDuplicateCount },
            untaggedCount = built.sumOf { it.untaggedCount },
            selecting = inputs.flags.selection != null,
            selectedCount = inputs.flags.selection?.size ?: 0,
            highlighted = inputs.flags.highlighted,
            saving = inputs.flags.saving,
            dialog = inputs.flags.dialog,
            tagGroups = inputs.tags.groups,
            categories = inputs.tags.categories,
            picker = inputs.flags.picker,
            currencyChoices = built.firstOrNull { it.currencyChoices.isNotEmpty() }?.currencyChoices.orEmpty(),
            allCurrencies = built.firstOrNull { it.allCurrencies.isNotEmpty() }?.allCurrencies.orEmpty(),
            photos = photos,
            several = true,
            layout = inputs.layout,
            savingPhotos = built.count { it.savedCount > 0 },
        )
    }

    private fun sectionsOf(inputs: BatchInputs): Map<String, ReviewState?> = inputs.batch.photos.associate { photo ->
        photo.key to photo.review?.let { review ->
            build(
                ReviewInputs(
                    review,
                    inputs.derived.copy(totals = inputs.derived.totalsByReview[review.requestKey]),
                    inputs.flags,
                    inputs.tags.all,
                    inputs.tags.groups,
                    inputs.tags.categories,
                    inputs.currencies,
                    inputs.sharedMax,
                    inputs.today,
                    inputs.menus,
                ),
            )
        }
    }

    private fun photoUis(inputs: BatchInputs, sections: Map<String, ReviewState?>): List<ReviewPhotoUi> =
        inputs.batch.photos.map { photo ->
            val review = photo.review
            ReviewPhotoUi(
                key = photo.key,
                number = photo.number,
                thumbnail = inputs.thumbnails[photo.key],
                phase =
                when {
                    photo.reading -> PhotoPhase.Reading
                    review == null -> PhotoPhase.Failed
                    else -> PhotoPhase.Ready
                },
                failure = photo.failure?.asScanFailure(),
                confirmation = review?.confirmationKind,
                name = review?.let { it.payee ?: it.storeName },
                collapsed = photo.collapsed,
                section = sections[photo.key],
            )
        }

    private fun batchSum(inputs: BatchInputs, totals: ScanTotals?, main: Currency): String {
        val parts = totals?.byCurrency.orEmpty()
        if (parts.isEmpty()) return money(totals?.sumMinor ?: 0, main)
        return parts.joinToString(SUM_SEPARATOR) { part ->
            money(part.sumMinor ?: 0, currencyOf(inputs.currencies, part.currencyCode))
        }
    }

    fun build(inputs: ReviewInputs): ReviewState {
        val review = inputs.review
        val saved = review.rows.filter { it.saved }
        val headerDate = headerDateOf(saved)
        val rows = review.rows.map { row -> rowUi(inputs, row, headerDate) }
        val pageCurrency = currencyOf(inputs.currencies, review.currencyCode)
        val totals = inputs.derived.totals
        return ReviewState(
            load = ReviewLoad.Content,
            requestKey = review.requestKey,
            today = inputs.today,
            headerDate = headerDate,
            savedCount = saved.size,
            sumText = sumText(inputs, pageCurrency),
            severalCurrencies = (totals?.byCurrency?.size ?: 0) > 1,
            mainTotalText = mainTotalText(inputs, saved),
            reconciliation = reconciliation(review, totals, pageCurrency),
            sharedNote = review.sharedNote,
            sharedNoteOpen = review.sharedNoteOpen,
            sharedNoteMax = inputs.sharedMax,
            sharedExample = example(inputs),
            rows = rows,
            notUsed =
            review.lines.mapIndexedNotNull { index, line ->
                if (line.added || line.amountMinor == 0L) {
                    null
                } else {
                    NotUsedLine(index, line.label, money(line.amountMinor, pageCurrency), line.reason)
                }
            },
            discountSeen = review.discountSeen,
            problems = review.problems.filter { it in NOTICES && (it != ScanProblem.Unreadable || rows.isNotEmpty()) },
            duplicateCount = rows.count { it.duplicate?.choice == DuplicateChoice.Open },
            batchDuplicateCount = rows.count {
                it.duplicate?.choice == DuplicateChoice.Open &&
                    it.duplicate.expense == null
            },
            untaggedCount = saved.count { it.tagIds.isEmpty() },
            selecting = inputs.flags.selection != null,
            selectedCount = inputs.flags.selection?.size ?: 0,
            highlighted = inputs.flags.highlighted,
            saving = inputs.flags.saving,
            dialog = inputs.flags.dialog,
            tagGroups = inputs.groups,
            categories = inputs.categories,
            picker = inputs.flags.picker,
            currencyChoices = currencyChoices(inputs),
            allCurrencies = allCurrencies(inputs),
        )
    }

    private fun sumText(inputs: ReviewInputs, page: Currency): String {
        val totals = inputs.derived.totals
        val parts = totals?.byCurrency.orEmpty()
        if (parts.isEmpty()) return money(totals?.sumMinor ?: 0, page)
        return parts.joinToString(SUM_SEPARATOR) { part ->
            money(part.sumMinor ?: 0, currencyOf(inputs.currencies, part.currencyCode))
        }
    }

    private fun mainTotalText(inputs: ReviewInputs, saved: List<SavedRow>): String? {
        val main = inputs.review.mainCurrency
        val total = inputs.derived.totals?.mainMinor
        return total?.takeIf { saved.any { it.currencyCode != main } }?.let {
            money(it, currencyOf(inputs.currencies, main))
        }
    }

    private fun conversionOf(inputs: ReviewInputs, row: SavedRow): RowConversion? {
        val main = inputs.review.mainCurrency
        if (row.currencyCode == main) return null
        val key = RateKey(row.currencyCode, row.date ?: inputs.today)
        val mainMinor = inputs.derived.mains[row.id]
        val mainText = mainMinor?.let { money(it, currencyOf(inputs.currencies, main)) }
        return when {
            mainText != null && row.mainAmountMinor != null -> RowConversion.Exact(mainText)

            mainText != null ->
                RowConversion.AtRate(
                    mainText,
                    (row.exchangeRate?.date ?: inputs.derived.rates[key]?.date)?.takeIf { it != inputs.today },
                )

            inputs.derived.rates.containsKey(key) -> RowConversion.NoRate(row.currencyCode)

            else -> null
        }
    }

    private fun currencyChoices(inputs: ReviewInputs): List<CurrencyChoice> {
        val review = inputs.review
        return when (val open = inputs.flags.dialog) {
            is ReviewDialog.CurrencyMenu -> {
                val row = review.rows.firstOrNull { it.id == open.rowId } ?: return emptyList()
                if (row.unsure) dollarChoices(inputs, row) else rowChoices(inputs, row)
            }

            is ReviewDialog.SelectionCurrency ->
                (
                    listOf(review.mainCurrency to CurrencyChoiceKind.Main) +
                        inputs.menus.recent.map { it to CurrencyChoiceKind.Recent }
                    )
                    .distinctBy { it.first }
                    .map { (code, kind) -> choice(inputs, code, kind, selected = false) }

            else -> emptyList()
        }
    }

    private fun rowChoices(inputs: ReviewInputs, row: SavedRow): List<CurrencyChoice> {
        val listed =
            (
                listOfNotNull(row.foundCurrency?.let { it to CurrencyChoiceKind.Found }) +
                    listOf(inputs.review.mainCurrency to CurrencyChoiceKind.Main) +
                    inputs.menus.recent.map { it to CurrencyChoiceKind.Recent }
                )
                .distinctBy { it.first }
        val withCurrent =
            if (listed.any { it.first == row.currencyCode }) {
                listed
            } else {
                listOf(row.currencyCode to CurrencyChoiceKind.None) + listed
            }
        return withCurrent.map { (code, kind) -> choice(inputs, code, kind, code == row.currencyCode) }
    }

    private fun dollarChoices(inputs: ReviewInputs, row: SavedRow): List<CurrencyChoice> {
        val mostUsed = row.foundCurrency ?: row.currencyCode
        return (listOf(mostUsed) + inputs.menus.dollars).distinct().take(ScanConstants.DOLLAR_MENU_SIZE).map { code ->
            val kind = if (code == mostUsed) CurrencyChoiceKind.MostUsedDollar else CurrencyChoiceKind.Dollar
            choice(inputs, code, kind, code == row.currencyCode)
        }
    }

    private fun allCurrencies(inputs: ReviewInputs): List<CurrencyChoice> {
        val open = inputs.flags.dialog as? ReviewDialog.AllCurrencies ?: return emptyList()
        val chosen = inputs.review.rows.filter { it.id in open.rowIds }.map { it.currencyCode }.distinct()
        return inputs.currencies.map { currency ->
            CurrencyChoice(
                currency.code,
                currency.symbol,
                CurrencyChoiceKind.None,
                chosen.singleOrNull() == currency.code,
            )
        }
    }

    private fun choice(inputs: ReviewInputs, code: String, kind: CurrencyChoiceKind, selected: Boolean) =
        CurrencyChoice(code, currencyOf(inputs.currencies, code).symbol, kind, selected)

    private fun rowUi(inputs: ReviewInputs, row: SavedRow, headerDate: LocalDate?): ReviewRowUi {
        val tagsById = inputs.tags.associateBy { it.id }
        val found = inputs.derived.duplicates[row.id]
        return ReviewRowUi(
            id = row.id,
            title = row.customNote ?: row.ownNote,
            kind = row.kind,
            amountText = money(row.amountMinor, currencyOf(inputs.currencies, row.currencyCode)),
            date = row.date ?: inputs.today,
            dateGuess = row.date == null,
            showDate = headerDate == null || row.date == null,
            included = row.included,
            flag = row.flags.firstOrNull(),
            tags = row.tagIds.mapNotNull { tagsById[it] },
            suggested = row.suggested,
            reason = row.reason.takeIf { row.suggested },
            newTag = row.payee?.takeIf { row.tagIds.isEmpty() && !row.dismissed && row.kind == ScanRowKind.Item },
            duplicate = duplicateOf(inputs, row, found),
            noteShortened = row.customNote == null && inputs.derived.notes[row.id]?.shortened == true,
            selected = inputs.flags.selection?.contains(row.id) == true,
            conversion = conversionOf(inputs, row),
            unsureDollar = row.unsure,
            unsureInherited = row.inherited,
            unsureMain = row.assumed,
            unsureUnrated = row.unrated,
        )
    }

    private fun duplicateOf(inputs: ReviewInputs, row: SavedRow, found: Expense?): DuplicateUi? {
        val earlier = inputs.derived.earlier[row.id]
        return when {
            row.duplicate == DuplicateChoice.Kept -> null
            found != null -> DuplicateUi(found, row.duplicate)
            earlier != null -> DuplicateUi(null, row.duplicate, earlier)
            else -> null
        }
    }

    private fun headerDateOf(saved: List<SavedRow>): LocalDate? {
        val dates = saved.map { it.date }.distinct()
        return dates.singleOrNull()
    }

    private fun reconciliation(review: SavedReview, totals: ScanTotals?, currency: Currency): Reconciliation? {
        val total = review.totalMinor.takeIf { review.totalPrinted }
        val difference = totals?.differenceMinor
        val sum = totals?.sumMinor
        return if (total == null || difference == null || sum == null) {
            null
        } else {
            Reconciliation(
                rowsText = money(sum, currency),
                totalText = money(total, currency),
                differenceText = if (totals.matchesTotal) null else money(abs(difference), currency),
                matches = totals.matchesTotal,
            )
        }
    }

    private fun example(inputs: ReviewInputs): String? {
        val review = inputs.review.takeIf { it.sharedNoteOpen && it.sharedNote.isNotBlank() }
        val row = review?.rows?.firstOrNull { it.kind == ScanRowKind.Item && it.customNote == null }
        return row?.let { inputs.derived.notes[it.id]?.text }
    }

    private fun currencyOf(currencies: List<Currency>, code: String): Currency =
        currencies.firstOrNull { it.code == code } ?: Currency(code, code, ScanConstants.DEFAULT_EXPONENT, false)

    private const val SUM_SEPARATOR = " + "

    private fun money(minor: Long, currency: Currency): String =
        formatMoney(minor, currency.format(), FractionMode.Always)
}
