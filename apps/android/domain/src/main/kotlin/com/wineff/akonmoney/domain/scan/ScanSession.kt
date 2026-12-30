package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanSpeed
import com.wineff.akonmoney.domain.model.ScanTagSuggestion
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

data class ScanResult(val id: Long, val parse: ScanParse, val suggestions: List<ScanTagSuggestion?>)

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

    fun start(source: String, crop: ScanCrop) {
        job?.cancel()
        notifications.clear()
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
        try {
            val current = settings.settings().first()
            val page = images.read(source, crop, current.reader) { fraction ->
                if (state.value is ScanProgress.Reading) state.value = ScanProgress.Reading(fraction)
            }
            withContext(NonCancellable) { images.discard(source) }
            state.value = ScanProgress.Matching
            val parse = scans.parse(page, mainCurrency.code())
            val outcome = outcomeOf(id, parse, current.suggestTags)
            state.value = outcome
            announce(outcome)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: DomainError) {
            val failed = ScanProgress.Failed(ScanFailure.Error(error.code))
            state.value = failed
            announce(failed)
        } finally {
            withContext(NonCancellable) { images.discard(source) }
        }
    }

    private suspend fun outcomeOf(id: Long, parse: ScanParse, suggest: Boolean): ScanProgress = when {
        parse.rows.isEmpty() && ScanProblem.Unreadable in parse.problems ->
            ScanProgress.Failed(ScanFailure.Unreadable)

        parse.rows.isEmpty() -> ScanProgress.Failed(ScanFailure.NoRows)

        else -> {
            val suggestions =
                if (suggest) {
                    scans.suggestTags(parse.rows.map { it.name.ifBlank { it.note } }, parse.storeName)
                } else {
                    parse.rows.map { null }
                }
            ScanProgress.Ready(ScanResult(id, parse, suggestions))
        }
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
