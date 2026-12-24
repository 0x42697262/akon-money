package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.YearMonth
import kotlin.test.assertEquals

private const val SATURDAY_EVENING = 23
private const val LARGE_TEXT_SCALE = 2f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ImpulseContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the headline reads the month, rate, stats, trend and line, and adjust opens the sheet`() {
        var adjusted = 0
        compose.setContent { AkonTheme { ImpulseContent(impulseState(), ImpulseActions(onAdjust = { adjusted++ })) } }

        compose.onNodeWithText("November so far").assertIsDisplayed()
        compose.onNodeWithText("41%").assertIsDisplayed()
        compose.onNodeWithText("of purchases were small extras").assertIsDisplayed()
        compose.onNodeWithText("₱1,902.60").assertIsDisplayed()
        compose.onNodeWithText("of 49 purchases").assertIsDisplayed()
        compose.onNodeWithText("₱95.13").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.IMPULSE_TREND, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("▲ 2 pts").assertIsDisplayed()
        compose.onNodeWithText("Up from 39% in October. Mostly Coffee and Snacks.").assertIsDisplayed()
        compose.onNodeWithText("Small = ₱150 or less").assertIsDisplayed()
        compose.onNodeWithText("(Auto · 4 tags)").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.IMPULSE_ADJUST_LINK).performClick()
        compose.onNodeWithTag(TestTags.IMPULSE_SETTINGS).performClick()
        assertEquals(2, adjusted)
    }

    @Test
    fun `flat, down and no earlier month read neutrally`() {
        var state by mutableStateOf(
            impulseState(SAMPLE_IMPULSE.copy(trend = ImpulseTrend.Flat, trendDeltaPts = 0.4, trendPoints = 0)),
        )
        compose.setContent { AkonTheme { ImpulseContent(state, ImpulseActions()) } }
        compose.onNodeWithText("≈ Flat").assertIsDisplayed()
        compose.onNodeWithText("About the same as October (39%). Mostly Coffee and Snacks.").assertIsDisplayed()

        state = impulseState(SAMPLE_IMPULSE.copy(trend = ImpulseTrend.Down, trendDeltaPts = -1.0, trendPoints = 1))
        compose.onNodeWithText("▼ 1 pt").assertIsDisplayed()
        compose.onNodeWithText("Down from 39% in October. Mostly Coffee and Snacks.").assertIsDisplayed()

        state =
            impulseState(
                SAMPLE_IMPULSE.copy(trend = ImpulseTrend.NoEarlier, previous = null, topTags = emptyList()),
                custom = true,
            )
        compose.onNodeWithText("No earlier month").assertIsDisplayed()
        compose.onNodeWithText("No purchases in October to compare with.").assertIsDisplayed()
        compose.onNodeWithText("(your amount · 4 tags)").assertIsDisplayed()
        compose.onNodeWithText("No small extras in November.").assertIsDisplayed()
    }

    @Test
    fun `the adjust button is off while the report loads or failed`() {
        var state by mutableStateOf(ImpulseState(load = LoadState.Loading))
        compose.setContent { AkonTheme { ImpulseContent(state, ImpulseActions()) } }
        compose.onNodeWithTag(TestTags.IMPULSE_SETTINGS).assertIsNotEnabled()

        state = ImpulseState(load = LoadState.Error)
        compose.onNodeWithTag(TestTags.IMPULSE_SETTINGS).assertIsNotEnabled()

        state = impulseState()
        compose.onNodeWithTag(TestTags.IMPULSE_SETTINGS).assertIsEnabled()
    }

    @Test
    fun `tapping a month bar and a heat cell reports them, and the selection reads its numbers`() {
        val months = mutableListOf<YearMonth>()
        val cells = mutableListOf<Pair<DayOfWeek, ImpulseDayPart>>()
        var state by mutableStateOf(impulseState())
        compose.setContent {
            AkonTheme {
                ImpulseContent(
                    state,
                    ImpulseActions(onMonth = { months += it }, onCell = { day, part -> cells += day to part }),
                )
            }
        }
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_MONTHS))
        compose.onNodeWithTag(TestTags.IMPULSE_MONTH_PREFIX + "2026-10").performClick()
        assertEquals(listOf(YearMonth.of(2026, 10)), months)
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_HEAT))
        compose.onNodeWithTag(TestTags.IMPULSE_CELL_PREFIX + "SATURDAY_Evening").performScrollTo().performClick()
        assertEquals(listOf(DayOfWeek.SATURDAY to ImpulseDayPart.Evening), cells)

        state = impulseState(month = YearMonth.of(2026, 10), cell = SATURDAY_EVENING)
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_MONTH_INFO))
        compose.onNodeWithTag(
            TestTags.IMPULSE_MONTH_INFO,
        ).assertTextEquals("October: 39% · 18 of 46 purchases · ₱1,712.34")
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_HEAT_INFO))
        compose.onNodeWithTag(
            TestTags.IMPULSE_HEAT_INFO,
        ).assertTextEquals("Saturday evening · 5 small extras · ₱475.65")
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_UNTIMED))
        compose
            .onNodeWithTag(TestTags.IMPULSE_UNTIMED)
            .assertTextEquals("3 without a time are left out here; they still count above.")
    }

    private fun trackWidths(prefix: String, keys: List<String>): List<Float> = keys.map { key ->
        compose.onNodeWithTag(prefix + key, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width
    }

    private fun assertTracksShareOneWidth() {
        compose.setContent { AkonTheme { ImpulseContent(impulseState(), ImpulseActions()) } }
        val tags = SAMPLE_IMPULSE.topTags.map { it.tagId.toString() }
        assertEquals(1, trackWidths(TestTags.IMPULSE_TOP_TRACK_PREFIX, tags).distinct().size)
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_WEEKDAYS))
        val days = DayOfWeek.entries.map { it.name }
        val widths = trackWidths(TestTags.IMPULSE_WEEKDAY_TRACK_PREFIX, days)
        assertEquals(1, widths.distinct().size, widths.toString())
    }

    @Test
    fun `every weekday and top tag bar has the same track, so a smaller count never draws longer`() =
        assertTracksShareOneWidth()

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = "w360dp-h1600dp")
    fun `at 200 percent text the bars still share one track`() = assertTracksShareOneWidth()

    @Test
    fun `the two empty states name what is missing`() {
        var state by mutableStateOf(impulseState(EMPTY_IMPULSE))
        compose.setContent { AkonTheme { ImpulseContent(state, ImpulseActions()) } }
        compose.onNodeWithText("No spending yet").assertIsDisplayed()

        state = impulseState(NO_PERIOD_IMPULSE)
        compose.onNodeWithText("No spending in this period").assertIsDisplayed()
        compose.onNodeWithText("Try a longer period.").assertIsDisplayed()
    }

    @Test
    fun `adjust shows the auto rule from the report and blocks Done without tags or with a bad amount`() {
        var adjust by mutableStateOf(impulseAdjust())
        compose.setContent { AkonTheme { AdjustSheetContent(adjust, ImpulseActions()) } }
        compose
            .onNodeWithText(
                "Auto: the smallest 35% of all your purchases, rounded to ₱50, between ₱50 and ₱1,000. " +
                    "Right now that is ₱150.",
            ).assertIsDisplayed()
        compose.onNodeWithTag(
            TestTags.IMPULSE_COUNT_NOTE,
        ).assertTextEquals("That makes 20 small extras in November (41% of purchases).")
        compose.onNodeWithTag(TestTags.IMPULSE_DONE).assertIsEnabled()
        compose.onNodeWithTag(TestTags.IMPULSE_ADD_TAGS).assertTextEquals("Add tags")

        adjust = impulseAdjust(tags = emptyList())
        compose.onNodeWithTag(TestTags.IMPULSE_TAGS_ERROR).assertTextEquals("Choose at least one tag")
        compose.onNodeWithTag(TestTags.IMPULSE_DONE).assertIsNotEnabled()

        adjust = impulseAdjust(custom = true, text = "0", error = ErrorCode.AmountNotPositive)
        compose.onNodeWithText("Enter an amount above ₱0").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.IMPULSE_DONE).assertIsNotEnabled()
    }
}
