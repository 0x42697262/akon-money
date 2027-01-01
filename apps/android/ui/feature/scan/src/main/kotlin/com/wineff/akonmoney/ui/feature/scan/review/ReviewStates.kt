package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.Tag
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
    val derived: ReviewViewModel.Derived,
    val flags: ReviewViewModel.UiFlags,
    val tags: List<Tag>,
    val groups: List<TagGroup>,
    val categories: List<String>,
    val currencies: List<Currency>,
    val sharedMax: Int,
    val today: LocalDate,
)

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
            sumText = money(totals?.sumMinor ?: 0, pageCurrency),
            otherCurrencyCount = totals?.otherCurrencyCount ?: 0,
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
            untaggedCount = saved.count { it.tagIds.isEmpty() },
            selecting = inputs.flags.selection != null,
            selectedCount = inputs.flags.selection?.size ?: 0,
            highlighted = inputs.flags.highlighted,
            saving = inputs.flags.saving,
            dialog = inputs.flags.dialog,
            tagGroups = inputs.groups,
            categories = inputs.categories,
            picker = inputs.flags.picker,
        )
    }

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
            duplicate = found?.takeIf { row.duplicate != DuplicateChoice.Kept }?.let { DuplicateUi(it, row.duplicate) },
            noteShortened = row.customNote == null && inputs.derived.notes[row.id]?.shortened == true,
            selected = inputs.flags.selection?.contains(row.id) == true,
        )
    }

    private fun headerDateOf(saved: List<SavedRow>): LocalDate? {
        val dates = saved.map { it.date }.distinct()
        return dates.singleOrNull()
    }

    private fun reconciliation(
        review: SavedReview,
        totals: com.wineff.akonmoney.domain.model.ScanTotals?,
        currency: Currency,
    ): Reconciliation? {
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

    private fun money(minor: Long, currency: Currency): String =
        formatMoney(minor, currency.format(), FractionMode.Always)
}
