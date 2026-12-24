package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeImpulseRepository
import com.wineff.akonmoney.ui.feature.insights.FakePreferencesRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
import com.wineff.akonmoney.ui.feature.insights.ImpulseCall
import com.wineff.akonmoney.ui.feature.insights.compare.COFFEE
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import com.wineff.akonmoney.ui.feature.insights.compare.SNACKS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private val USD = Currency("USD", "$", 2, onlineRates = true)
private const val CENTS = 100L
private const val SYNTHETIC_REFUSAL = "synthetic refusal"
private const val GONE_TAG_ID = 999L

class ImpulseViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val impulse = FakeImpulseRepository(reportOf = { SAMPLE_IMPULSE })
    private val tags = FakeTagRepository(IMPULSE_TAGS)
    private val preferences = FakePreferencesRepository(Preferences(categories = listOf("Food", "Leisure")))
    private val currency =
        FakeCurrencyRepository().apply {
            evaluate = { text, _ ->
                text.trim().toLongOrNull()?.let { it * CENTS }
                    ?: throw DomainError.Validation(ErrorCode.AmountInvalid, SYNTHETIC_REFUSAL)
            }
        }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        handle: SavedStateHandle = SavedStateHandle(),
        adjust: Boolean = false,
        prefs: PreferencesRepository = preferences,
    ): ImpulseViewModel {
        val viewModel = ImpulseViewModel(handle, adjust, impulse, tags, prefs, currency, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `it loads all time with the default names and maps the headline`() = runTest(dispatcher) {
        val viewModel = ImpulseViewModel(SavedStateHandle(), false, impulse, tags, preferences, currency, CLOCK)
        assertEquals(LoadState.Loading, viewModel.state.value.load)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        val state = viewModel.state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(InsightsPeriod(InsightsRange.All), state.period)
        assertEquals(ImpulseCall(DateRange(), ImpulseOptions(null, null)), impulse.calls.single())
        assertNull(state.empty)
        val headline = assertNotNull(state.headline)
        assertEquals(YearMonth.of(2026, 11), headline.month)
        assertTrue(headline.soFar)
        assertEquals("41%", headline.rate)
        assertEquals("₱1,902.60", headline.total)
        assertEquals(20 to 49, headline.count to headline.purchases)
        assertEquals("₱95.13", headline.average)
        assertEquals(ImpulseTrend.Up to 2, headline.trend to headline.points)
        assertEquals("39%", headline.previousRate)
        assertEquals(listOf("Coffee", "Snacks"), headline.mostly)
        assertEquals("₱150", headline.threshold)
        assertFalse(headline.custom)
        assertEquals(DEFAULT_TAG_IDS.size, headline.tagCount)
    }

    @Test
    fun `top tags, the last twelve months, weekdays and the heatmap are mapped for the cards`() = runTest(dispatcher) {
        val state = started().state.value

        assertEquals(listOf(COFFEE, SNACKS, EATING_OUT), state.topTags.map { it.tag })
        assertEquals(1f, state.topTags.first().fraction)
        assertEquals(0, state.moreTags)
        assertEquals(12, state.months.size)
        assertTrue(state.monthsCapped)
        assertEquals(YearMonth.of(2025, 12), state.months.first().month)
        assertEquals(listOf(YearMonth.of(2026, 11)), state.months.filter { it.current }.map { it.month })
        assertEquals(1f, state.months.maxOf { it.fraction })
        assertEquals(DayOfWeek.entries, state.weekdays.map { it.day })
        assertEquals(1f, state.weekdays.single { it.day == DayOfWeek.WEDNESDAY }.fraction)
        assertEquals(28, state.heat.size)
        assertEquals(0, state.heat.first().level)
        assertEquals(ImpulseConstants.HEAT_STEPS, state.heat.maxOf { it.level })
        assertEquals(1, state.heat.filter { it.count > 0 }.minOf { it.level })
        assertEquals(listOf(0 to 6, 6 to 12, 12 to 18, 18 to 24), state.dayParts.map { it.startHour to it.endHour })
        assertEquals(3, state.untimed)
    }

    @Test
    fun `no spending ever and none in the period are two empty states`() = runTest(dispatcher) {
        impulse.reportOf = { EMPTY_IMPULSE }
        assertEquals(ImpulseEmpty.NoHistory, started().state.value.empty)
        impulse.reportOf = { NO_PERIOD_IMPULSE }
        impulse.changes.value += 1
        val viewModel = started()
        assertEquals(ImpulseEmpty.NoSpending, viewModel.state.value.empty)
        assertNull(viewModel.state.value.headline)
    }

    @Test
    fun `a failed load shows the error and retry loads again`() = runTest(dispatcher) {
        impulse.failure.failing = true
        val viewModel = started()
        assertEquals(LoadState.Error, viewModel.state.value.load)
        viewModel.openAdjust()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)

        impulse.failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `adjust stays shut while a reload fails, even with an earlier report`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        impulse.failure.failing = true
        viewModel.setRange(InsightsRange.ThreeMonths)
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        viewModel.openAdjust()
        impulse.failure.failing = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `the trend names the whole previous month only when the period cuts that month's bar`() = runTest(dispatcher) {
        val viewModel = started()
        assertFalse(assertNotNull(viewModel.state.value.headline).previousWhole)

        viewModel.setCustomRange(LocalDate.parse("2026-10-15"), LocalDate.parse("2026-11-14"))
        advanceUntilIdle()
        assertTrue(assertNotNull(viewModel.state.value.headline).previousWhole)

        viewModel.setCustomRange(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-11-14"))
        advanceUntilIdle()
        assertFalse(assertNotNull(viewModel.state.value.headline).previousWhole)

        impulse.reportOf = { SAMPLE_IMPULSE.copy(months = IMPULSE_MONTHS.takeLast(1)) }
        viewModel.setCustomRange(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-11-14"))
        advanceUntilIdle()
        assertFalse(assertNotNull(viewModel.state.value.headline).previousWhole)
    }

    @Test
    fun `a period change asks for its range and clears the selected month and cell`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.selectMonth(YearMonth.of(2026, 10))
        viewModel.selectCell(DayOfWeek.SATURDAY, ImpulseDayPart.Evening)
        advanceUntilIdle()
        assertEquals(YearMonth.of(2026, 10), viewModel.state.value.selectedMonth?.month)
        assertEquals(5, viewModel.state.value.selectedCell?.count)

        viewModel.setRange(InsightsRange.ThisMonth)
        advanceUntilIdle()

        val range = DateRange(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"))
        assertEquals(range, impulse.calls.last().range)
        assertNull(viewModel.state.value.selectedMonth)
        assertNull(viewModel.state.value.selectedCell)

        viewModel.setRange(InsightsRange.Custom)
        advanceUntilIdle()
        assertEquals(ImpulseDialog.CustomRange, viewModel.state.value.dialog)
        viewModel.setCustomRange(LocalDate.parse("2026-09-30"), LocalDate.parse("2026-08-01"))
        advanceUntilIdle()
        assertEquals(
            DateRange(LocalDate.parse("2026-08-01"), LocalDate.parse("2026-09-30")),
            impulse.calls.last().range,
        )
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `tapping a month or cell again clears it and the selection survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.selectMonth(YearMonth.of(2026, 9))
        viewModel.selectCell(DayOfWeek.WEDNESDAY, ImpulseDayPart.Morning)
        advanceUntilIdle()

        val restored = started(handle.afterProcessDeath()).state.value
        assertEquals(YearMonth.of(2026, 9), restored.selectedMonth?.month)
        assertEquals(25, restored.selectedCell?.count)

        viewModel.selectMonth(YearMonth.of(2026, 9))
        viewModel.selectCell(DayOfWeek.WEDNESDAY, ImpulseDayPart.Morning)
        advanceUntilIdle()
        assertNull(viewModel.state.value.selectedMonth)
        assertNull(viewModel.state.value.selectedCell)
    }

    @Test
    fun `adjust starts from the tags the report used and saves them by id even when they are the defaults`() =
        runTest(dispatcher) {
            val viewModel = started()
            viewModel.openAdjust()
            advanceUntilIdle()
            assertEquals(ImpulseDialog.Adjust, viewModel.state.value.dialog)
            val adjust = assertNotNull(viewModel.state.value.adjust)
            assertFalse(adjust.custom)
            assertEquals("150", adjust.shown)
            assertEquals("₱150", adjust.auto)
            assertEquals(listOf(COFFEE, SNACKS, EATING_OUT, FUN), adjust.tags)
            assertEquals(
                listOf("35%", "₱50", "₱50", "₱1,000"),
                listOf(adjust.percentile, adjust.step, adjust.floor, adjust.cap),
            )
            assertTrue(adjust.canSave)
            assertEquals(20, adjust.count)
            assertEquals(YearMonth.of(2026, 11), adjust.month)

            viewModel.saveAdjust()
            advanceUntilIdle()

            assertEquals(ImpulseSettings(tagIds = DEFAULT_TAG_IDS.sorted()), preferences.prefs.value.impulse)
            assertNull(viewModel.state.value.dialog)
            assertEquals(ImpulseOptions(null, DEFAULT_TAG_IDS.sorted()), impulse.calls.last().options)
        }

    @Test
    fun `a custom amount is validated and saved in the main currency`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.setCustom(true)
        advanceUntilIdle()
        assertEquals("150", assertNotNull(viewModel.state.value.adjust).text)

        viewModel.setAmount("abc")
        advanceUntilIdle()
        var adjust = assertNotNull(viewModel.state.value.adjust)
        assertTrue(adjust.invalid)
        assertEquals(ErrorCode.AmountInvalid, adjust.error)
        assertFalse(adjust.canSave)
        assertNull(adjust.count)

        viewModel.setAmount("0")
        advanceUntilIdle()
        adjust = assertNotNull(viewModel.state.value.adjust)
        assertEquals(ErrorCode.AmountNotPositive, adjust.error)
        viewModel.saveAdjust()
        advanceUntilIdle()
        assertEquals(ImpulseSettings.DEFAULT, preferences.prefs.value.impulse)

        viewModel.setAmount("200")
        advanceUntilIdle()
        adjust = assertNotNull(viewModel.state.value.adjust)
        assertTrue(adjust.canSave)
        assertEquals(ImpulseOptions(20_000L, DEFAULT_TAG_IDS.sorted()), impulse.calls.last().options)
        viewModel.saveAdjust()
        advanceUntilIdle()

        assertEquals(ImpulseSettings(20_000L, "PHP", DEFAULT_TAG_IDS.sorted()), preferences.prefs.value.impulse)
    }

    @Test
    fun `no chosen tag blocks Done with its message`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        advanceUntilIdle()
        DEFAULT_TAG_IDS.forEach(viewModel::removeTag)
        advanceUntilIdle()

        val adjust = assertNotNull(viewModel.state.value.adjust)
        assertTrue(adjust.noTags)
        assertFalse(adjust.canSave)
        assertNull(adjust.count)
        viewModel.saveAdjust()
        advanceUntilIdle()
        assertEquals(ImpulseSettings.DEFAULT, preferences.prefs.value.impulse)
        assertEquals(ImpulseDialog.Adjust, viewModel.state.value.dialog)
    }

    @Test
    fun `reset goes back to auto and the default tags and saves nothing until Done`() = runTest(dispatcher) {
        val saved = ImpulseSettings(20_000L, "PHP", listOf(GROCERY.id))
        preferences.prefs.value = preferences.prefs.value.copy(impulse = saved)
        impulse.reportOf = { call ->
            SAMPLE_IMPULSE.copy(
                thresholdMinor = call.options.thresholdMinor ?: SAMPLE_IMPULSE.autoThresholdMinor,
                tagIds = call.options.tagIds ?: DEFAULT_TAG_IDS,
                usesDefaultTags = call.options.tagIds == null,
            )
        }
        val viewModel = started()
        assertEquals(ImpulseOptions(20_000L, listOf(GROCERY.id)), impulse.calls.last().options)
        viewModel.openAdjust()
        advanceUntilIdle()
        var adjust = assertNotNull(viewModel.state.value.adjust)
        assertTrue(adjust.custom)
        assertEquals(listOf(GROCERY), adjust.tags)

        viewModel.resetAdjust()
        advanceUntilIdle()
        adjust = assertNotNull(viewModel.state.value.adjust)
        assertFalse(adjust.custom)
        assertEquals(listOf(COFFEE, SNACKS, EATING_OUT, FUN), adjust.tags)
        assertEquals(saved, preferences.prefs.value.impulse)

        viewModel.saveAdjust()
        advanceUntilIdle()
        assertEquals(ImpulseSettings(tagIds = DEFAULT_TAG_IDS.sorted()), preferences.prefs.value.impulse)
    }

    @Test
    fun `only live tags reach the report and a custom amount in another currency reads as auto`() =
        runTest(dispatcher) {
            preferences.prefs.value =
                preferences.prefs.value.copy(impulse = ImpulseSettings(20_000L, "USD", listOf(FUN.id, GONE_TAG_ID)))
            val viewModel = started()

            assertEquals(ImpulseOptions(null, listOf(FUN.id)), impulse.calls.last().options)
            assertFalse(assertNotNull(viewModel.state.value.headline).custom)

            currency.main.value = USD
            advanceUntilIdle()
            assertEquals(ImpulseOptions(20_000L, listOf(FUN.id)), impulse.calls.last().options)
        }

    @Test
    fun `the picker chooses tags from the shared groups without transfers`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.openPicker()
        advanceUntilIdle()
        assertEquals(ImpulseDialog.Picker, viewModel.state.value.dialog)
        assertFalse(viewModel.state.value.groups.flatMap { it.tags }.any { it.isTransfer })

        viewModel.pickerToggle(COFFEE.id)
        viewModel.pickerToggle(GROCERY.id)
        viewModel.confirmPicker()
        advanceUntilIdle()

        assertEquals(ImpulseDialog.Adjust, viewModel.state.value.dialog)
        assertEquals(listOf(SNACKS, EATING_OUT, FUN, GROCERY), assertNotNull(viewModel.state.value.adjust).tags)
        viewModel.dismissDialog()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
        assertEquals(ImpulseSettings.DEFAULT, preferences.prefs.value.impulse)
    }

    @Test
    fun `back closes the picker first and then the adjust sheet`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAdjust()
        viewModel.openPicker()
        advanceUntilIdle()
        viewModel.dismissDialog()
        advanceUntilIdle()
        assertEquals(ImpulseDialog.Adjust, viewModel.state.value.dialog)
        viewModel.dismissDialog()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `the deep link opens adjust once, not again after a restore`() = runTest(dispatcher) {
        val first = SavedStateHandle()
        assertEquals(ImpulseDialog.Adjust, started(first, adjust = true).state.value.dialog)
        val second = first.afterProcessDeath()
        val stillOpen = started(second, adjust = true)
        assertEquals(ImpulseDialog.Adjust, stillOpen.state.value.dialog)

        stillOpen.dismissDialog()
        advanceUntilIdle()
        val restored = started(second.afterProcessDeath(), adjust = true)

        assertNull(restored.state.value.dialog)
        assertNull(started(adjust = false).state.value.dialog)
    }

    @Test
    fun `a process death before the first load still opens the deep link's adjust sheet once`() = runTest(dispatcher) {
        impulse.silent = true
        val first = SavedStateHandle()
        assertNull(started(first, adjust = true).state.value.dialog)

        impulse.silent = false
        val restored = started(first.afterProcessDeath(), adjust = true)

        assertEquals(ImpulseDialog.Adjust, restored.state.value.dialog)
    }

    @Test
    fun `the adjust draft and the open picker survive process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.setRange(InsightsRange.TwelveMonths)
        viewModel.openAdjust()
        viewModel.setCustom(true)
        viewModel.setAmount("120")
        viewModel.openPicker()
        viewModel.pickerToggle(GROCERY.id)
        advanceUntilIdle()

        val restored = started(handle.afterProcessDeath()).state.value

        assertEquals(InsightsPeriod(InsightsRange.TwelveMonths), restored.period)
        assertEquals(ImpulseDialog.Picker, restored.dialog)
        assertTrue(GROCERY.id in assertNotNull(restored.picker).selected)
        val adjust = assertNotNull(restored.adjust)
        assertTrue(adjust.custom)
        assertEquals("120", adjust.text)
    }

    @Test
    fun `a refused save keeps the sheet open and reports its code`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setImpulseSettings(settings: ImpulseSettings): Unit =
                    throw DomainError.Storage(SYNTHETIC_REFUSAL)
            }
        val viewModel = started(prefs = refusing)
        viewModel.openAdjust()
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.saveAdjust()
            advanceUntilIdle()
            assertEquals(ImpulseEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(ImpulseDialog.Adjust, viewModel.state.value.dialog)
    }
}
