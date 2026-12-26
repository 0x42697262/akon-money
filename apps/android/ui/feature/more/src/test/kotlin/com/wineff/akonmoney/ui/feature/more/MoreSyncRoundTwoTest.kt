package com.wineff.akonmoney.ui.feature.more

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.more.about.AboutContent
import com.wineff.akonmoney.ui.feature.more.about.AboutVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.assertEquals

private inline fun <reified T> answering(crossinline answer: (String) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        answer(method.name) ?: when (method.name) {
            "toString" -> T::class.java.simpleName
            "hashCode" -> 0
            "equals" -> false
            else -> error("not used: " + method.name)
        }
    } as T

private fun syncWith(status: SyncStatus): SyncRepository {
    val flow = MutableStateFlow(status)
    return answering { name ->
        when (name) {
            "status" -> flow
            "activity" -> flowOf(SyncActivity.Idle)
            else -> null
        }
    }
}

private val EXPENSES: ExpenseRepository =
    answering { name -> if (name == "expenses") flowOf(Page(emptyList<Expense>(), 0, 0, 1)) else null }
private val TAGS: TagRepository = answering { name -> if (name == "tags") flowOf(emptyList<Tag>()) else null }
private val PREFERENCES: PreferencesRepository =
    answering { name -> if (name == "preferences") flowOf(Preferences()) else null }
private val UNDATED: DateRepairRepository =
    answering { name -> if (name == "expensesNeedingDate") flowOf(emptyList<UndatedExpense>()) else null }

private fun signedIn(state: SyncState = SyncState.SignedIn, rotationOwed: Boolean = false) =
    SyncStatus(state, 0, 1, 0, RecoveryKeyNotice.None, "juan", 0, null, rotationOwed)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class MoreSyncRoundTwoTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun summaryFor(status: SyncStatus): SyncSummary? {
        val more = MoreViewModel(EXPENSES, TAGS, PREFERENCES, UNDATED, syncWith(status))
        var summary: SyncSummary? = null
        runTest(dispatcher) {
            backgroundScope.launch { more.state.collect {} }
            summary = more.state.value.sync
        }
        return summary
    }

    @Test
    fun `an owed rotation is the row until keys rotate`() {
        assertEquals(SyncSummary.RotationOwed, summaryFor(signedIn(rotationOwed = true)))
    }

    @Test
    fun `a sign-in that is finishing reads as syncing, not up to date`() {
        assertEquals(SyncSummary.Syncing, summaryFor(signedIn(SyncState.Resuming)))
    }

    @Test
    fun `a build without a sync server keeps the local-only tagline next to the notices`() {
        composeRule.setContent {
            AkonTheme {
                AboutContent(
                    AboutVersion("1.0.0", 1),
                    onBack = {},
                    notices = listOf(ThirdPartyNotice("subtle", "BSD-3-Clause", "text")),
                    syncAvailable = false,
                )
            }
        }
        composeRule.onNodeWithText("A local-only expense tracker. Your data stays on this device.").assertExists()
    }
}
