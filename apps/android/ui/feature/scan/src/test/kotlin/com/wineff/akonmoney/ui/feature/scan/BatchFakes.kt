package com.wineff.akonmoney.ui.feature.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanRepository
import kotlinx.coroutines.CompletableDeferred
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal val BATCH_ZONE = ZoneId.of("Asia/Manila")
internal val BATCH_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), BATCH_ZONE)
internal val TRANSFER_DATE: LocalDate = LocalDate.of(2026, 12, 29)
internal const val RECEIPT_PHOTO = "/cache/scan/capture-1.jpg"
internal const val TRANSFER_PHOTO = "content://media/picker/0/2"
internal const val BLURRY_PHOTO = "/cache/scan/capture-3.jpg"
internal const val FIRST = "photo-1"
internal const val SECOND = "photo-2"
internal const val THIRD = "photo-3"

internal fun transferRow(name: String, minor: Long, kind: ScanRowKind = ScanRowKind.Item) =
    ScanRow(kind, name, name, minor, TRANSFER_DATE, included = true, flags = emptyList())

internal fun transfer(): ScanParse = receipt(
    rows = listOf(
        transferRow("Transfer · PAG-IBIG MP2", 500_000),
        transferRow("Fee · PAG-IBIG MP2", 1_500, ScanRowKind.Service),
    ),
    total = null,
).copy(
    date = TRANSFER_DATE,
    time = null,
    storeName = null,
    confirmation = ScanConfirmation.Transfer,
    payee = "PAG-IBIG MP2",
    discountSeen = false,
    lines = emptyList(),
)

internal class PhotoImages(private val inner: FakeImages = FakeImages()) : ScanImages by inner {
    val failing = mutableSetOf<String>()
    var gate: CompletableDeferred<Unit>? = null
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    val discarded get() = inner.discarded

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        if (source == BLURRY_PHOTO) gate?.await()
        gates[source]?.await()
        if (source in failing) throw DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        return OcrPage(if (source == TRANSFER_PHOTO) 2 else 1, 1, emptyList())
    }
}

internal class PhotoScans(val inner: FakeScans) : ScanRepository by inner {
    var blurry = false

    override suspend fun parse(page: OcrPage, currencyCode: String): ScanParse = when {
        page.width == 2 -> transfer()
        blurry -> receipt(rows = emptyList()).copy(problems = listOf(ScanProblem.Unreadable))
        else -> inner.parse
    }
}
