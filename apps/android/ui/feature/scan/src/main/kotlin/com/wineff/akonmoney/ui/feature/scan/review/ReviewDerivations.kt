package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.scan.ScanRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

internal fun sharedNoteOf(current: SavedReview): String = if (current.sharedNoteOpen) current.sharedNote.trim() else ""

internal fun reviewTime(current: SavedReview, row: SavedRow, entry: LocalTime): LocalTime =
    row.time ?: current.time?.takeIf { row.date == current.date } ?: entry

internal suspend fun reviewDraft(
    current: SavedReview,
    row: SavedRow,
    entry: LocalTime,
    scans: ScanRepository,
    clock: Clock,
    rate: suspend (LocalDate) -> ExchangeRate?,
): ExpenseDraft {
    val note = row.customNote ?: scans.notes(sharedNoteOf(current), listOf(row.ownNote)).first().text
    val date = row.date ?: LocalDate.now(clock)
    val time = reviewTime(current, row, entry)
    return ExpenseDraft(
        amount = DraftAmount.Minor(row.amountMinor),
        notes = note.trim(),
        spentAt = OffsetDateTime.of(date, time, clock.zone.rules.getOffset(date.atTime(time))),
        tagIds = row.tagIds.toList(),
        currencyCode = row.currencyCode,
        rate = rate(date),
    )
}

internal class ReviewDerivations(
    batch: Flow<SavedBatchReview?>,
    private val scans: ScanRepository,
    rateBook: ReviewRates,
    private val today: () -> LocalDate,
    private val onError: suspend (ErrorCode) -> Unit,
) {
    private data class BatchQuery(val rowId: Long, val query: ScanDuplicateQuery, val photo: Int, val saved: Boolean)

    private data class PhotoAmounts(
        val key: String,
        val amounts: List<ScanAmount>,
        val currencyCode: String,
        val printed: Long?,
    )

    val notes: Flow<Map<Long, ScanNote>> =
        batch.filterNotNull()
            .map { current ->
                current.ready.map { review -> sharedNoteOf(review) to review.rows.map { it.id to it.ownNote } }
            }
            .distinctUntilChanged()
            .mapLatest { photos ->
                photos.flatMap { (shared, rows) ->
                    val composed = scans.notes(shared, rows.map { it.second })
                    rows.mapIndexed { index, row -> row.first to composed[index] }
                }.toMap()
            }.onStart { emit(emptyMap()) }

    private val totals: Flow<Map<String, ScanTotals>> =
        combine(batch.filterNotNull(), rateBook.rates) { current, known ->
            current.ready.map { review ->
                PhotoAmounts(
                    review.requestKey,
                    review.rows.filter { it.saved }.map { rateBook.amountOf(review, it, known) },
                    review.currencyCode,
                    review.totalMinor.takeIf { review.totalPrinted },
                )
            }
        }
            .distinctUntilChanged()
            .mapLatest { photos ->
                photos.associate { photo ->
                    photo.key to scans.totals(photo.amounts, photo.currencyCode, photo.printed)
                }
            }.onStart { emit(emptyMap()) }

    private val batchTotals: Flow<ScanTotals?> =
        combine(batch.filterNotNull(), rateBook.rates) { current, known ->
            val main = current.ready.firstOrNull()?.mainCurrency
            val amounts =
                current.ready.flatMap { review ->
                    review.rows.filter { it.saved }.map { rateBook.amountOf(review, it, known) }
                }
            Triple(current.several, amounts, main)
        }
            .distinctUntilChanged()
            .mapLatest<Triple<Boolean, List<ScanAmount>, String?>, ScanTotals?> { (several, amounts, main) ->
                if (several && main != null) scans.totals(amounts, main, null) else null
            }.onStart { emit(null) }

    private val conversions: Flow<Map<Long, Long?>> =
        combine(batch.filterNotNull(), rateBook.rates) { current, known ->
            current.ready.map { review ->
                review.rows.map { it.id to rateBook.amountOf(review, it, known) } to review.currencyCode
            }
        }
            .distinctUntilChanged()
            .mapLatest { photos ->
                photos.flatMap { (rows, page) ->
                    val mains = scans.totals(rows.map { it.second }, page, null).rowMainMinor
                    rows.mapIndexed { index, row -> row.first to mains.getOrNull(index) }
                }.toMap()
            }.onStart { emit(emptyMap()) }

    private val duplicates =
        batch.filterNotNull()
            .map { current ->
                current.photos.flatMap { photo ->
                    val review = photo.review ?: return@flatMap emptyList()
                    val saved = review.rows.filter { it.saved }.map { it.id }.toSet()
                    duplicateQueries(review).map { (id, query) -> BatchQuery(id, query, photo.number, id in saved) }
                }
            }
            .distinctUntilChanged()
            .mapLatest { queries -> findDuplicates(queries.map { it.rowId to it.query }) to findInBatch(queries) }
            .onStart { emit(emptyMap<Long, Expense>() to emptyMap()) }

    val derived: Flow<ReviewDerived> =
        combine(
            combine(notes, totals, duplicates, conversions, rateBook.rates) { note, total, found, main, rate ->
                ReviewDerived(note, total, found.first, main, rate, earlier = found.second)
            },
            batchTotals,
        ) { value, all -> value.copy(batchTotals = all) }

    private fun duplicateQueries(current: SavedReview): List<Pair<Long, ScanDuplicateQuery>> = current.rows
        .filter { it.amountMinor > 0 }
        .map { row ->
            row.id to
                ScanDuplicateQuery(
                    amountMinor = row.amountMinor,
                    currencyCode = row.currencyCode,
                    date = row.date ?: today(),
                    note = row.customNote ?: row.ownNote,
                    sharedNote = sharedNoteOf(current).ifEmpty { null },
                )
        }

    private suspend fun findInBatch(queries: List<BatchQuery>): Map<Long, Int> {
        if (queries.map { it.photo }.distinct().size < 2) return emptyMap()
        return try {
            scans.batchDuplicates(queries.map { it.query }, queries.map { it.photo }, queries.map { it.saved })
                .associate { found -> queries[found.rowIndex].rowId to queries[found.earlierRow].photo }
        } catch (error: DomainError) {
            onError(error.code)
            emptyMap()
        }
    }

    private suspend fun findDuplicates(queries: List<Pair<Long, ScanDuplicateQuery>>) = if (queries.isEmpty()) {
        emptyMap()
    } else {
        try {
            scans.duplicates(queries.map { it.second }).associate { found ->
                queries[found.rowIndex].first to
                    found.expense
            }
        } catch (error: DomainError) {
            onError(error.code)
            emptyMap()
        }
    }
}
