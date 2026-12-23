package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class MoreItem { NeedsDate, Tags, Backup, Settings, DebugLog, About, Gallery }

@Immutable
data class MoreState(
    val load: LoadState = LoadState.Loading,
    val expenseCount: Long = 0,
    val tagCount: Int = 0,
    val categoryCount: Int = 0,
    val undatedCount: Int = 0,
    val comingSoon: MoreItem? = null,
)

class MoreViewModel(
    expenses: ExpenseRepository,
    tags: TagRepository,
    preferences: PreferencesRepository,
    dateRepair: DateRepairRepository,
) : ViewModel() {
    private val comingSoon = MutableStateFlow<MoreItem?>(null)
    private val loadRetry = LoadRetry()

    val state: StateFlow<MoreState> =
        combine(
            expenses.expenses(ExpenseQuery(pageSize = 1)).map { it.total },
            tags.tags(),
            preferences.preferences(),
            dateRepair.expensesNeedingDate().map { it.size },
            comingSoon,
        ) { total, allTags, prefs, undated, soon ->
            MoreState(
                load = LoadState.Content,
                expenseCount = total,
                tagCount = allTags.size,
                categoryCount = (prefs.categories + allTags.map { it.category }).distinct().size,
                undatedCount = undated,
                comingSoon = soon,
            )
        }.recoverLoad(loadRetry) { MoreState(load = LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(MoreConstants.STOP_TIMEOUT_MILLIS), MoreState())

    fun retry() = loadRetry.retry()

    fun showComingSoon(item: MoreItem) {
        comingSoon.value = item
    }

    fun dismiss() {
        comingSoon.value = null
    }
}

object MoreConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
}
