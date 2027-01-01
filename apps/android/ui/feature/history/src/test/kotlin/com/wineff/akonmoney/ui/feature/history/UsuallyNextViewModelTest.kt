package com.wineff.akonmoney.ui.feature.history

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.UsualNext
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val CLOCK = Clock.fixed(Instant.parse("2026-11-14T15:00:00Z"), ZoneOffset.ofHours(8))
private val TODAY = LocalDate.of(2026, 11, 14)
private const val REFUSED = "synthetic refused save"
private const val WITH = "Transfer · Pag-IBIG MP2"
private val USD = Currency("USD", "$", 2, true)

private val TODAYS =
    listOf(
        expense(1, "2026-11-14", 500_000, "Transfer · Pag-IBIG MP2", SAVINGS, time = "09:00:00"),
        expense(2, "2026-11-13", 18_900, "Jollibee lunch", FOOD, time = "12:20:00"),
    )

private fun usual(member: String, note: String, minor: Long, currency: Currency = PHP, vararg tagIds: Long) = UsualNext(
    member = member,
    note = note,
    amountMinor = minor,
    currency = currency,
    tagIds = tagIds.toList(),
    count = 9,
    withNote = WITH,
)

private val FEE = usual("0000000000000001", "Fee · Pag-IBIG MP2", 1_500, PHP, FOOD.id, COFFEE.id)
private val INSTAPAY = usual("0000000000000002", "Fee · InstaPay", 1_000, PHP, TRANSPORT.id)

