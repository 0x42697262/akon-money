package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.insights.compare.CompareActions
import com.wineff.akonmoney.ui.feature.insights.compare.CompareContent
import com.wineff.akonmoney.ui.feature.insights.compare.CompareState
import com.wineff.akonmoney.ui.feature.insights.drill.DrillActions
import com.wineff.akonmoney.ui.feature.insights.drill.DrillContent
import com.wineff.akonmoney.ui.feature.insights.drill.DrillState
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationActions
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationContent
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationState
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumActions
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumContent
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumState
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionActions
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionContent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionState
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualActions
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals

private val ERROR_TODAY: LocalDate = LocalDate.of(2026, 11, 14)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ErrorStateTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `insights shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                InsightsContent(InsightsState(load = LoadState.Error), InsightsActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `a drill-down shows the error screen and its retry calls back`() {
        var retries = 0
        val drill = InsightDrill(InsightDrillKind.Category, "Food", ERROR_TODAY.withDayOfMonth(1), ERROR_TODAY)
        composeRule.setContent {
            AkonTheme {
                DrillContent(
                    DrillState(load = LoadState.Error, drill = drill, today = ERROR_TODAY),
                    DrillActions(onRetry = { retries++ }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `lifestyle inflation shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                InflationContent(InflationState(load = LoadState.Error), InflationActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `projection shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                ProjectionContent(ProjectionState(load = LoadState.Error), ProjectionActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `compare tags shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                CompareContent(CompareState(load = LoadState.Error), CompareActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `unusual spending shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                UnusualContent(UnusualState(load = LoadState.Error), UnusualActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `momentum shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                MomentumContent(MomentumState(load = LoadState.Error), MomentumActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }
}
