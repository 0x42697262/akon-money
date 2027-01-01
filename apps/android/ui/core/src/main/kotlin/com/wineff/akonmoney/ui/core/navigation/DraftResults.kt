package com.wineff.akonmoney.ui.core.navigation

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import com.wineff.akonmoney.domain.model.ExchangeRate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.Serializable

data class DraftTarget(val requestKey: String, val rowId: Long? = null, val position: Int = 0, val count: Int = 0) :
    Serializable {
    val isNewRow: Boolean get() = rowId == null

    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class DraftResult(
    val target: DraftTarget,
    val seed: ExpenseSeed,
    val amountMinor: Long,
    val rate: ExchangeRate? = null,
    val deleted: Boolean = false,
    val rateTyped: Boolean = false,
)

interface DraftResults {
    fun deliver(result: DraftResult)

    fun pending(requestKey: String): Flow<List<DraftResult>>

    fun consume(result: DraftResult)
}

class DraftResultBus :
    ViewModel(),
    DraftResults {
    private val waiting = MutableStateFlow<List<DraftResult>>(emptyList())

    override fun deliver(result: DraftResult) = waiting.update { it + result }

    override fun pending(requestKey: String): Flow<List<DraftResult>> =
        waiting.map { results -> results.filter { it.target.requestKey == requestKey } }

    override fun consume(result: DraftResult) = waiting.update { results -> results - result }
}

private object NoDraftResults : DraftResults {
    override fun deliver(result: DraftResult) = Unit

    override fun pending(requestKey: String): Flow<List<DraftResult>> = MutableStateFlow(emptyList())

    override fun consume(result: DraftResult) = Unit
}

val LocalDraftResults = staticCompositionLocalOf<DraftResults> { NoDraftResults }
