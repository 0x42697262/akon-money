package com.wineff.akonmoney.ui.feature.insights.inflation

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.InflationReport
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.domain.report.MonthSpending
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.YearMonth

private val PESO = CurrencyFormat("₱", 2)
private val MAR_2026 = YearMonth.parse("2026-03")
private val STEPS = listOf(IncomeStep(YearMonth.parse("2024-01"), 4_000_000), IncomeStep(MAR_2026, 5_200_000))
private val SPENT =
    listOf(
        2_310_000L,
        2_420_000L,
        2_250_000L,
        2_380_000L,
        2_290_000L,
        2_350_000L,
        2_400_000L,
        2_330_000L,
        2_820_000L,
        2_910_000L,
        2_760_000L,
        2_880_000L,
    )
private const val CHANGE_INDEX = 8

private fun sampleReport(): InflationReport {
    val first = MAR_2026.minusMonths(CHANGE_INDEX.toLong())
    return InflationReport(
        changeMonth = MAR_2026,
        beforeMonths = CHANGE_INDEX,
        afterMonths = SPENT.size - CHANGE_INDEX,
        beforeAvgMinor = 2_341_250,
        afterAvgMinor = 2_842_500,
        incomeBeforeMinor = 4_000_000,
        incomeAfterMinor = 5_200_000,
        spendingMultiplier = 1.214,
        incomeMultiplier = 1.3,
        inflationRatio = 0.7,
        tier = InflationTier.Moderate,
        extraSpendingPerMonthMinor = 501_250,
        raisePerMonthMinor = 1_200_000,
        shareOfRaise = 0.4177,
        months = SPENT.mapIndexed { index, minor -> MonthSpending(first.plusMonths(index.toLong()), minor) },
        changeIndex = CHANGE_INDEX,
    )
}

private fun loaded(body: InflationBody, migration: MigrationUi? = null) = InflationState(
    load = LoadState.Content,
    currencySymbol = "₱",
    body = body,
    steps = if (migration == null) stepRows(STEPS, PESO) else emptyList(),
    migration = migration,
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class InflationScreenshotTest {
    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t082-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun report() = capture("report") {
        InflationContent(loaded(InflationBody.Report(inflationReportUi(sampleReport(), PESO))), InflationActions())
    }

    @Test
    fun payCut() = capture("pay-cut") {
        val cut =
            sampleReport().copy(
                incomeAfterMinor = 3_600_000,
                incomeMultiplier = 0.9,
                raisePerMonthMinor = -400_000,
                shareOfRaise = null,
                inflationRatio = 1.35,
                tier = InflationTier.Overshoot,
            )
        InflationContent(loaded(InflationBody.Report(inflationReportUi(cut, PESO))), InflationActions())
    }

    @Test
    fun empty() = capture("empty") {
        InflationContent(loaded(InflationBody.Empty).copy(steps = emptyList()), InflationActions())
    }

    @Test
    fun notEnoughData() = capture("not-enough-data") {
        InflationContent(loaded(InflationBody.NotEnoughData(MAR_2026, 1)), InflationActions())
    }

    @Test
    fun migrationCard() = capture("migration") {
        InflationContent(loaded(InflationBody.Empty, MigrationUi("₱40,000", "₱52,000")), InflationActions())
    }

    @Test
    fun addStepSheet() = capture("add-step") {
        Surface { StepSheet(InflationSheet.Step(null, MAR_2026, "52000", null), "₱", InflationActions()) }
    }

    @Test
    fun migrationSheet() = capture("migration-sheet") {
        Surface {
            MigrationSheet(
                InflationSheet.Migrate("₱40,000", "₱52,000", YearMonth.parse("2024-01"), MAR_2026, null),
                InflationActions(),
            )
        }
    }
}
