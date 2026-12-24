package com.wineff.akonmoney.ui.feature.insights

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumSummary
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val MIN_TOUCH = 48.dp

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ReportPreviewRetryTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(state: InsightsState, retried: MutableList<ReportKind>) {
        composeRule.setContent {
            AkonTheme {
                InsightsContent(state, InsightsActions(onRetryReport = { retried += it }))
            }
        }
    }

    private fun failedReports(
        projection: ProjectionSummary = ProjectionSummary.Empty,
        compare: CompareSummary = CompareSummary.Empty,
        unusual: UnusualSummary = UnusualSummary.NotEnoughData,
        momentum: MomentumSummary = MomentumSummary.NoSpending,
    ) = InsightsState(
        load = LoadState.Content,
        tab = InsightsTab.Reports,
        projection = projection,
        compare = compare,
        unusual = unusual,
        momentum = momentum,
    )

    private fun assertRetryOnly(report: ReportKind, retried: List<ReportKind>) {
        val tag = TestTags.INSIGHTS_REPORT_RETRY_PREFIX + report.name.lowercase()
        val retry = composeRule.onNodeWithTag(tag)
        retry.assertIsDisplayed()
        assertTrue(retry.getBoundsInRoot().height >= MIN_TOUCH)
        retry.performClick()
        assertEquals(listOf(report), retried)
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        composeRule.onNodeWithText(errorMessage(resources, ErrorCode.StorageFailed)).assertIsDisplayed()
        ReportKind.entries.filterNot { it == report }.forEach { other ->
            val otherTag = TestTags.INSIGHTS_REPORT_RETRY_PREFIX + other.name.lowercase()
            composeRule.onNodeWithTag(otherTag).assertDoesNotExist()
        }
    }

    @Test
    fun `a failed projection preview shows its error and retry in its row only`() {
        val retried = mutableListOf<ReportKind>()
        show(failedReports(projection = ProjectionSummary.Failed(ErrorCode.StorageFailed)), retried)

        assertRetryOnly(ReportKind.Projection, retried)
    }

    @Test
    fun `a failed compare tags preview shows its error and retry in its row only`() {
        val retried = mutableListOf<ReportKind>()
        show(failedReports(compare = CompareSummary.Failed(ErrorCode.StorageFailed)), retried)

        assertRetryOnly(ReportKind.CompareTags, retried)
    }

    @Test
    fun `a failed unusual spending preview shows its error and retry in its row only`() {
        val retried = mutableListOf<ReportKind>()
        show(failedReports(unusual = UnusualSummary.Failed(ErrorCode.StorageFailed)), retried)

        assertRetryOnly(ReportKind.Unusual, retried)
    }

    @Test
    fun `a failed momentum preview shows its error and retry in its row only`() {
        val retried = mutableListOf<ReportKind>()
        show(failedReports(momentum = MomentumSummary.Failed(ErrorCode.StorageFailed)), retried)

        assertRetryOnly(ReportKind.Momentum, retried)
    }
}
