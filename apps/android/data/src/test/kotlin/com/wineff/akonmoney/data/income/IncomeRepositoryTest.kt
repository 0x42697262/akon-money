package com.wineff.akonmoney.data.income

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.InflationReport
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MonthSpending
import com.wineff.akonmoney.ffi.IncomeStepInput
import com.wineff.akonmoney.ffi.InflationTierOut
import com.wineff.akonmoney.ffi.LifestyleInflationOut
import com.wineff.akonmoney.ffi.MonthSpendingOut
import com.wineff.akonmoney.ffi.StepsInflationOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

private val JAN_2024 = YearMonth.parse("2024-01")
private val MAR_2026 = YearMonth.parse("2026-03")
private const val MANILA_ZONE_ID = "Asia/Manila"
private const val OLD_INCOME = """{"before":"40000","now":"52000"}"""

private class InflationStore(val result: LifestyleInflationOut) : FakeStore() {
    val calls = mutableListOf<Triple<List<IncomeStepInput>, String, String>>()

    override fun lifestyleInflationSteps(
        steps: List<IncomeStepInput>,
        asOf: String,
        zoneId: String,
    ): LifestyleInflationOut {
        calls += Triple(steps, asOf, zoneId)
        return result
    }
}

class IncomeRepositoryTest {
    @Test
    fun `the steps key follows the A-11 naming`() {
        assertEquals("akon-money:income-steps:v1", PreferenceKeys.INCOME_STEPS)
    }

    @Test
    fun `steps encode as a month-sorted JSON array and decode back`() {
        val steps = listOf(IncomeStep(MAR_2026, 5_200_000), IncomeStep(JAN_2024, 4_000_000))
        val encoded = IncomeStepsCodec.encode(steps)
        assertEquals(
            """[{"from":"2024-01","amountMinor":4000000},{"from":"2026-03","amountMinor":5200000}]""",
            encoded,
        )
        assertEquals(IncomeSteps(steps.sortedBy { it.from }, saved = true), IncomeStepsCodec.decode(encoded))
    }

    @Test
    fun `one step per month survives, the later one wins`() {
        val encoded =
            IncomeStepsCodec.encode(listOf(IncomeStep(MAR_2026, 1), IncomeStep(JAN_2024, 2), IncomeStep(MAR_2026, 3)))
        assertEquals(listOf(IncomeStep(JAN_2024, 2), IncomeStep(MAR_2026, 3)), IncomeStepsCodec.decode(encoded).steps)
    }

    @Test
    fun `a missing key is unsaved and bad JSON reads as no steps`() {
        assertEquals(IncomeSteps(), IncomeStepsCodec.decode(null))
        assertEquals(IncomeSteps(saved = true), IncomeStepsCodec.decode("not json"))
        assertEquals(IncomeSteps(saved = true), IncomeStepsCodec.decode("""{"from":"2024-01"}"""))
        assertEquals(
            listOf(IncomeStep(MAR_2026, 5)),
            IncomeStepsCodec.decode(
                """[{"from":"2024-13","amountMinor":1},{"from":"2025-01","amountMinor":"7"},""" +
                    """{"from":"2025-02","amountMinor":0},{"from":"2026-03","amountMinor":5}]""",
            ).steps,
        )
    }

    @Test
    fun `saving steps leaves the old income key untouched`() = runTest {
        val store = FakeStore()
        store.appState[PreferenceKeys.INCOME] = OLD_INCOME
        val repository = IncomeRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        repository.setIncomeSteps(listOf(IncomeStep(MAR_2026, 5_200_000)))
        repository.setIncomeSteps(emptyList())

        assertEquals(OLD_INCOME, store.appState[PreferenceKeys.INCOME])
        assertEquals("[]", store.appState[PreferenceKeys.INCOME_STEPS])
        assertEquals(IncomeSteps(saved = true), repository.incomeSteps().first())
    }

    @Test
    fun `the report runs over the saved steps and maps every field`() = runTest {
        val out =
            StepsInflationOut(
                changeMonth = "2026-03",
                beforeMonths = 12,
                afterMonths = 2,
                beforeAvgMinor = 1_000_000,
                afterAvgMinor = 1_504_000,
                incomeBeforeMinor = 4_000_000,
                incomeAfterMinor = 5_200_000,
                spendingMultiplier = 1.504,
                incomeMultiplier = 1.3,
                inflationRatio = 1.504 / 1.3,
                tier = InflationTierOut.HIGH_CREEP,
                extraSpendingPerMonthMinor = 504_000,
                raisePerMonthMinor = 1_200_000,
                shareOfRaise = 0.42,
                months = listOf(MonthSpendingOut("2026-02", 1_000_000), MonthSpendingOut("2026-03", 1_504_000)),
                changeIndex = 1,
            )
        val store = InflationStore(LifestyleInflationOut.Ready(out))
        store.appState[PreferenceKeys.INCOME_STEPS] = """[{"from":"2024-01","amountMinor":4000000}]"""
        val repository = IncomeRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val result = repository.lifestyleInflation(LocalDate.parse("2026-05-02")).first()

        assertEquals(
            Triple(listOf(IncomeStepInput("2024-01", 4_000_000)), "2026-05-02", MANILA_ZONE_ID),
            store.calls.single(),
        )
        val expected =
            InflationReport(
                changeMonth = MAR_2026,
                beforeMonths = 12,
                afterMonths = 2,
                beforeAvgMinor = 1_000_000,
                afterAvgMinor = 1_504_000,
                incomeBeforeMinor = 4_000_000,
                incomeAfterMinor = 5_200_000,
                spendingMultiplier = 1.504,
                incomeMultiplier = 1.3,
                inflationRatio = 1.504 / 1.3,
                tier = InflationTier.HighCreep,
                extraSpendingPerMonthMinor = 504_000,
                raisePerMonthMinor = 1_200_000,
                shareOfRaise = 0.42,
                months =
                listOf(
                    MonthSpending(YearMonth.parse("2026-02"), 1_000_000),
                    MonthSpending(MAR_2026, 1_504_000),
                ),
                changeIndex = 1,
            )
        assertEquals(LifestyleInflation.Ready(expected), result)
    }

    @Test
    fun `waiting states map too`() = runTest {
        val notEnough = InflationStore(LifestyleInflationOut.NotEnoughData("2026-03", 12, 1, 1))
        val repository = IncomeRepositoryImpl(fakeRunner(notEnough, StandardTestDispatcher(testScheduler)))
        assertEquals(
            LifestyleInflation.NotEnoughData(MAR_2026, 12, 1, 1),
            repository.lifestyleInflation(LocalDate.parse("2026-04-02")).first(),
        )
        val none = InflationStore(LifestyleInflationOut.NeedsIncome)
        val empty = IncomeRepositoryImpl(fakeRunner(none, StandardTestDispatcher(testScheduler)))
        assertEquals(LifestyleInflation.NeedsIncome, empty.lifestyleInflation(LocalDate.parse("2026-04-02")).first())
    }
}
