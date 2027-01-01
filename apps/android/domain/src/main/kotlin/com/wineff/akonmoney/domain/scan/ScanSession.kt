package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanSpeed
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.model.tagKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ScanResult(val id: Long, val parse: ScanParse, val suggestions: List<List<TagSuggestion>>)

sealed interface ScanFailure {
    data object Unreadable : ScanFailure

    data object NoRows : ScanFailure

    data class Error(val code: ErrorCode) : ScanFailure
}

sealed interface ScanProgress {
    data object Idle : ScanProgress

    data class Reading(val fraction: Float) : ScanProgress

    data object Matching : ScanProgress

    data class Ready(val result: ScanResult) : ScanProgress

    data class Failed(val failure: ScanFailure) : ScanProgress
}

interface ScanNotifications {
    fun ready(rows: Int)

    fun failed()

    fun clear()
}

fun interface MainCurrencyCode {
    suspend fun code(): String
}

class ScanSession(
    private val images: ScanImages,
    private val scans: ScanRepository,
    private val settings: ScanSettingsRepository,
    private val mainCurrency: MainCurrencyCode,
    private val notifications: ScanNotifications,
    private val scope: CoroutineScope,
    private val elapsedNanos: () -> Long,
) {
    private val state = MutableStateFlow<ScanProgress>(ScanProgress.Idle)
    private var job: Job? = null
    private var nextId = 1L

    @Volatile
    var watched: Boolean = false
        set(value) {
            field = value
            if (value) notifications.clear()
        }

    val progress: StateFlow<ScanProgress> = state.asStateFlow()

    @Volatile
    var fromCamera: Boolean = true
        private set

    fun start(source: String, crop: ScanCrop, fromCamera: Boolean = true) {
        job?.cancel()
        notifications.clear()
        this.fromCamera = fromCamera
        state.value = ScanProgress.Reading(0f)
        val id = nextId++
        job = scope.launch { run(id, source, crop) }
    }

    fun cancel() {
        job?.cancel()
        job = null
        state.value = ScanProgress.Idle
        notifications.clear()
    }

    fun take(): ScanResult? {
        val ready = state.value as? ScanProgress.Ready ?: return null
        state.value = ScanProgress.Idle
        notifications.clear()
        return ready.result
    }

    fun dismissFailure() {
        if (state.value is ScanProgress.Failed) state.value = ScanProgress.Idle
        notifications.clear()
    }

    suspend fun testSpeed(reader: ScanReader): ScanSpeed {
        val timed = runCatching { timeSample(reader) }
        val failure = timed.exceptionOrNull()
        if (failure is CancellationException || failure is DomainError) throw failure
        return timed.getOrElse { throw DomainError.Storage(it.javaClass.name, it, ErrorCode.ScanReaderFailed) }
    }

    private suspend fun timeSample(reader: ScanReader): ScanSpeed {
        val start = elapsedNanos()
        val page = images.readSample(reader) {}
        val read = elapsedNanos()
        val parse = scans.parse(page, mainCurrency.code())
        val done = elapsedNanos()
        return ScanSpeed(
            readMillis = (read - start) / NANOS_PER_MILLI,
            parseMillis = (done - read) / NANOS_PER_MILLI,
            rows = parse.rows.count { it.included },
            lines = page.lines.size,
        )
    }

    private suspend fun run(id: Long, source: String, crop: ScanCrop) {
        val outcome =
            try {
                runCatching { readAndParse(id, source, crop) }
            } finally {
                withContext(NonCancellable) { images.discard(source) }
            }
        outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val progress = outcome.getOrElse { failure -> ScanProgress.Failed(ScanFailure.Error(codeOf(failure))) }
        state.value = progress
        announce(progress)
    }

    private suspend fun readAndParse(id: Long, source: String, crop: ScanCrop): ScanProgress {
        val current = settings.settings().first()
        val page = images.read(source, crop, current.reader) { fraction ->
            if (state.value is ScanProgress.Reading) state.value = ScanProgress.Reading(fraction)
        }
        withContext(NonCancellable) { images.discard(source) }
        state.value = ScanProgress.Matching
        val parse = scans.parse(page, mainCurrency.code())
        return outcomeOf(id, parse, current.suggestTags)
    }

    private fun codeOf(failure: Throwable): ErrorCode = (failure as? DomainError)?.code ?: ErrorCode.ScanReaderFailed

    private suspend fun outcomeOf(id: Long, parse: ScanParse, suggest: Boolean): ScanProgress = when {
        parse.rows.isEmpty() && ScanProblem.Unreadable in parse.problems ->
            ScanProgress.Failed(ScanFailure.Unreadable)

        parse.rows.isEmpty() -> ScanProgress.Failed(ScanFailure.NoRows)

        else -> {
            val suggestions =
                if (suggest) {
                    scans.suggestTags(queriesOf(parse), parse.storeName)
                } else {
                    parse.rows.map { emptyList() }
                }
            ScanProgress.Ready(ScanResult(id, parse, suggestions))
        }
    }

    private fun queriesOf(parse: ScanParse): List<TagQuery> {
        val confirmation = parse.confirmation != null
        val payee = parse.payee.takeIf { confirmation }
        return parse.rows.map { TagQuery(it.note.ifBlank { it.name }, payee, it.kind.tagKind(confirmation)) }
    }

    private fun announce(outcome: ScanProgress) {
        if (watched) return
        when (outcome) {
            is ScanProgress.Ready -> notifications.ready(outcome.result.parse.rows.size)
            is ScanProgress.Failed -> notifications.failed()
            else -> Unit
        }
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
