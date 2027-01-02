package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanSpeed
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.model.tagKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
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
    private class Source(val path: String, val crop: ScanCrop, val keepOnFailure: Boolean, val fromCamera: Boolean)

    private val lock = Any()
    private val state = MutableStateFlow<ScanProgress>(ScanProgress.Idle)
    private val batchState = MutableStateFlow(ScanBatch())
    private val sources = mutableMapOf<Long, Source>()
    private var worker: Job? = null
    private var nextId = 1L

    @Volatile
    var watched: Boolean = false
        set(value) {
            field = value
            if (value) notifications.clear()
        }

    val progress: StateFlow<ScanProgress> = state.asStateFlow()

    val batch: StateFlow<ScanBatch> = batchState.asStateFlow()

    @Volatile
    var fromCamera: Boolean = true
        private set

    fun start(source: String, crop: ScanCrop, fromCamera: Boolean = true) {
        begin(Source(source, crop, keepOnFailure = false, fromCamera), null, more = false)
    }

    fun startBatch(
        source: String,
        crop: ScanCrop,
        fromCamera: Boolean = true,
        thumbnail: ScanPreview? = null,
        more: Boolean = false,
    ): Long = begin(Source(source, crop, keepOnFailure = true, fromCamera), thumbnail, more)

    fun addPhoto(
        source: String,
        crop: ScanCrop,
        fromCamera: Boolean = true,
        thumbnail: ScanPreview? = null,
        target: String? = null,
        more: Boolean = false,
    ): Long {
        val id = enqueue(Source(source, crop, keepOnFailure = true, fromCamera), thumbnail, target, more)
        kick()
        return id
    }

    fun doneAdding() {
        mutate { it.copy(collecting = false) }
        dropUnusable()
        announce()
    }

    fun remove(id: Long): Boolean = synchronized(lock) {
        val photo = batchState.value.shown.firstOrNull { it.id == id }
        val removable = photo != null && photo.state !is ScanPhotoState.Reading
        if (removable) mutate { batch -> batch.mapPhoto(id) { it.copy(removed = true) } }
        removable
    }

    fun expire(id: Long) {
        val path =
            synchronized(lock) {
                val photo = batchState.value.photos.firstOrNull { it.id == id && it.removed && it.target == null }
                photo?.let {
                    mutate { batch -> batch.copy(photos = batch.photos.filterNot { item -> item.id == id }) }
                    sources.remove(id)?.path
                }
            }
        path?.let { discardLater(listOf(it)) }
    }

    fun restore(id: Long) {
        mutate { batch -> batch.mapPhoto(id) { it.copy(removed = false) } }
        kick()
    }

    fun retry(id: Long, target: String): Long? {
        val source = synchronized(lock) { sources.remove(id) } ?: return null
        val retried = enqueue(source, null, target, more = false)
        kick()
        return retried
    }

    fun release(id: Long) = mutate { batch -> batch.copy(photos = batch.photos.filterNot { it.id == id }) }

    fun skip(id: Long) {
        val source = synchronized(lock) { sources.remove(id) }
        release(id)
        source?.let { discardLater(listOf(it.path)) }
    }

    fun end() = cancel()

    fun cancel() {
        val paths =
            synchronized(lock) {
                worker?.cancel()
                worker = null
                sources.values.map { it.path }.also { sources.clear() }
            }
        mutate { ScanBatch() }
        notifications.clear()
        discardLater(paths)
    }

    fun take(): ScanResult? {
        val ready = state.value as? ScanProgress.Ready ?: return null
        takeBatch()
        return ready.result
    }

    fun takeBatch(): List<ScanPhoto>? {
        val taken: List<ScanPhoto>
        val dropped: List<String>
        synchronized(lock) {
            val current = batchState.value
            if (!current.finished) return null
            taken = current.shown
            val removed = current.photos.filter { it.removed && it.target == null }.map { it.id }
            dropped = removed.mapNotNull { sources.remove(it)?.path }
            mutate { it.copy(photos = it.photos.filter { photo -> photo.target != null }) }
        }
        notifications.clear()
        discardLater(dropped)
        return taken
    }

    fun dismissFailure() {
        if (state.value is ScanProgress.Failed) cancel()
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

    private fun begin(source: Source, thumbnail: ScanPreview?, more: Boolean): Long {
        cancel()
        val id = enqueue(source, thumbnail, null, more)
        kick()
        return id
    }

    private fun enqueue(source: Source, thumbnail: ScanPreview?, target: String?, more: Boolean) = synchronized(lock) {
        val id = nextId++
        sources[id] = source
        if (target == null) fromCamera = source.fromCamera
        mutate { batch ->
            val number = if (target == null) batch.photos.count { it.target == null } + 1 else 0
            val photo =
                ScanPhoto(id, source.fromCamera, thumbnail, ScanPhotoState.Waiting, target = target, number = number)
            batch.copy(photos = batch.photos + photo, collecting = if (target == null) more else batch.collecting)
        }
        id
    }

    private fun kick() {
        synchronized(lock) {
            if (worker != null || nextWaiting() == null) return
            val job = scope.launch(start = CoroutineStart.LAZY) { drain() }
            worker = job
            job.start()
        }
    }

    private fun nextWaiting(): ScanPhoto? =
        batchState.value.photos.firstOrNull { !it.removed && it.state == ScanPhotoState.Waiting }

    private suspend fun drain() {
        val self = currentCoroutineContext()[Job]
        while (true) {
            val next =
                synchronized(lock) {
                    nextWaiting() ?: run {
                        if (worker === self) worker = null
                        null
                    }
                } ?: break
            read(next.id)
        }
        announce()
    }

    private suspend fun read(id: Long) {
        val source = synchronized(lock) { sources[id] }
        if (source == null) {
            setState(id, ScanPhotoState.Failed(ScanFailure.Error(ErrorCode.ScanReaderFailed)))
            return
        }
        val started = elapsedNanos()
        setState(id, ScanPhotoState.Reading(ScanStage.Preparing, 0f))
        val outcome = runCatching { readAndParse(id, source) }
        outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val result = outcome.getOrElse { failure -> ScanPhotoState.Failed(ScanFailure.Error(codeOf(failure))) }
        if (result is ScanPhotoState.Done || !source.keepOnFailure || !retryable(id)) {
            withContext(NonCancellable) { forget(id, source) }
        }
        val millis = (elapsedNanos() - started) / NANOS_PER_MILLI
        setState(id, if (result is ScanPhotoState.Done) result.copy(millis = millis) else result)
    }

    private fun retryable(id: Long): Boolean {
        val batch = batchState.value
        val photo = batch.photos.firstOrNull { it.id == id } ?: return false
        return photo.target != null || batch.collecting || batch.shown.size > 1
    }

    private fun dropUnusable() {
        val paths =
            synchronized(lock) {
                val batch = batchState.value
                val single = batch.shown.singleOrNull()?.takeIf {
                    it.state is ScanPhotoState.Failed && !batch.collecting
                }
                listOfNotNull(single?.let { sources.remove(it.id)?.path })
            }
        discardLater(paths)
    }

    private suspend fun forget(id: Long, source: Source) {
        val owned = synchronized(lock) { sources[id] === source && sources.remove(id) != null }
        if (owned) images.discard(source.path)
    }

    private suspend fun readAndParse(id: Long, source: Source): ScanPhotoState {
        val current = settings.settings().first()
        val page =
            images.read(source.path, source.crop, current.reader) { fraction ->
                updateState(id) {
                    if (it is ScanPhotoState.Reading) {
                        it.copy(
                            stage = ScanStage.FindingText,
                            fraction = fraction,
                        )
                    } else {
                        it
                    }
                }
            }
        if (!source.keepOnFailure) withContext(NonCancellable) { forget(id, source) }
        setState(id, ScanPhotoState.Reading(ScanStage.UnderstandingRows, 1f, page.lines.size, page.stats))
        val parseStart = elapsedNanos()
        val parse = scans.parse(page, mainCurrency.code())
        val parseMillis = (elapsedNanos() - parseStart) / NANOS_PER_MILLI
        val timings = timingsOf(page, parseMillis, null)
        return when {
            parse.rows.isEmpty() && ScanProblem.Unreadable in parse.problems -> {
                val readable = scans.readability(page)
                val blurry = timings.copy(median = readable?.median, unreadableBelow = readable?.minimum)
                ScanPhotoState.Failed(ScanFailure.Unreadable, blurry)
            }

            parse.rows.isEmpty() -> ScanPhotoState.Failed(ScanFailure.NoRows, timings)

            else -> {
                setState(id, ScanPhotoState.Reading(ScanStage.MatchingTags, 1f, page.lines.size, page.stats))
                val tagsStart = elapsedNanos()
                val suggestions =
                    if (current.suggestTags) {
                        scans.suggestTags(queriesOf(parse), parse.storeName)
                    } else {
                        parse.rows.map {
                            emptyList()
                        }
                    }
                val tagsMillis = (elapsedNanos() - tagsStart) / NANOS_PER_MILLI
                ScanPhotoState.Done(ScanResult(id, parse, suggestions), timings.copy(tagsMillis = tagsMillis), 0L)
            }
        }
    }

    private fun timingsOf(page: OcrPage, parseMillis: Long?, tagsMillis: Long?): ScanTimings {
        val scores = page.lines.map { it.score }
        return ScanTimings(
            page.stats,
            page.lines.size,
            scores.takeIf {
                it.isNotEmpty()
            }?.average(),
            parseMillis,
            tagsMillis,
        )
    }

    private fun codeOf(failure: Throwable): ErrorCode = (failure as? DomainError)?.code ?: ErrorCode.ScanReaderFailed

    private fun queriesOf(parse: ScanParse): List<TagQuery> {
        val confirmation = parse.confirmation != null
        val payee = parse.payee.takeIf { confirmation }
        return parse.rows.map { TagQuery(it.note.ifBlank { it.name }, payee, it.kind.tagKind(confirmation)) }
    }

    private fun setState(id: Long, value: ScanPhotoState) = updateState(id) { value }

    private fun updateState(id: Long, change: (ScanPhotoState) -> ScanPhotoState) =
        mutate { batch -> batch.mapPhoto(id) { it.copy(state = change(it.state)) } }

    private fun mutate(change: (ScanBatch) -> ScanBatch) {
        synchronized(lock) {
            val next = change(batchState.value)
            batchState.value = next
            state.value = progressOf(next)
        }
    }

    private fun discardLater(paths: List<String>) {
        if (paths.isEmpty()) return
        scope.launch(NonCancellable) { paths.forEach { images.discard(it) } }
    }

    private fun announce() {
        val current = batchState.value
        if (watched || !current.finished) return
        if (current.rows > 0) notifications.ready(current.rows) else notifications.failed()
    }

    private fun progressOf(batch: ScanBatch): ScanProgress {
        val shown = batch.shown
        val single = shown.singleOrNull()
        return when {
            shown.isEmpty() -> ScanProgress.Idle

            single != null && !batch.collecting -> progressOf(single.state)

            batch.finished ->
                shown.firstNotNullOfOrNull {
                    (it.state as? ScanPhotoState.Done)?.result
                }?.let { ScanProgress.Ready(it) }
                    ?: ScanProgress.Failed(ScanFailure.NoRows)

            else -> ScanProgress.Reading(shown.count { it.settled }.toFloat() / shown.size)
        }
    }

    private fun progressOf(photo: ScanPhotoState): ScanProgress = when (photo) {
        ScanPhotoState.Waiting -> ScanProgress.Reading(0f)

        is ScanPhotoState.Reading ->
            if (photo.stage <= ScanStage.FindingText) ScanProgress.Reading(photo.fraction) else ScanProgress.Matching

        is ScanPhotoState.Done -> ScanProgress.Ready(photo.result)

        is ScanPhotoState.Failed -> ScanProgress.Failed(photo.failure)
    }

    private fun ScanBatch.mapPhoto(id: Long, change: (ScanPhoto) -> ScanPhoto): ScanBatch =
        copy(photos = photos.map { if (it.id == id) change(it) else it })

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