private class SettableClock(var now: Instant, private val offset: ZoneOffset) : Clock() {
    override fun getZone(): ZoneId = offset

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

class UsuallyNextViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val expenses = FakeExpenseRepository(TODAYS)
    private val currency = FakeCurrencyRepository()
    private val predictions = FakeUsuallyNextRepository(listOf(FEE, INSTAPAY))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(): HistoryViewModel {
        val viewModel =
            HistoryViewModel(
                SavedStateHandle(),
                expenses,
                FakeTagRepository(),
                currency,
                FakePreferencesRepository(),
                CLOCK,
                predictions,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun php(minor: Long): String = formatMoney(minor, PHP.format(), FractionMode.Auto)

    @Test
    fun `predictions show with their note, usual tags and amount`() = runTest(dispatcher) {
        val viewModel = started()

        assertEquals(
            listOf(
                UsualNextRow("0000000000000001", "Fee · Pag-IBIG MP2", listOf(FOOD, COFFEE), php(1_500), WITH, 9),
                UsualNextRow("0000000000000002", "Fee · InstaPay", listOf(TRANSPORT), php(1_000), WITH, 9),
            ),
            viewModel.state.value.usuallyNext,
        )
    }

    @Test
    fun `no predictions show while a filter, a search, a grouping or a selection is active`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(2, viewModel.state.value.usuallyNext.size)

        viewModel.setSearch("fee")
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext)
        viewModel.setSearch(null)
        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext)
        viewModel.resetFilters()
        viewModel.setSort(ExpenseSort.HighestAmount)
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext)
        viewModel.resetFilters()
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.usuallyNext.size)
        viewModel.setGroup(HistoryGroup.Week)
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext, "grouped by week")
        viewModel.setGroup(HistoryGroup.None)
        viewModel.drillInto(TimelineGroup.Day, TODAY, TODAY)
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext, "drilled into today")
        viewModel.drillBack()
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.usuallyNext.size)
        viewModel.toggleSelection(viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().first().item)
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext)
    }

    @Test
    fun `a second plus while the rate is fetched never saves twice`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        currency.gate = gate
        currency.resolution = RateResolution.Resolved(ExchangeRate("56.1", RateOrigin.Ecb, TODAY))
        predictions.found.value = listOf(usual("0000000000000003", "Spotify", 1_299, USD, COFFEE.id))
        val viewModel = started()

        viewModel.addUsual("0000000000000003")
        runCurrent()
        assertEquals(emptyList(), viewModel.state.value.usuallyNext, "the row leaves with the first tap")
        viewModel.addUsual("0000000000000003")
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, expenses.created.size)
    }

    @Test
    fun `History asks for the new day's predictions when it resumes after midnight`() = runTest(dispatcher) {
        val clock = SettableClock(Instant.parse("2026-11-14T15:00:00Z"), ZoneOffset.ofHours(8))
        val viewModel =
            HistoryViewModel(
                SavedStateHandle(),
                expenses,
                FakeTagRepository(),
                currency,
                FakePreferencesRepository(),
                clock,
                predictions,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        clock.now = Instant.parse("2026-11-15T01:00:00Z")
        viewModel.refreshDay()
        advanceUntilIdle()
        viewModel.dismissUsual(FEE.member)
        advanceUntilIdle()

        val tomorrow = TODAY.plusDays(1)
        assertEquals(listOf(TODAY, tomorrow), predictions.days)
        assertEquals(tomorrow, viewModel.state.value.usuallyNextDay)
        assertEquals(listOf(FEE to tomorrow), predictions.dismissed)
    }

    @Test
    fun `plus saves it now through the normal create path and the row goes at once`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.addUsual(INSTAPAY.member)
        advanceUntilIdle()

        val draft = expenses.created.single()
        assertEquals(DraftAmount.Minor(1_000), draft.amount)
        assertEquals("Fee · InstaPay", draft.notes)
        assertEquals(listOf(TRANSPORT.id), draft.tagIds)
        assertEquals("PHP", draft.currencyCode)
        assertEquals(null, draft.rate)
        assertEquals(OffsetDateTime.parse("2026-11-14T23:00:00+08:00"), draft.spentAt)
        assertEquals(listOf("0000000000000001"), viewModel.state.value.usuallyNext.map { it.member })
    }

    @Test
    fun `plus in another currency takes today's rate, or opens Add expense when it needs one typed`() =
        runTest(dispatcher) {
            val rate = ExchangeRate("56.1", RateOrigin.Ecb, TODAY)
            currency.resolution = RateResolution.Resolved(rate)
            predictions.found.value = listOf(usual("0000000000000003", "Spotify", 1_299, USD, COFFEE.id))
            val viewModel = started()

            viewModel.addUsual("0000000000000003")
            advanceUntilIdle()
            assertEquals(rate, expenses.created.single().rate)
            assertEquals(listOf("USD" to TODAY), currency.asked)

            currency.resolution = RateResolution.NeedsManualRate(null)
            predictions.found.value = listOf(usual("0000000000000004", "Spotify", 1_299, USD, COFFEE.id))
            advanceUntilIdle()
            viewModel.events.test {
                viewModel.addUsual("0000000000000004")
                advanceUntilIdle()
                assertEquals(
                    HistoryEvent.OpenAdd(ExpenseSeed("12.99", "USD", TODAY, null, listOf(COFFEE.id), "Spotify")),
                    awaitItem(),
                )
            }
            assertEquals(1, expenses.created.size)
            assertEquals(
                listOf("0000000000000004"),
                viewModel.state.value.usuallyNext.map {
                    it.member
                },
                "it comes back",
            )
        }

    @Test
    fun `a failed save brings the row back and says why`() = runTest(dispatcher) {
        expenses.refuseCreate = DomainError.Storage(REFUSED)
        val viewModel = started()

        viewModel.events.test {
            viewModel.addUsual(INSTAPAY.member)
            advanceUntilIdle()
            assertEquals(HistoryEvent.Error(ErrorCode.StorageFailed), awaitItem())
        }

        assertEquals(listOf(FEE.member, INSTAPAY.member), viewModel.state.value.usuallyNext.map { it.member })
    }

    @Test
    fun `the cross dismisses it for today and the row goes at once`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.dismissUsual(FEE.member)
        advanceUntilIdle()

        assertEquals(listOf(FEE to TODAY), predictions.dismissed)
        assertEquals(listOf("0000000000000002"), viewModel.state.value.usuallyNext.map { it.member })
    }

    @Test
    fun `tapping a prediction opens Add expense prefilled`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.events.test {
            viewModel.openUsual(FEE.member)
            advanceUntilIdle()
            assertEquals(
                HistoryEvent.OpenAdd(
                    ExpenseSeed("15", "PHP", TODAY, null, listOf(FOOD.id, COFFEE.id), "Fee · Pag-IBIG MP2"),
                ),
                awaitItem(),
            )
        }
    }

    @Test
    fun `a failing prediction shows none and keeps the list`() = runTest(dispatcher) {
        predictions.failing = true
        val viewModel = started()

        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(emptyList(), viewModel.state.value.usuallyNext)
        assertTrue(viewModel.state.value.entries.isNotEmpty())
    }
}
