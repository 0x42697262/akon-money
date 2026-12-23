package com.wineff.akonmoney.ui.feature.more.needsdate

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.UndatedExpense
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

@Immutable
data class UndatedRow(val id: Long, val amount: String, val tags: List<String>, val note: String, val savedAs: String)

sealed interface NeedsDateDialog {
    data class PickDate(val expenseId: Long) : NeedsDateDialog
}

sealed interface NeedsDateEvent {
    data object Saved : NeedsDateEvent

    data class SaveFailed(val code: ErrorCode) : NeedsDateEvent
}

@Immutable
data class NeedsDateState(
    val load: LoadState = LoadState.Loading,
    val rows: List<UndatedRow> = emptyList(),
    val dialog: NeedsDateDialog? = null,
    val saving: Boolean = false,
)

class NeedsDateViewModel(private val savedState: SavedStateHandle, private val dateRepair: DateRepairRepository) :
    ViewModel() {
    private val picked: StateFlow<Long?> = savedState.getStateFlow(NeedsDateConstants.PICKED_KEY, null)
    private val saving = MutableStateFlow(false)
    private val eventChannel = Channel<NeedsDateEvent>(Channel.BUFFERED)
    private val loadRetry = LoadRetry()

    val events: Flow<NeedsDateEvent> = eventChannel.receiveAsFlow()

    private val rows: Flow<Pair<LoadState, List<UndatedRow>>> =
        dateRepair
            .expensesNeedingDate()
            .map { expenses -> loadOf(expenses) to expenses.map { it.toRow() } }
            .recoverLoad(loadRetry) { LoadState.Error to emptyList() }

    val state: StateFlow<NeedsDateState> =
        combine(rows, picked, saving) { (load, list), pickedId, isSaving ->
            NeedsDateState(
                load = load,
                rows = list,
                dialog = pickedId?.takeIf { id -> list.any { it.id == id } }?.let { NeedsDateDialog.PickDate(it) },
                saving = isSaving,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(NeedsDateConstants.STOP_TIMEOUT_MILLIS),
            NeedsDateState(),
        )

    fun retry() = loadRetry.retry()

    fun pickDate(expenseId: Long) {
        savedState[NeedsDateConstants.PICKED_KEY] = expenseId
    }

    fun dismiss() {
        savedState[NeedsDateConstants.PICKED_KEY] = null
    }

    fun setDate(date: LocalDate) {
        val expenseId = picked.value ?: return
        if (saving.value) return
        saving.value = true
        dismiss()
        viewModelScope.launch {
            try {
                dateRepair.setDate(expenseId, date)
                eventChannel.send(NeedsDateEvent.Saved)
            } catch (error: DomainError) {
                eventChannel.send(NeedsDateEvent.SaveFailed(error.code))
            } finally {
                saving.value = false
            }
        }
    }

    private fun loadOf(expenses: List<UndatedExpense>): LoadState =
        if (expenses.isEmpty()) LoadState.Empty else LoadState.Content
}

private fun UndatedExpense.toRow(): UndatedRow =
    UndatedRow(id = id, amount = amountDisplay, tags = tags.map { it.name }, note = notes.trim(), savedAs = savedAs)

object NeedsDateConstants {
    const val PICKED_KEY = "needs_date_picked"
    const val STOP_TIMEOUT_MILLIS = 5_000L
}
