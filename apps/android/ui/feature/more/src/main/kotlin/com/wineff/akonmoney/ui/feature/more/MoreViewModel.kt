package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.catchDomainError
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class MoreItem { NeedsDate, Sync, Tags, Backup, Settings, DebugLog, About, Gallery }

@Immutable
sealed interface SyncSummary {
    data object Unavailable : SyncSummary

    data object Off : SyncSummary

    data object UpToDate : SyncSummary

    data object Syncing : SyncSummary

    data class Waiting(val changes: Long) : SyncSummary

    data object Failed : SyncSummary

    data object Paused : SyncSummary

    data object RotationOwed : SyncSummary
}

@Immutable
data class MoreState(
    val load: LoadState = LoadState.Loading,
    val expenseCount: Long = 0,
    val tagCount: Int = 0,
    val categoryCount: Int = 0,
    val undatedCount: Int = 0,
    val sync: SyncSummary? = null,
)

class MoreViewModel(
    expenses: ExpenseRepository,
    tags: TagRepository,
    preferences: PreferencesRepository,
    dateRepair: DateRepairRepository,
    sync: SyncRepository? = null,
) : ViewModel() {
    private val loadRetry = LoadRetry()

    val state: StateFlow<MoreState> =
        combine(
            expenses.expenses(ExpenseQuery(pageSize = 1)).map { it.total },
            tags.tags(),
            preferences.preferences(),
            dateRepair.expensesNeedingDate().map { it.size },
            syncSummary(sync),
        ) { total, allTags, prefs, undated, summary ->
            MoreState(
                load = LoadState.Content,
                expenseCount = total,
                tagCount = allTags.size,
                categoryCount = (prefs.categories + allTags.map { it.category }).distinct().size,
                undatedCount = undated,
                sync = summary,
            )
        }.recoverLoad(loadRetry) { MoreState(load = LoadState.Error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(MoreConstants.STOP_TIMEOUT_MILLIS), MoreState())

    fun retry() = loadRetry.retry()
}

private fun syncSummary(sync: SyncRepository?): Flow<SyncSummary?> {
    if (sync == null) return flowOf(null)
    return combine(sync.status(), sync.activity(), ::summaryOf).catchDomainError { null }
}

private fun summaryOf(status: SyncStatus, activity: SyncActivity): SyncSummary = when {
    status.state == SyncState.NotConfigured -> SyncSummary.Unavailable

    status.state == SyncState.SignedOut -> SyncSummary.Off

    status.rotationOwed -> SyncSummary.RotationOwed

    status.stoppedBy != null || status.state == SyncState.IdentityUnknown ||
        status.state == SyncState.SignOutUnfinished -> SyncSummary.Paused

    activity is SyncActivity.Running || status.state == SyncState.Resuming -> SyncSummary.Syncing

    activity is SyncActivity.Failed -> SyncSummary.Failed

    status.unpushed > 0 -> SyncSummary.Waiting(status.unpushed)

    else -> SyncSummary.UpToDate
}

object MoreConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
}
