package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val TALL = "w360dp-h1400dp-night-xhdpi"
private val PESO = CurrencyFormat("₱", 2)
private const val SCRUBBED_MONTH = 3
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h2000dp-night-xhdpi"

private fun compared(tags: List<Tag>, period: InsightsPeriod = InsightsPeriod(InsightsRange.All)): CompareState {
    val comparison = sampleComparison(tags.map { it.id })
    return CompareState(
        load = LoadState.Content,
        period = period,
        selected = tags,
        rows = compareRows(comparison, tags, PESO),
        trend = compareTrend(comparison, tags, PESO),
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = TALL)
class CompareScreenshotTest {
    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t061-compare-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun threeTags() = capture("three-tags") {
        CompareContent(compared(listOf(COFFEE, SNACKS, EATING_OUT)), CompareActions())
    }

    @Test
    fun scrubbed() = capture("scrubbed") {
        CompareContent(
            compared(listOf(COFFEE, SNACKS, EATING_OUT), InsightsPeriod(InsightsRange.TwelveMonths))
                .copy(trendPoint = SCRUBBED_MONTH),
            CompareActions(),
        )
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun threeTagsLargeText() = capture("font-200") {
        CompareContent(
            compared(listOf(COFFEE, SNACKS, EATING_OUT)).copy(trendPoint = SCRUBBED_MONTH),
            CompareActions(),
        )
    }

    @Test
    fun manyTags() = capture("many-tags") {
        CompareContent(compared(COMPARE_TAGS).copy(trendPoint = SCRUBBED_MONTH), CompareActions())
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-night-xhdpi")
    fun empty() = capture("empty") {
        CompareContent(CompareState(load = LoadState.Content, selected = listOf(COFFEE)), CompareActions())
    }
}
