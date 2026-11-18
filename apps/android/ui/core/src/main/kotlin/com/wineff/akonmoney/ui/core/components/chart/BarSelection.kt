package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import java.io.Serializable

val LocalChartSelectMode = staticCompositionLocalOf { ChartSelectMode.Multi }

enum class BarState { Off, Included, Excluded }

@Immutable
data class BarSelection(val included: Set<String> = emptySet(), val excluded: Set<String> = emptySet()) {
    val isEmpty: Boolean get() = included.isEmpty() && excluded.isEmpty()

    val hasIncluded: Boolean get() = included.isNotEmpty()

    fun stateOf(key: String): BarState = when (key) {
        in included -> BarState.Included
        in excluded -> BarState.Excluded
        else -> BarState.Off
    }

    fun tap(key: String, mode: ChartSelectMode): BarSelection = when (mode) {
        ChartSelectMode.Multi ->
            BarSelection(included = if (key in included) included - key else included + key)

        ChartSelectMode.Tri ->
            when (stateOf(key)) {
                BarState.Off -> copy(included = included + key)
                BarState.Included -> copy(included = included - key, excluded = excluded + key)
                BarState.Excluded -> copy(excluded = excluded - key)
            }
    }

    fun scrub(key: String?): BarSelection = key?.let { BarSelection(included = setOf(it)) } ?: this

    fun clear(): BarSelection = BarSelection()

    fun effective(keys: List<String>): List<String>? {
        if (isEmpty) return null
        val base = if (included.isEmpty()) keys else keys.filter { it in included }
        return base.filterNot { it in excluded }
    }

    fun save(): SavedBarSelection = SavedBarSelection(ArrayList(included), ArrayList(excluded))

    companion object {
        fun restore(saved: SavedBarSelection?): BarSelection =
            saved?.let { BarSelection(it.included.toSet(), it.excluded.toSet()) } ?: BarSelection()
    }
}

data class SavedBarSelection(val included: ArrayList<String>, val excluded: ArrayList<String>) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}
