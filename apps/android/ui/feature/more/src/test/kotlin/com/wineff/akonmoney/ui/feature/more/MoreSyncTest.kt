package com.wineff.akonmoney.ui.feature.more

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.UndatedExpense
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun state(state: SyncState, unpushed: Long = 0, stoppedBy: ErrorCode? = null) =
    SyncStatus(state, unpushed, 1, 0, RecoveryKeyNotice.None, "juan", 0, stoppedBy)

private class StatusOnly(initial: SyncStatus, private val failing: Boolean = false) {
    val status = MutableStateFlow(initial)
    val activity = MutableStateFlow<SyncActivity>(SyncActivity.Idle)
    val repository: SyncRepository =
        proxy { name ->
            when (name) {
                "status" -> if (failing) flow<SyncStatus> { throw DomainError.Storage("synthetic") } else status
                "activity" -> activity
                else -> null
            }
        }
}

private inline fun <reified T> proxy(crossinline answer: (String) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        answer(method.name) ?: when (method.name) {
            "toString" -> T::class.java.simpleName
            "hashCode" -> 0
            "equals" -> false
            else -> error("not used: " + method.name)
        }
    } as T

private val NoExpenses: ExpenseRepository =
    proxy { name -> if (name == "expenses") flowOf(Page(emptyList<Expense>(), 0, 0, 1)) else null }

private val NoTags: TagRepository = proxy { name -> if (name == "tags") flowOf(emptyList<Tag>()) else null }

private val NoPreferences: PreferencesRepository =
    proxy { name -> if (name == "preferences") flowOf(Preferences()) else null }

private val NoUndated: DateRepairRepository =
    proxy { name -> if (name == "expensesNeedingDate") flowOf(emptyList<UndatedExpense>()) else null }

class MoreSyncTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(sync: SyncRepository?) = MoreViewModel(NoExpenses, NoTags, NoPreferences, NoUndated, sync)

    @Test
    fun `the sync row follows the account state and what is waiting`() = runTest(dispatcher) {
        val sync = StatusOnly(state(SyncState.NotConfigured))
        val more = viewModel(sync.repository)
        backgroundScope.launch { more.state.collect {} }
        val seen =
            listOf(
                state(SyncState.NotConfigured) to SyncSummary.Unavailable,
                state(SyncState.SignedOut) to SyncSummary.Off,
                state(SyncState.SignedIn) to SyncSummary.UpToDate,
                state(SyncState.SignedIn, unpushed = 3) to SyncSummary.Waiting(3),
                state(SyncState.SignedIn, stoppedBy = ErrorCode.SyncDeviceRevoked) to SyncSummary.Paused,
                state(SyncState.IdentityUnknown) to SyncSummary.Paused,
            ).map { (status, _) ->
                sync.status.value = status
                more.state.value.sync
            }
        assertEquals(
            listOf(
                SyncSummary.Unavailable,
                SyncSummary.Off,
                SyncSummary.UpToDate,
                SyncSummary.Waiting(3),
                SyncSummary.Paused,
                SyncSummary.Paused,
            ),
            seen,
        )
        sync.status.value = state(SyncState.SignedIn)
        sync.activity.value = SyncActivity.Running
        assertEquals(SyncSummary.Syncing, more.state.value.sync)
        sync.activity.value = SyncActivity.Failed(ErrorCode.SyncNetworkFailed)
        assertEquals(SyncSummary.Failed, more.state.value.sync)
    }

    @Test
    fun `a sync status that cannot load leaves the menu working and the row out`() = runTest(dispatcher) {
        val more = viewModel(StatusOnly(state(SyncState.SignedIn), failing = true).repository)
        backgroundScope.launch { more.state.collect {} }
        assertEquals(LoadState.Content, more.state.value.load)
        assertNull(more.state.value.sync)
    }

    @Test
    fun `without a sync repository there is no sync row`() = runTest(dispatcher) {
        val more = viewModel(null)
        backgroundScope.launch { more.state.collect {} }
        assertNull(more.state.value.sync)
    }
}
