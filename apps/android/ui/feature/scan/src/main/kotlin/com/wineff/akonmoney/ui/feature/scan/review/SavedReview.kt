package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCurrencySource
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.bestGroup
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanPhoto
import com.wineff.akonmoney.domain.scan.ScanPhotoState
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
    val confirmationKind: ScanConfirmation? = null,
    val payee: String? = null,
) : Serializable {
    val mainCurrency: String get() = mainCode ?: currencyCode

    fun withRows(next: List<SavedRow>): SavedReview = copy(rows = ArrayList(next))

    fun mapRows(change: (SavedRow) -> SavedRow): SavedReview = withRows(rows.map(change))

    fun mapRow(id: Long, change: (SavedRow) -> SavedRow): SavedReview = mapRows { if (it.id == id) change(it) else it }

    companion object {
        private const val serialVersionUID: Long = 1L
        private const val REQUEST_PREFIX = "scan-"

        fun of(result: ScanResult, idBase: Long = 0L, requestKey: String = REQUEST_PREFIX + result.id): SavedReview {
            val parse = result.parse
            val rows =
                parse.rows.mapIndexed { index, row ->
                    val best = result.suggestions.getOrNull(index).orEmpty().bestGroup(
                        charge =
                        row.kind != ScanRowKind.Item,
                    )
                    val code = row.currencyCode ?: parse.currencyCode
                    SavedRow(
                        id = idBase + index.toLong() + 1,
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
                requestKey = requestKey,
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
                nextId = idBase + rows.size.toLong() + 1,
                confirmation = parse.confirmation != null,
                mainCode = parse.mainCurrencyCode,
                confirmationKind = parse.confirmation,
                payee = parse.payee.takeIf { parse.confirmation != null },
            )
        }
    }
}

enum class PhotoFailure { Unreadable, NoRows, ReaderFailed, FileFailed }

data class SavedPhoto(
    val key: String,
    val number: Int,
    val fromCamera: Boolean,
    val sessionId: Long?,
    val review: SavedReview?,
    val failure: PhotoFailure?,
    val reading: Boolean = false,
    val collapsed: Boolean = false,
) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedBatchReview(val photos: ArrayList<SavedPhoto>, val nextBlock: Long = photos.size.toLong()) :
    Serializable {
    val ready: List<SavedReview> get() = photos.mapNotNull { it.review }

    val several: Boolean get() = photos.size > 1 || photos.any { it.review == null }

    fun withPhotos(next: List<SavedPhoto>): SavedBatchReview = copy(photos = ArrayList(next))

    fun mapReviews(change: (SavedReview) -> SavedReview): SavedBatchReview =
        withPhotos(photos.map { photo -> photo.review?.let { photo.copy(review = change(it)) } ?: photo })

    fun mapPhoto(key: String, change: (SavedPhoto) -> SavedPhoto): SavedBatchReview =
        withPhotos(photos.map { if (it.key == key) change(it) else it })

    fun mapReview(key: String, change: (SavedReview) -> SavedReview): SavedBatchReview =
        mapPhoto(key) { photo -> photo.review?.let { photo.copy(review = change(it)) } ?: photo }

    fun photoOfRow(id: Long): SavedPhoto? = photos.firstOrNull { photo ->
        photo.review?.rows?.any { it.id == id } ==
            true
    }

    fun photoOfRequest(requestKey: String): SavedPhoto? = photos.firstOrNull { it.review?.requestKey == requestKey }

    companion object {
        private const val serialVersionUID: Long = 1L
        private const val KEY_PREFIX = "photo-"
        private const val FOLLOW_UP_PREFIX = "scan-"
        private const val FOLLOW_UP_SEPARATOR = "-"
        const val ROW_ID_STRIDE = 1_000_000L

        fun keyOf(number: Int): String = KEY_PREFIX + number

        fun of(photos: List<ScanPhoto>): SavedBatchReview = SavedBatchReview(
            ArrayList(
                photos.mapIndexed { index, photo ->
                    val number = numberOf(photo, index)
                    SavedPhoto(keyOf(number), number, photo.fromCamera, photo.id, null, null)
                        .settledWith(photo.state, ROW_ID_STRIDE * index, null)
                },
            ),
            photos.size.toLong(),
        )

        fun numberOf(photo: ScanPhoto, index: Int): Int = photo.number.takeIf { it > 0 } ?: (index + 1)

        fun followUpKey(key: String, id: Long): String = FOLLOW_UP_PREFIX + key + FOLLOW_UP_SEPARATOR + id
    }
}

fun SavedPhoto.settledWith(state: ScanPhotoState, idBase: Long, requestKey: String?): SavedPhoto = when (state) {
    is ScanPhotoState.Done -> {
        val review =
            if (requestKey ==
                null
            ) {
                SavedReview.of(state.result, idBase)
            } else {
                SavedReview.of(state.result, idBase, requestKey)
            }
        copy(review = review, failure = null, reading = false)
    }

    is ScanPhotoState.Failed -> copy(review = null, failure = failureOf(state.failure), reading = false)

    else -> copy(reading = true)
}

fun failureOf(failure: ScanFailure): PhotoFailure = when (failure) {
    ScanFailure.Unreadable -> PhotoFailure.Unreadable

    ScanFailure.NoRows -> PhotoFailure.NoRows

    is ScanFailure.Error -> if (failure.code ==
        ErrorCode.FileFailed
    ) {
        PhotoFailure.FileFailed
    } else {
        PhotoFailure.ReaderFailed
    }
}

fun PhotoFailure.asScanFailure(): ScanFailure = when (this) {
    PhotoFailure.Unreadable -> ScanFailure.Unreadable
    PhotoFailure.NoRows -> ScanFailure.NoRows
    PhotoFailure.ReaderFailed -> ScanFailure.Error(ErrorCode.ScanReaderFailed)
    PhotoFailure.FileFailed -> ScanFailure.Error(ErrorCode.FileFailed)
}

fun SavedBatchReview.withLostFollowUps(pending: Set<String>): SavedBatchReview {
    if (photos.none { it.reading && it.key !in pending }) return this
    return withPhotos(
        photos.map { photo ->
            if (photo.reading && photo.key !in pending) {
                photo.copy(reading = false, failure = photo.failure ?: PhotoFailure.ReaderFailed, sessionId = null)
            } else {
                photo
            }
        },
    )
}

fun SavedBatchReview.withFollowUp(key: String, photo: ScanPhoto, trim: (SavedReview) -> SavedReview): SavedBatchReview {
    if (!photo.settled) return mapPhoto(key) { it.copy(reading = true) }
    val requestKey = SavedBatchReview.followUpKey(key, photo.id)
    val block = nextBlock
    return mapPhoto(key) { saved ->
        val settled = saved.settledWith(photo.state, SavedBatchReview.ROW_ID_STRIDE * block, requestKey)
        settled.copy(review = settled.review?.let(trim), sessionId = photo.id)
    }.copy(nextBlock = block + 1)
}

fun SavedBatchReview.sessionIdsGoneFrom(vararg kept: SavedBatchReview?): List<Long> {
    val keys = kept.flatMap { it?.photos.orEmpty() }.map { it.key }.toSet()
    return photos.filter { it.key !in keys }.mapNotNull { it.sessionId }
}

fun SavedBatchReview.reopened(stale: (SavedRow) -> Boolean): SavedBatchReview? {
    if (ready.none { review -> review.rows.any(stale) }) return null
    return mapReviews { review -> review.mapRows { if (stale(it)) it.copy(duplicate = DuplicateChoice.Open) else it } }
}
