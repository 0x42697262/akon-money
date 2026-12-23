package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

class ProjectionViewModel(
    private val savedState: SavedStateHandle,
    private val projection: ProjectionRepository,
    currency: CurrencyRepository,
    private val clock: Clock,
) : ViewModel() {
    private var loaded: ProjectionData? = null
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<ProjectionEvent>(Channel.BUFFERED)

    val events: Flow<ProjectionEvent> = eventChannel.receiveAsFlow()

    private val tab =
        savedState
            .getStateFlow(ProjectionConstants.TAB_KEY, ProjectionTab.Projection.name)
            .map { name -> ProjectionTab.entries.firstOrNull { it.name == name } ?: ProjectionTab.Projection }

    val state: StateFlow<ProjectionState> =
        combine(
            projection.projection().onEach { loaded = it },
            currency.mainCurrency().distinctUntilChanged(),
            tab,
        ) { data, main, tab ->
            val format = main.format()
            val ready = hasProjection(data)
            ProjectionState(
                load = LoadState.Content,
                tab = tab,
                method = data.method,
                empty = !ready,
                projection = if (ready) projectionUi(data, format, YearMonth.now(clock)) else null,
                yearEnd = data.yearEnd?.takeIf { ready }?.let { yearEndUi(it, format) },
            )
        }.recoverLoad(loadRetry) { ProjectionState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(ProjectionConstants.STOP_TIMEOUT_MILLIS),
                ProjectionState(),
            )

    fun retry() = loadRetry.retry()

    fun selectTab(tab: ProjectionTab) {
        savedState[ProjectionConstants.TAB_KEY] = tab.name
    }

    fun setMethod(method: ProjectionMethod) {
        viewModelScope.launch { saving { projection.setMethod(method) } }
    }

    fun recordCurrent() {
        val data = loaded ?: return
        val next = data.report.nextMonth ?: return
        val entry =
            StoredProjection(
                targetMonth = next.month.toString(),
                method = data.method,
                centralMinor = next.centralMinor,
                lowMinor = next.lowMinor,
                highMinor = next.highMinor,
                savedAt = LocalDate.now(clock).toString(),
            )
        viewModelScope.launch { saving { projection.record(entry) } }
    }

    private suspend fun saving(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: DomainError) {
            eventChannel.send(ProjectionEvent.SaveFailed(error.code))
        }
    }
}
