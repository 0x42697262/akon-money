package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class MomentumContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the verdict reads its neutral headline, ratio and line, and adjust opens the sheet`() {
        var adjusted = 0
        compose.setContent {
            AkonTheme { MomentumContent(momentumState(), MomentumActions(onAdjust = { adjusted++ })) }
        }

        compose.onNodeWithText("Your week after a big buy is usually busier").assertIsDisplayed()
        compose.onNodeWithText("1.31×").assertIsDisplayed()
        compose
            .onNodeWithText(
                "Based on 6 big purchases. A normal week is ₱6,120; the week after a big buy averages 31% more.",
            )
            .assertIsDisplayed()
        compose.onNodeWithText("Big = ₱2,000 or more").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MOMENTUM_ADJUST_LINK).performClick()
        compose.onNodeWithTag(TestTags.MOMENTUM_SETTINGS).performClick()
        assertEquals(2, adjusted)
    }

    @Test
    fun `the adjust button is off while the report loads or failed`() {
        var state by mutableStateOf(MomentumState(load = LoadState.Loading))
        compose.setContent { AkonTheme { MomentumContent(state, MomentumActions()) } }
        compose.onNodeWithTag(TestTags.MOMENTUM_SETTINGS).assertIsNotEnabled()

        state = MomentumState(load = LoadState.Error)
        compose.onNodeWithTag(TestTags.MOMENTUM_SETTINGS).assertIsNotEnabled()

        state = momentumState()
        compose.onNodeWithTag(TestTags.MOMENTUM_SETTINGS).assertIsEnabled()
    }

    @Test
    fun `tapping a big purchase opens its sheet`() {
        val opened = mutableListOf<Long>()
        compose.setContent {
            AkonTheme { MomentumContent(momentumState(), MomentumActions(onOpenEvent = { opened += it })) }
        }

        compose.onNodeWithText("Still counting · 2 of 7 days").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MOMENTUM_EVENT_PREFIX + "501").performClick()
        assertEquals(listOf(501L), opened)
    }

    @Test
    fun `the left-out tags are named in the line when there are two or fewer`() {
        compose.setContent {
            AkonTheme {
                MomentumContent(momentumState(custom = true, leftOut = listOf("Rent", "Bills")), MomentumActions())
            }
        }

        compose.onNodeWithText("(your amount · Rent, Bills left out)").assertIsDisplayed()
    }

    @Test
    fun `the no big purchase state offers adjust`() {
        var adjusted = 0
        compose.setContent {
            AkonTheme {
                MomentumContent(
                    momentumState(NO_BIG_MOMENTUM, range = InsightsRange.ThisMonth),
                    MomentumActions(onAdjust = { adjusted++ }),
                )
            }
        }

        compose
            .onNodeWithText("Momentum looks at purchases of ₱2,000 or more. None in this month; try a longer period.")
            .assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MOMENTUM_EMPTY_ADJUST).performClick()
        assertEquals(1, adjusted)
    }

    @Test
    fun `over all time the hints ask for a lower amount, not a longer period`() {
        compose.setContent {
            AkonTheme { MomentumContent(momentumState(NO_BIG_MOMENTUM), MomentumActions()) }
        }

        compose
            .onNodeWithText("Momentum looks at purchases of ₱2,000 or more. None in your history; try a lower amount.")
            .assertIsDisplayed()
    }

    @Test
    fun `over all time not enough asks for a lower amount, not a longer period`() {
        compose.setContent {
            AkonTheme { MomentumContent(momentumState(NOT_ENOUGH_MOMENTUM), MomentumActions()) }
        }

        compose
            .onNodeWithText(
                "Momentum needs at least 4 big purchases that are 7 or more days old. " +
                    "There are 2 in your history. Try a lower amount.",
            )
            .assertIsDisplayed()
    }

    @Test
    fun `over all time no spending asks for expenses, not a longer period`() {
        compose.setContent {
            AkonTheme { MomentumContent(momentumState(EMPTY_MOMENTUM), MomentumActions()) }
        }

        compose.onNodeWithText("No spending yet").assertIsDisplayed()
        compose.onNodeWithText("Add expenses that aren't transfers to see Momentum.").assertIsDisplayed()
    }

    @Test
    fun `the event sheet lists its weeks and opens the expense`() {
        val opened = mutableListOf<Long>()
        compose.setContent {
            AkonTheme { EventSheetContent(samplePurchase(503L), MOMENTUM_TODAY) { opened += it } }
        }

        compose.onNodeWithText("Leaves out another big buy (₱2,520), listed below.").assertIsDisplayed()
        compose.onNodeWithText("▲ 1.42×").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MOMENTUM_OPEN_EXPENSE).performScrollTo().performClick()
        assertEquals(listOf(503L), opened)
    }

    @Test
    fun `an invalid custom amount shows its error and keeps done off`() {
        compose.setContent {
            AkonTheme {
                AdjustSheetContent(
                    adjustUi(custom = true, text = "0", invalid = true),
                    InsightsRange.All,
                    MomentumActions(),
                )
            }
        }

        compose.onNodeWithText("Enter an amount above ₱0").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.MOMENTUM_DONE).assertIsNotEnabled()
    }

    @Test
    fun `an amount that is not a number or too large shows its own message`() {
        var adjust by mutableStateOf(
            adjustUi(custom = true, text = "abc", invalid = true, error = ErrorCode.AmountInvalid),
        )
        compose.setContent { AkonTheme { AdjustSheetContent(adjust, InsightsRange.All, MomentumActions()) } }
        compose.onNodeWithText("Enter an amount like 245 or 120+35*2").assertIsDisplayed()

        adjust = adjustUi(custom = true, text = "9999999999999", invalid = true, error = ErrorCode.AmountTooLarge)
        compose.onNodeWithText("Amount is too large").assertIsDisplayed()

        adjust = adjustUi(custom = true, text = "0", invalid = true, error = ErrorCode.AmountNotPositive)
        compose.onNodeWithText("Enter an amount above ₱0").assertIsDisplayed()
    }

    @Test
    fun `custom mode hides the auto note`() {
        compose.setContent {
            AkonTheme {
                AdjustSheetContent(adjustUi(custom = true, text = "4500"), InsightsRange.All, MomentumActions())
            }
        }

        compose.onNodeWithText("Auto: your top", substring = true).assertDoesNotExist()
    }

    @Test
    fun `another big buy keeps its tag name on one line`() {
        compose.setContent {
            AkonTheme { EventSheetContent(samplePurchase(503L), MOMENTUM_TODAY) {} }
        }
        compose.onNodeWithText("Eating\u00A0Out", substring = true).assertExists()
    }

    @Test
    fun `the averages card is titled by tag, like its hint`() {
        compose.setContent { AkonTheme { MomentumContent(momentumState(), MomentumActions()) } }

        compose.onNodeWithTag(TestTags.MOMENTUM_LIST).performScrollToNode(hasText("By tag"))
        compose.onNodeWithText("By tag").assertIsDisplayed()
    }

    @Test
    fun `left-out tags use the shared selected-tag chips and remove on tap`() {
        val removed = mutableListOf<Long>()
        compose.setContent {
            AkonTheme {
                AdjustSheetContent(adjustUi(), InsightsRange.All, MomentumActions(onRemoveExcluded = { removed += it }))
            }
        }

        compose.onNodeWithTag(TestTags.MOMENTUM_EXCLUDED_PREFIX + RENT.id).performClick()
        assertEquals(listOf(RENT.id), removed)
    }
}
