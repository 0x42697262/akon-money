package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

private val NOV_1 = LocalDate.parse("2026-11-01")
private val TODAY = LocalDate.parse("2026-11-14")
private val PESO = CurrencyFormat("₱", 2)
private const val BIG_TIER = "₱1,234,567.89"
private const val BIG_ROW = "₱12,345,678.90"

private const val PIXEL_TOLERANCE = 0.5f

private fun shownInFull() = SemanticsMatcher("text is shown in full on one line") { node ->
    val layouts = mutableListOf<TextLayoutResult>()
    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    layouts.isNotEmpty() &&
        layouts.all { layout ->
            layout.lineCount == 1 &&
                layout.getLineEnd(0) == layout.layoutInput.text.length &&
                !layout.isLineEllipsized(0) &&
                layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width + PIXEL_TOLERANCE
        }
}

private fun bigTiers(): InsightsState {
    val window = Window(NOV_1, TODAY)
    val report = sampleReport()
    val days = daysUi(report, window, PESO)
    val tiers =
        listOf(
            BarRow(
                "Massive",
                "Massive",
                null,
                BIG_TIER,
                1f,
                ChangeLabel.None,
                window.drill(InsightDrillKind.Tier, "Massive"),
            ),
            BarRow(
                "Major",
                "Major",
                null,
                "₱98,765.43",
                0.4f,
                ChangeLabel.None,
                window.drill(InsightDrillKind.Tier, "Major"),
            ),
        )
    val overview = overviewUi(sampleOverview(NOV_1, TODAY), report, report, GroupBy.Category, window, TODAY, PESO)
    val comparisons =
        overview.comparisons.mapIndexed { index, row ->
            if (index == 0) {
                row.copy(
                    label = "Extraordinarily long category",
                    amount = BIG_ROW,
                    change = ChangeLabel.Percent("+180%", Trend.Up),
                )
            } else {
                row
            }
        }
    return InsightsState(
        load = LoadState.Content,
        from = NOV_1,
        to = TODAY,
        tab = InsightsTab.Days,
        days = days.copy(tiers = tiers),
        overview = overview.copy(comparisons = comparisons),
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-night-xhdpi")
class AmountsNeverCutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun spendingTierTotalsKeepEveryDigit() {
        compose.setContent { AkonTheme(themeMode = ThemeMode.Dark) { InsightsContent(bigTiers(), InsightsActions()) } }

        compose.onNodeWithText(BIG_TIER, useUnmergedTree = true).assert(shownInFull())
        compose.onNodeWithText("₱98,765.43", useUnmergedTree = true).assert(shownInFull())
    }

    @Test
    fun overviewComparisonAmountsKeepEveryDigit() {
        val state = bigTiers().copy(tab = InsightsTab.Overview)
        compose.setContent { AkonTheme(themeMode = ThemeMode.Dark) { InsightsContent(state, InsightsActions()) } }

        compose.onNodeWithText(BIG_ROW, useUnmergedTree = true).assert(shownInFull())
    }

    @Test
    fun bigTiersScreenshot() {
        captureRoboImage("src/test/screenshots/t092-days-big-tiers.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { InsightsContent(bigTiers(), InsightsActions()) }
        }
    }

    @Test
    fun bigComparisonScreenshot() {
        captureRoboImage("src/test/screenshots/t092-overview-big-amount.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                InsightsContent(bigTiers().copy(tab = InsightsTab.Overview), InsightsActions())
            }
        }
    }
}
