package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val MinTouchTarget = 48.dp
private const val TIMELINE_HEADER = "timeline_"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class UsuallyNextRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the cross and the plus are 48 dp targets with labels, and each reaches its action`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            AkonTheme {
                HistoryContent(
                    state = usualState(),
                    pagerState = rememberPagerState(initialPage = HistoryPage.Timeline.ordinal) {
                        HistoryPage.entries.size
                    },
                    listState = rememberLazyListState(),
                    actions =
                    HistoryActions(
                        onAddUsual = { calls += "add $it" },
                        onDismissUsual = { calls += "dismiss $it" },
                        onOpenUsual = { calls += "open $it" },
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
        listOf(TestTags.HISTORY_USUAL_DISMISS_PREFIX, TestTags.HISTORY_USUAL_ADD_PREFIX).forEach { prefix ->
            composeRule
                .onNodeWithTag(prefix + FEE_MEMBER)
                .assertWidthIsAtLeast(MinTouchTarget)
                .assertHeightIsAtLeast(MinTouchTarget)
        }
        composeRule.onNode(hasContentDescription("Hide Fee · Pag-IBIG MP2 for today")).assertExists()
        composeRule.onNode(hasContentDescription("Add Fee · InstaPay now")).assertExists()
        composeRule
            .onNode(
                hasContentDescription("Usually next: Fee · InstaPay, ₱10. Saved with Transfer · Pag-IBIG MP2 9 times."),
            )
            .assertExists()

        composeRule.onNodeWithTag(TestTags.HISTORY_USUAL_ADD_PREFIX + FEE_MEMBER).performClick()
        composeRule.onNodeWithTag(TestTags.HISTORY_USUAL_DISMISS_PREFIX + INSTAPAY_MEMBER).performClick()
        composeRule.onNodeWithTag(TestTags.HISTORY_USUAL_PREFIX + INSTAPAY_MEMBER).performClick()
        composeRule.onNodeWithTag(TestTags.HISTORY_USUAL_ADD_PREFIX + INSTAPAY_MEMBER).performTouchInput { longClick() }

        assertEquals(
            listOf("add $FEE_MEMBER", "dismiss $INSTAPAY_MEMBER", "open $INSTAPAY_MEMBER", "open $INSTAPAY_MEMBER"),
            calls,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `after a new day the rows sit under that day's header, not the stale today's`() {
        val state = usualState().let { it.copy(today = it.today.minusDays(1), usuallyNextDay = it.today) }
        composeRule.setContent {
            AkonTheme {
                HistoryContent(
                    state = state,
                    pagerState = rememberPagerState(initialPage = HistoryPage.Timeline.ordinal) {
                        HistoryPage.entries.size
                    },
                    listState = rememberLazyListState(),
                    actions = HistoryActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
        val top = { tag: String -> composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top }
        val header = { date: LocalDate -> TestTags.HISTORY_HEADER_PREFIX + TIMELINE_HEADER + date }
        val ghost = top(TestTags.HISTORY_USUAL_PREFIX + FEE_MEMBER)

        assertTrue(ghost > top(header(state.usuallyNextDay)), "below the new day's header")
        assertTrue(ghost < top(header(state.today)), "above the stale today's header")
    }
}
