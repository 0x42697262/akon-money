package com.wineff.akonmoney.ui.feature.insights

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.textOverflows
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.insights.compare.COFFEE
import com.wineff.akonmoney.ui.feature.insights.compare.CompareActions
import com.wineff.akonmoney.ui.feature.insights.compare.CompareContent
import com.wineff.akonmoney.ui.feature.insights.compare.CompareState
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import com.wineff.akonmoney.ui.feature.insights.compare.SNACKS
import com.wineff.akonmoney.ui.feature.insights.compare.compareRows
import com.wineff.akonmoney.ui.feature.insights.compare.compareTrend
import com.wineff.akonmoney.ui.feature.insights.compare.sampleComparison
import com.wineff.akonmoney.ui.feature.insights.momentum.EventSheetContent
import com.wineff.akonmoney.ui.feature.insights.momentum.MOMENTUM_TODAY
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumActions
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumContent
import com.wineff.akonmoney.ui.feature.insights.momentum.momentumState
import com.wineff.akonmoney.ui.feature.insights.momentum.samplePurchase
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionActions
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionContent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionState
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionTab
import com.wineff.akonmoney.ui.feature.insights.projection.projectionData
import com.wineff.akonmoney.ui.feature.insights.projection.projectionUi
import com.wineff.akonmoney.ui.feature.insights.projection.yearEndUi
import com.wineff.akonmoney.ui.feature.insights.unusual.SAMPLE_UNUSUAL
import com.wineff.akonmoney.ui.feature.insights.unusual.UNUSUAL_TAGS
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualActions
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualState
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualTab
import com.wineff.akonmoney.ui.feature.insights.unusual.spikeRows
import com.wineff.akonmoney.ui.feature.insights.unusual.unusualRows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.YearMonth
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val LARGE_TEXT_SCALE = 2f
private val REPORT_PESO = CurrencyFormat("₱", 2)
private val REPORT_MONTH: YearMonth = YearMonth.parse("2026-11")
private const val PESO_SIGN = "₱"

internal fun projectionState(tab: ProjectionTab = ProjectionTab.Projection): ProjectionState {
    val data = projectionData()
    return ProjectionState(
        load = LoadState.Content,
        tab = tab,
        method = data.method,
        projection = projectionUi(data, REPORT_PESO, REPORT_MONTH),
        yearEnd = data.yearEnd?.let { yearEndUi(it, REPORT_PESO) },
    )
}

internal fun compareState(): CompareState {
    val tags = listOf(COFFEE, SNACKS, EATING_OUT)
    val comparison = sampleComparison(tags.map { it.id })
    return CompareState(
        load = LoadState.Content,
        period = InsightsPeriod(InsightsRange.All),
        selected = tags,
        rows = compareRows(comparison, tags, REPORT_PESO),
        trend = compareTrend(comparison, tags, REPORT_PESO),
    )
}

internal fun unusualState(tab: UnusualTab): UnusualState = UnusualState(
    load = LoadState.Content,
    tab = tab,
    from = SAMPLE_UNUSUAL.first,
    to = SAMPLE_UNUSUAL.last,
    expenses = unusualRows(SAMPLE_UNUSUAL, UNUSUAL_TAGS, REPORT_PESO),
    flagged = SAMPLE_UNUSUAL.expenses.size,
    spikes = spikeRows(SAMPLE_UNUSUAL, UNUSUAL_TAGS, REPORT_PESO),
    spikeCount = SAMPLE_UNUSUAL.spikes.size,
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-xhdpi", fontScale = LARGE_TEXT_SCALE)
class ReportsLargeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun assertMoneyNotClipped(content: @Composable () -> Unit) {
        composeRule.setContent { AkonTheme { content() } }
        val amounts =
            composeRule.onAllNodes(
                useUnmergedTree = true,
                matcher =
                SemanticsMatcher("a money text") { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains(PESO_SIGN) }
                },
            )
        val count = amounts.fetchSemanticsNodes().size
        assertTrue(count > 0)
        repeat(count) { index ->
            val node = amounts[index]
            val text = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            assertFalse(node.textOverflows(singleLine = false), "$text is clipped")
        }
    }

    @Test
    fun `projection amounts and method labels are not clipped at 200 percent text`() {
        assertMoneyNotClipped { ProjectionContent(projectionState(), ProjectionActions()) }

        listOf(
            R.string.projection_method_weighted,
            R.string.projection_method_trailing,
            R.string.projection_method_linear,
        ).map(resources::getString).forEach { label ->
            assertFalse(
                composeRule.onNodeWithText(label, useUnmergedTree = true).textOverflows(singleLine = false),
                "$label is clipped",
            )
        }
    }

    @Test
    fun `year-end amounts are not clipped at 200 percent text`() {
        assertMoneyNotClipped { ProjectionContent(projectionState(ProjectionTab.YearEnd), ProjectionActions()) }
    }

    @Test
    fun `compare tags amounts are not clipped at 200 percent text`() {
        assertMoneyNotClipped { CompareContent(compareState(), CompareActions()) }
    }

    @Test
    fun `unusual expense amounts are not clipped at 200 percent text`() {
        assertMoneyNotClipped { UnusualContent(unusualState(UnusualTab.Expenses), UnusualActions()) }
    }

    @Test
    fun `spike amounts are not clipped at 200 percent text`() {
        assertMoneyNotClipped { UnusualContent(unusualState(UnusualTab.Spikes), UnusualActions()) }
    }

    @Test
    fun `momentum amounts and pills are not clipped at 200 percent text`() {
        assertMoneyNotClipped { MomentumContent(momentumState(), MomentumActions()) }

        listOf("Still counting · 2 of 7 days", "▼ 0.5×").forEach { pill ->
            assertFalse(
                composeRule.onNodeWithText(pill, useUnmergedTree = true).textOverflows(singleLine = false),
                "$pill is clipped",
            )
        }
    }

    @Test
    fun `momentum sheet amounts are not clipped at 200 percent text`() {
        assertMoneyNotClipped { EventSheetContent(samplePurchase(503L), MOMENTUM_TODAY) {} }
    }
}
