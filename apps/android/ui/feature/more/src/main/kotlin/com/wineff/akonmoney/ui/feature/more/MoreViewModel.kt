package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class MoreItem { Tags, Income, Backup, Settings, DebugLog, About, Gallery }

@Immutable
data class MoreState(
    val loading: Boolean = true,
    val expenseCount: Long = 0,
    val tagCount: Int = 0,
    val categoryCount: Int = 0,
    val comingSoon: MoreItem? = null,
)

class MoreViewModel(expenses: ExpenseRepository, tags: TagRepository, preferences: PreferencesRepository) :
    ViewModel() {
    private val comingSoon = MutableStateFlow<MoreItem?>(null)

    val state: StateFlow<MoreState> =
        combine(
            expenses.expenses(ExpenseQuery(pageSize = 1)).map { it.total },
            tags.tags(),
            preferences.preferences(),
            comingSoon,
        ) { total, allTags, prefs, soon ->
            MoreState(
                loading = false,
                expenseCount = total,
                tagCount = allTags.size,
                categoryCount = (prefs.categories + allTags.map { it.category }).distinct().size,
                comingSoon = soon,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(MoreConstants.STOP_TIMEOUT_MILLIS), MoreState())

    fun showComingSoon(item: MoreItem) {
        comingSoon.value = item
    }

    fun dismiss() {
        comingSoon.value = null
    }
}

object MoreConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val ASCII_LIMIT = 128
    const val DECIMAL_POINT = '.'
    const val INCOME_MAX_CHARS = 15
}
