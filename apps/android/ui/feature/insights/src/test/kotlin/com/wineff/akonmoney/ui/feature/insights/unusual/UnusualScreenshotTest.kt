package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.test.assertEquals

private const val TALL = "w360dp-h1700dp-night-xhdpi"
private val PESO = CurrencyFormat("₱", 2)
private const val SCRUBBED_MONTH = 4
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h3400dp-night-xhdpi"

private fun loaded(tab: UnusualTab, report: UnusualSpending = SAMPLE_UNUSUAL) = UnusualState(
    load = LoadState.Content,
    tab = tab,
    period = InsightsPeriod(InsightsRange.All),
    from = report.first,
    to = report.last,
    empty = report.transactionCount == 0L,
    expenses = unusualRows(report, UNUSUAL_TAGS, PESO),
    flagged = report.expenses.size,
    rates = rateChart(report),
    heatmap = heatmap(report, UNUSUAL_TAGS),
    spikes = spikeRows(report, UNUSUAL_TAGS, PESO),
    spikeCount = report.spikes.size,
    returns = returnLanes(report, UNUSUAL_TAGS),
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = TALL)
class UnusualScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t062-unusual-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun expenses() = capture("expenses") {
        UnusualContent(loaded(UnusualTab.Expenses).copy(ratePoint = SCRUBBED_MONTH), UnusualActions())
    }

    @Test
    fun spikes() = capture("spikes") { UnusualContent(loaded(UnusualTab.Spikes), UnusualActions()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun expensesLargeText() = capture("expenses-font-200") {
        UnusualContent(loaded(UnusualTab.Expenses).copy(ratePoint = SCRUBBED_MONTH), UnusualActions())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun spikesLargeText() = capture("spikes-font-200") {
        UnusualContent(loaded(UnusualTab.Spikes), UnusualActions())
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-night-xhdpi")
    fun empty() = capture("empty") {
        UnusualContent(loaded(UnusualTab.Expenses, UnusualSpending.EMPTY), UnusualActions())
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-night-xhdpi")
    fun notEnoughData() = capture("not-enough-data") {
        val thin = UnusualSpending.EMPTY.copy(transactionCount = 4, first = UNUSUAL_TODAY, last = UNUSUAL_TODAY)
        UnusualContent(loaded(UnusualTab.Spikes, thin), UnusualActions())
    }

    @Test
    fun `a row reads the old wording and opens History on its day without editing`() {
        val opened = mutableListOf<HistorySeed>()
        compose.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) {
                UnusualContent(loaded(UnusualTab.Expenses), UnusualActions(onOpenDay = { opened += it }))
            }
        }

        compose.onNodeWithText("Extreme").assertIsDisplayed()
        compose.onNodeWithText("Nov 12 · 4.2× your typical Eating Out · median ₱600").assertIsDisplayed()
        compose.onNodeWithText("Sep 15 · Larger than usual for Uncategorized · median ₱0").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.UNUSUAL_ROW_PREFIX + "101").performClick()

        val day = LocalDate.parse("2026-11-12")
        assertEquals(listOf(HistorySeed(from = day, to = day)), opened)
    }

    @Test
    fun `a spike row reads its kind and gap and opens History on its day`() {
        val opened = mutableListOf<HistorySeed>()
        compose.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) {
                UnusualContent(loaded(UnusualTab.Spikes), UnusualActions(onOpenDay = { opened += it }))
            }
        }

        compose.onNodeWithText("Fresh spike").assertIsDisplayed()
        compose.onNodeWithText("Nov 5 · First in 72 days · 5.1× the 30-day median (₱300)").assertIsDisplayed()
        compose.onNodeWithText("Oct 28 · First in 45 days").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.UNUSUAL_SPIKE_PREFIX + "203").performClick()

        val day = LocalDate.parse("2026-10-28")
        assertEquals(listOf(HistorySeed(from = day, to = day)), opened)
    }
}
