package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.ffi.StoreInterface
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

internal class CurrencyTable(currencies: List<Currency>) {
    private val byCode: Map<String, Currency> = currencies.associateBy { it.code }

    val all: List<Currency> = currencies

    fun of(code: String, exponent: Int = DataConstants.FALLBACK_EXPONENT): Currency =
        byCode[code.trim().uppercase()] ?: Currency(code, code, exponent, onlineRates = false)
}

internal class CoreSession(val core: AkonCore, val currencies: CurrencyTable, private val clock: Clock) {
    val store: StoreInterface get() = core.store

    fun today(): LocalDate = LocalDate.now(clock)

    fun zoneId(): String {
        val zone = clock.zone.normalized()
        val readable = zone is ZoneOffset || core.isKnownZone(zone.id)
        return if (readable) zone.id else zone.rules.getOffset(clock.instant()).id
    }
}

internal class CoreRunner(
    private val open: () -> AkonCore,
    val dispatcher: CoroutineDispatcher,
    val clock: Clock,
    private val onError: (DomainError) -> Unit,
    val log: EventLog,
) : AutoCloseable {
    private val opened = lazy(open)
    private val session by lazy {
        val core = opened.value
        CoreSession(core, CurrencyTable(core.currencies().map { it.toDomain() }), clock)
    }
    private val writeLock = Mutex()
    private val changeSignal =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val localWriteSignal =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val changes: SharedFlow<Unit> = changeSignal.asSharedFlow()

    val localWrites: SharedFlow<Unit> = localWriteSignal.asSharedFlow()

    suspend fun <T> call(block: CoreSession.() -> T): T = withContext(dispatcher) {
        reporting { mappingErrors { session.block() } }
    }

    suspend fun <T> write(block: CoreSession.() -> T): T = writeLock.withLock { call(block) }.also {
        changeSignal.emit(Unit)
        localWriteSignal.emit(Unit)
    }

    suspend fun <T> syncing(block: () -> T): T = io(block).also { changeSignal.emit(Unit) }

    fun <T> onSession(block: CoreSession.() -> T): T = mappingErrors { session.block() }

    suspend fun <T> io(block: () -> T): T = withContext(dispatcher) { reporting { mappingErrors(block) } }

    private inline fun <T> reporting(block: () -> T): T = try {
        block()
    } catch (error: DomainError) {
        onError(error)
        throw error
    }

    suspend fun cleanup(block: () -> Unit) = withContext(dispatcher + NonCancellable) { block() }

    fun <T> observe(block: CoreSession.() -> T): Flow<T> = changeSignal.onStart { emit(Unit) }.mapLatest { call(block) }

    override fun close() {
        if (opened.isInitialized()) opened.value.close()
    }
}
