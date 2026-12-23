package com.wineff.akonmoney.ui.feature.insights.inflation

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.InflationReport
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MonthSpending
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.ChartBar
import com.wineff.akonmoney.ui.feature.insights.FailureSwitch
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeIncomeRepository
import com.wineff.akonmoney.ui.feature.insights.FakePreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private val TODAY = LocalDate.parse("2026-11-14")
private val JAN_2024 = YearMonth.parse("2024-01")
private val MAR_2026 = YearMonth.parse("2026-03")
private val APR_2026 = YearMonth.parse("2026-04")
private val NOV_2025 = YearMonth.parse("2025-11")
private val NOV_2026 = YearMonth.parse("2026-11")
private val JAN_STEP = IncomeStep(JAN_2024, 4_000_000)
private val MAR_STEP = IncomeStep(MAR_2026, 5_200_000)
private val TWO_STEPS = IncomeSteps(listOf(JAN_STEP, MAR_STEP), saved = true)

private fun report(
    extra: Long = 504_000,
    raise: Long = 1_200_000,
    share: Double? = 0.42,
    spendingMultiplier: Double = 1.504,
    incomeMultiplier: Double = 1.3,
    ratio: Double = 0.7,
    tier: InflationTier = InflationTier.Moderate,
) = InflationReport(
    changeMonth = MAR_2026,
    beforeMonths = 2,
    afterMonths = 2,
    beforeAvgMinor = 1_000_000,
    afterAvgMinor = 1_000_000 + extra,
    incomeBeforeMinor = 4_000_000,
    incomeAfterMinor = 4_000_000 + raise,
    spendingMultiplier = spendingMultiplier,
    incomeMultiplier = incomeMultiplier,
    inflationRatio = ratio,
    tier = tier,
    extraSpendingPerMonthMinor = extra,
    raisePerMonthMinor = raise,
    shareOfRaise = share,
    months =
    listOf(
        MonthSpending(YearMonth.parse("2026-01"), 1_000_000),
        MonthSpending(YearMonth.parse("2026-02"), 1_000_000),
        MonthSpending(MAR_2026, 1_504_000),
        MonthSpending(APR_2026, 1_504_000),
    ),
    changeIndex = 2,
)

private fun pesos(expression: String, code: String): Long {
    check(code == "PHP")
    val minor = expression.toBigDecimalOrNull()?.movePointRight(2)
        ?: throw DomainError.Validation(ErrorCode.AmountInvalid, "invalid amount")
    return minor.setScale(0, java.math.RoundingMode.HALF_UP).longValueExact().also {
        if (minor < BigDecimal.ZERO) throw DomainError.Validation(ErrorCode.AmountNotPositive, "not positive")
    }
}

private const val SYNTHETIC_INCOME_FAILURE = "synthetic income failure"

class InflationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val currency = FakeCurrencyRepository().apply { evaluate = ::pesos }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused income write keeps the typed step and reports a save failure`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(IncomeSteps(listOf(JAN_STEP), saved = true))
        val refusing =
            object : IncomeRepository by income {
                override suspend fun setIncomeSteps(steps: List<IncomeStep>): Unit =
                    throw DomainError.Storage(SYNTHETIC_INCOME_FAILURE)
            }
        val viewModel = InflationViewModel(SavedStateHandle(), refusing, FakePreferencesRepository(), currency, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        viewModel.openAddStep()
        viewModel.setStepMonth(MAR_2026)
        viewModel.setStepAmount("52000")

        viewModel.events.test {
            viewModel.saveStep()
            advanceUntilIdle()
            assertEquals(InflationEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        val sheet = assertIs<InflationSheet.Step>(viewModel.state.value.sheet)
        assertEquals("52000", sheet.amount)
    }

    @Test
    fun `a core error shows the error state and retry loads the screen again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : CurrencyRepository by currency {
                override fun mainCurrency(): Flow<Currency> = failure.guard(currency.mainCurrency())
            }
        val viewModel =
            InflationViewModel(SavedStateHandle(), FakeIncomeRepository(), FakePreferencesRepository(), guarded, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun TestScope.started(
        income: FakeIncomeRepository,
        preferences: FakePreferencesRepository = FakePreferencesRepository(),
        handle: SavedStateHandle = SavedStateHandle(),
    ): InflationViewModel {
        val viewModel = InflationViewModel(handle, income, preferences, currency, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun InflationViewModel.reportUi(): InflationReportUi =
        assertIs<InflationBody.Report>(state.value.body).report

    @Test
    fun `the report reads as the share of the raise spent`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(TWO_STEPS, LifestyleInflation.Ready(report()))
        val viewModel = started(income)

        val state = viewModel.state.value
        assertEquals(LoadState.Content, state.load)
        assertEquals("₱", state.currencySymbol)
        assertEquals(listOf(TODAY), income.asOf.distinct())
        val ui = viewModel.reportUi()
        assertEquals(MAR_2026, ui.changeMonth)
        assertEquals(IncomeChange.Raise, ui.change)
        assertEquals(InflationHeadline.ShareOfRaise("42%", "₱5,040", "₱12,000"), ui.headline)
        assertEquals(InflationTier.Moderate, ui.tier)
        assertEquals("0.70", ui.ratio)
        assertEquals("₱10,000" to "₱15,040", ui.beforeAverage to ui.afterAverage)
        assertEquals(2, ui.changeIndex)
        assertEquals(
            listOf(
                ChartBar("2026-01", 1_000_000.0, false, "₱10,000"),
                ChartBar("2026-02", 1_000_000.0, false, "₱10,000"),
                ChartBar("2026-03", 1_504_000.0, true, "₱15,040"),
                ChartBar("2026-04", 1_504_000.0, true, "₱15,040"),
            ),
            ui.bars,
        )
        assertEquals(listOf(IncomeStepUi(MAR_2026, "₱52,000"), IncomeStepUi(JAN_2024, "₱40,000")), state.steps)
        assertNull(state.migration)
    }

    @Test
    fun `more than the whole raise is shown as is`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(TWO_STEPS, LifestyleInflation.Ready(report(extra = 1_500_000, share = 1.25)))
        val viewModel = started(income)
        assertEquals(InflationHeadline.ShareOfRaise("125%", "₱15,000", "₱12,000"), viewModel.reportUi().headline)
    }

    @Test
    fun `spending that fell after a raise says so`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(TWO_STEPS, LifestyleInflation.Ready(report(extra = -600_000, share = -0.5)))
        val viewModel = started(income)
        assertEquals(InflationHeadline.SpendingFell("₱6,000", "₱12,000"), viewModel.reportUi().headline)
    }

    @Test
    fun `a pay cut compares income and spending changes`() = runTest(dispatcher) {
        val cut = report(raise = -500_000, share = null, spendingMultiplier = 1.05, incomeMultiplier = 0.9)
        val viewModel = started(FakeIncomeRepository(TWO_STEPS, LifestyleInflation.Ready(cut)))
        val ui = viewModel.reportUi()
        assertEquals(IncomeChange.PayCut, ui.change)
        assertEquals(InflationHeadline.IncomeDown("10%", SpendingChange(SpendingTrend.Up, "5%")), ui.headline)
    }

    @Test
    fun `unchanged income and flat spending have their own wording`() = runTest(dispatcher) {
        val flat = report(raise = 0, share = null, spendingMultiplier = 0.998, incomeMultiplier = 1.0)
        val viewModel = started(FakeIncomeRepository(TWO_STEPS, LifestyleInflation.Ready(flat)))
        val ui = viewModel.reportUi()
        assertEquals(IncomeChange.Unchanged, ui.change)
        assertEquals(InflationHeadline.IncomeFlat(SpendingChange(SpendingTrend.Flat, "0%")), ui.headline)
    }

    @Test
    fun `waiting states show the empty and not enough data bodies`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(TWO_STEPS, LifestyleInflation.NotEnoughData(MAR_2026, 12, 1, 1))
        val viewModel = started(income)
        assertEquals(InflationBody.NotEnoughData(MAR_2026, 1), viewModel.state.value.body)

        income.result.value = LifestyleInflation.NeedsIncome
        advanceUntilIdle()
        assertEquals(InflationBody.Empty, viewModel.state.value.body)
    }

    @Test
    fun `adding a step evaluates the amount in Rust and saves it in month order`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(IncomeSteps(listOf(JAN_STEP), saved = true))
        val viewModel = started(income)

        viewModel.openAddStep()
        advanceUntilIdle()
        assertEquals(InflationSheet.Step(null, NOV_2026, "", null), viewModel.state.value.sheet)
        viewModel.setStepMonth(MAR_2026)
        viewModel.setStepAmount("52000")
        viewModel.saveStep()
        advanceUntilIdle()

        assertEquals(listOf(JAN_STEP, MAR_STEP), income.saved.last())
        assertNull(viewModel.state.value.sheet)
    }

    @Test
    fun `an amount that does not evaluate above zero keeps the sheet open`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(IncomeSteps(listOf(JAN_STEP), saved = true))
        val viewModel = started(income)

        viewModel.openAddStep()
        viewModel.setStepAmount("abc")
        viewModel.saveStep()
        advanceUntilIdle()
        assertEquals(StepError.InvalidAmount, assertIs<InflationSheet.Step>(viewModel.state.value.sheet).error)

        viewModel.setStepAmount("0")
        viewModel.saveStep()
        advanceUntilIdle()
        assertEquals(StepError.InvalidAmount, assertIs<InflationSheet.Step>(viewModel.state.value.sheet).error)
        assertTrue(income.saved.isEmpty())
    }

    @Test
    fun `editing a step can change its month and amount`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(TWO_STEPS)
        val viewModel = started(income)

        viewModel.openEditStep(MAR_2026)
        advanceUntilIdle()
        assertEquals(InflationSheet.Step(MAR_2026, MAR_2026, "52000", null), viewModel.state.value.sheet)
        viewModel.setStepMonth(APR_2026)
        viewModel.setStepAmount("55000")
        viewModel.saveStep()
        advanceUntilIdle()

        assertEquals(listOf(JAN_STEP, IncomeStep(APR_2026, 5_500_000)), income.saved.last())
    }

    @Test
    fun `deleting a step removes only that month`() = runTest(dispatcher) {
        val income = FakeIncomeRepository(TWO_STEPS)
        val viewModel = started(income)

        viewModel.openEditStep(MAR_2026)
        viewModel.deleteStep()
        advanceUntilIdle()

        assertEquals(listOf(JAN_STEP), income.saved.last())
        assertNull(viewModel.state.value.sheet)
    }

    @Test
    fun `the step sheet survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(FakeIncomeRepository(TWO_STEPS), handle = handle)
        first.openAddStep()
        first.setStepMonth(APR_2026)
        first.setStepAmount("60000")
        first.selectMonths(BarSelection(included = setOf("2026-03")))
        advanceUntilIdle()

        val restored = started(FakeIncomeRepository(TWO_STEPS), handle = handle)
        assertEquals(InflationSheet.Step(null, APR_2026, "60000", null), restored.state.value.sheet)
        assertEquals(setOf("2026-03"), restored.state.value.monthSelection.included)
    }

    @Test
    fun `saved before and now values are offered once as the first two steps`() = runTest(dispatcher) {
        val preferences = FakePreferencesRepository(Preferences(income = Income("40000", "52000")))
        val income = FakeIncomeRepository()
        val viewModel = started(income, preferences)
        assertEquals(MigrationUi("₱40,000", "₱52,000"), viewModel.state.value.migration)

        viewModel.openMigration()
        advanceUntilIdle()
        assertEquals(
            InflationSheet.Migrate("₱40,000", "₱52,000", NOV_2025, NOV_2026, null),
            viewModel.state.value.sheet,
        )
        viewModel.setMigrationBefore(JAN_2024)
        viewModel.setMigrationNow(MAR_2026)
        viewModel.acceptMigration()
        advanceUntilIdle()

        assertEquals(listOf(JAN_STEP, MAR_STEP), income.saved.single())
        assertNull(viewModel.state.value.migration)
        assertNull(viewModel.state.value.sheet)
        assertEquals(Income("40000", "52000"), preferences.preferences().first().income)
    }

    @Test
    fun `the old values need the first month before the second`() = runTest(dispatcher) {
        val preferences = FakePreferencesRepository(Preferences(income = Income("40000", "52000")))
        val income = FakeIncomeRepository()
        val viewModel = started(income, preferences)

        viewModel.openMigration()
        viewModel.setMigrationBefore(MAR_2026)
        viewModel.setMigrationNow(MAR_2026)
        viewModel.acceptMigration()
        advanceUntilIdle()

        assertEquals(StepError.MonthOrder, assertIs<InflationSheet.Migrate>(viewModel.state.value.sheet).error)
        assertTrue(income.saved.isEmpty())
    }

    @Test
    fun `dismissing the offer saves no steps and keeps the old values`() = runTest(dispatcher) {
        val preferences = FakePreferencesRepository(Preferences(income = Income("40000", "52000")))
        val income = FakeIncomeRepository()
        val viewModel = started(income, preferences)

        viewModel.dismissMigration()
        advanceUntilIdle()

        assertEquals(emptyList(), income.saved.single())
        assertNull(viewModel.state.value.migration)
        assertEquals(Income("40000", "52000"), preferences.preferences().first().income)
    }

    @Test
    fun `no offer without usable old values or once steps were saved`() = runTest(dispatcher) {
        val blank =
            started(FakeIncomeRepository(), FakePreferencesRepository(Preferences(income = Income("", "52000"))))
        assertNull(blank.state.value.migration)
        val bad = started(FakeIncomeRepository(), FakePreferencesRepository(Preferences(income = Income("x", "1"))))
        assertNull(bad.state.value.migration)
        val saved =
            started(
                FakeIncomeRepository(IncomeSteps(saved = true)),
                FakePreferencesRepository(Preferences(income = Income("40000", "52000"))),
            )
        assertNull(saved.state.value.migration)
    }
}
