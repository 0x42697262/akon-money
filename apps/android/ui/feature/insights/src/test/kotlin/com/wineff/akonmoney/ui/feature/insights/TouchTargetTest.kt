package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.insights.compare.COFFEE
import com.wineff.akonmoney.ui.feature.insights.compare.CompareActions
import com.wineff.akonmoney.ui.feature.insights.compare.CompareContent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionActions
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualActions
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualTab
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private val MIN_TOUCH_TARGET = 48.dp
private const val TALL_WINDOW = "w360dp-h2400dp"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class TouchTargetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun SemanticsNodeInteraction.assertTouchTargetIsAtLeast(minimum: Dp) {
        val bounds = fetchSemanticsNode().touchBoundsInRoot
        val (width, height) = with(composeRule.density) { bounds.width.toDp() to bounds.height.toDp() }
        assertTrue(width >= minimum && height >= minimum, "touch target is $width x $height")
    }

    @Test
    fun `the grouping toggle is at least 48 dp tall`() {
        composeRule.setContent { AkonTheme { GroupToggle(GroupBy.Category) {} } }

        GroupBy.entries.forEach { group ->
            composeRule
                .onNodeWithTag(TestTags.INSIGHTS_GROUP_PREFIX + group.name.lowercase())
                .assertHeightIsAtLeast(MIN_TOUCH_TARGET)
        }
    }

    @Test
    @Config(qualifiers = TALL_WINDOW)
    fun `the projection method buttons and the record button are at least 48 dp tall`() {
        composeRule.setContent { AkonTheme { ProjectionContent(projectionState(), ProjectionActions()) } }

        ProjectionMethod.entries.forEach { method ->
            composeRule
                .onNodeWithTag(TestTags.PROJECTION_METHOD_PREFIX + method.name.lowercase())
                .assertHeightIsAtLeast(MIN_TOUCH_TARGET)
        }
        composeRule.onNodeWithTag(TestTags.PROJECTION_RECORD).assertTouchTargetIsAtLeast(MIN_TOUCH_TARGET)
    }

    @Test
    @Config(qualifiers = TALL_WINDOW)
    fun `the compare tag chips, add chip and period chip are at least 48 dp tall`() {
        composeRule.setContent { AkonTheme { CompareContent(compareState(), CompareActions()) } }

        listOf(TestTags.COMPARE_CHIP_PREFIX + COFFEE.id, TestTags.COMPARE_ADD, TestTags.COMPARE_PERIOD).forEach {
            composeRule.onNodeWithTag(it).assertTouchTargetIsAtLeast(MIN_TOUCH_TARGET)
        }
    }

    @Test
    @Config(qualifiers = TALL_WINDOW)
    fun `unusual rows, the show-more button and the period chip are at least 48 dp`() {
        composeRule.setContent { AkonTheme { UnusualContent(unusualState(UnusualTab.Expenses), UnusualActions()) } }

        composeRule.onNodeWithTag(TestTags.UNUSUAL_ROW_PREFIX + 101).assertHeightIsAtLeast(MIN_TOUCH_TARGET)
        composeRule.onNodeWithTag(TestTags.UNUSUAL_PERIOD).assertTouchTargetIsAtLeast(MIN_TOUCH_TARGET)
        composeRule.onNodeWithTag(TestTags.UNUSUAL_MORE).assertTouchTargetIsAtLeast(MIN_TOUCH_TARGET)
    }
}
