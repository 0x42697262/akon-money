package com.wineff.akonmoney.domain.model

import java.time.LocalDate
import java.time.LocalTime

data class OcrPoint(val x: Double, val y: Double)

data class OcrLine(val text: String, val score: Double, val corners: List<OcrPoint>)

enum class OcrModel { Small, Tiny }

data class OcrStats(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val detectorSide: Int,
    val prepMillis: Long,
    val detectMillis: Long,
    val recognizeMillis: Long,
    val model: OcrModel,
    val threads: Int,
)

data class OcrPage(val width: Int, val height: Int, val lines: List<OcrLine>, val stats: OcrStats? = null)

enum class ScanRowKind { Item, Tax, Service }

enum class ScanRowFlag {
    AboveTotal,
    MaybeBalance,
    MaybeCredit,
    MaybeSummary,
    MaybeDuplicateLine,
    UnparsedLine,
    VatInside,
    MoneyReceived,
    TransferFailed,
    NotCompleted,
    FractionNotHeld,
}

enum class ScanLineReason {
    Total,
    Subtotal,
    VatBreakdown,
    Tender,
    Credit,
    ItemCount,
    Discount,
    Balance,
    UnitPrice,
    Quantity,
    Points,
    Rounding,
    Zero,
    Repeated,
    Waived,
    StatusBar,
    Converted,
}

enum class ScanCurrencySource { Line, Page, Rows, Dollar, Main }

enum class ScanProblem {
    Unreadable,
    NoRows,
    NoDate,
    RowsDifferFromTotal,
    SeveralReceipts,
    AmbiguousSigns,
    RowsAfterTotal,
    PossibleBalances,
    MoneyReceived,
    TransferFailed,
    NotCompleted,
    UnclearTransaction,
}

enum class ScanConfirmation { Transfer, Payment }

enum class ScanVat { NotPrinted, Inside, Added, Unsure }

data class ScanRow(
    val kind: ScanRowKind,
    val name: String,
    val note: String,
    val amountMinor: Long,
    val date: LocalDate?,
    val included: Boolean,
    val flags: List<ScanRowFlag>,
    val currencyCode: String? = null,
    val currencySource: ScanCurrencySource = ScanCurrencySource.Main,
    val currencyUnsure: Boolean = false,
    val mainAmountMinor: Long? = null,
    val exactRate: String? = null,
)

data class ScanLine(val label: String, val amountMinor: Long, val reason: ScanLineReason)

data class ScanParse(
    val rows: List<ScanRow>,
    val currencyCode: String,
    val date: LocalDate?,
    val time: LocalTime?,
    val storeName: String?,
    val totalMinor: Long?,
    val totalPrinted: Boolean,
    val vat: ScanVat,
    val discountSeen: Boolean,
    val lines: List<ScanLine>,
    val problems: List<ScanProblem>,
    val confirmation: ScanConfirmation? = null,
    val payee: String? = null,
    val mainCurrencyCode: String = currencyCode,
    val rateNeeds: List<RateNeed> = emptyList(),
)

data class ScanNote(val text: String, val shortened: Boolean, val fits: Boolean)

data class ScanDuplicateQuery(
    val amountMinor: Long,
    val currencyCode: String,
    val date: LocalDate,
    val note: String,
    val sharedNote: String?,
)

enum class ScanDuplicateMatch { Likely, Possible }

data class ScanDuplicate(val rowIndex: Int, val matched: ScanDuplicateMatch, val expense: Expense)

data class ScanBatchDuplicate(val rowIndex: Int, val matched: ScanDuplicateMatch, val earlierRow: Int)

data class ScanReadability(val median: Double?, val minimum: Double)

data class ScanAmount(
    val amountMinor: Long,
    val currencyCode: String,
    val rate: String? = null,
    val mainAmountMinor: Long? = null,
)

data class ScanCurrencySum(val currencyCode: String, val sumMinor: Long?)

data class ScanTotals(
    val count: Int,
    val sumMinor: Long?,
    val otherCurrencyCount: Int,
    val differenceMinor: Long?,
    val matchesTotal: Boolean,
    val byCurrency: List<ScanCurrencySum> = emptyList(),
    val mainMinor: Long? = null,
    val rowMainMinor: List<Long?> = emptyList(),
)

data class ScanCorner(val x: Float, val y: Float)

data class ScanCrop(val corners: List<ScanCorner>, val quarterTurns: Int) {
    companion object {
        val Full: ScanCrop =
            ScanCrop(listOf(ScanCorner(0f, 0f), ScanCorner(1f, 0f), ScanCorner(1f, 1f), ScanCorner(0f, 1f)), 0)
    }
}

data class ScanPreview(val width: Int, val height: Int, val pixels: IntArray) {
    override fun equals(other: Any?): Boolean =
        other is ScanPreview && other.width == width && other.height == height && other.pixels.contentEquals(pixels)

    override fun hashCode(): Int = (width * PRIME + height) * PRIME + pixels.contentHashCode()

    fun scaledTo(side: Int): ScanPreview {
        val longest = maxOf(width, height)
        if (longest <= side || longest == 0) return this
        val outWidth = (width.toLong() * side / longest).toInt().coerceAtLeast(1)
        val outHeight = (height.toLong() * side / longest).toInt().coerceAtLeast(1)
        val out = IntArray(outWidth * outHeight)
        for (y in 0 until outHeight) {
            val fromY = (y.toLong() * height / outHeight).toInt()
            for (x in 0 until outWidth) {
                out[y * outWidth + x] = pixels[fromY * width + (x.toLong() * width / outWidth).toInt()]
            }
        }
        return ScanPreview(outWidth, outHeight, out)
    }

    private companion object {
        const val PRIME = 31
    }
}

data class ScanSpeed(val readMillis: Long, val parseMillis: Long, val rows: Int, val lines: Int)
