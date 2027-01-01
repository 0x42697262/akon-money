package com.wineff.akonmoney.ui.feature.scan

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.scan.review.ReviewActions
import com.wineff.akonmoney.ui.feature.scan.review.ReviewContent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewRowActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

private val MinTouchTarget = 48.dp

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ReviewTouchTargetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the dismiss and remove crosses are at least 48 dp to touch`() {
        var accepted by mutableStateOf(true)
        composeRule.setContent {
            AkonTheme { ReviewContent(suggestionState(accepted = accepted), ReviewActions(), SnackbarHostState()) }
        }
        for (state in listOf(true, false)) {
            accepted = state
            composeRule
                .onNodeWithTag(TestTags.SCAN_REVIEW_DISMISS_PREFIX + 1L)
                .assertWidthIsAtLeast(MinTouchTarget)
                .assertHeightIsAtLeast(MinTouchTarget)
        }
    }

    @Test
    fun `the amount opens its currency menu from a 48 dp target`() {
        composeRule.setContent {
            AkonTheme { ReviewContent(suggestionState(), ReviewActions(), SnackbarHostState()) }
        }
        composeRule
            .onNodeWithTag(TestTags.SCAN_REVIEW_AMOUNT_PREFIX + 1L)
            .assertWidthIsAtLeast(MinTouchTarget)
            .assertHeightIsAtLeast(MinTouchTarget)
    }

    @Test
    fun `the tags of one past expense each have their own cross too`() {
        composeRule.setContent {
            AkonTheme {
                ReviewContent(setSuggestionState(TagReason.SameItem(SET_DATE)), ReviewActions(), SnackbarHostState())
            }
        }
        for (tag in SET_TAGS) {
            composeRule
                .onNodeWithTag(
                    TestTags.SCAN_REVIEW_DISMISS_TAG_PREFIX + 1L + TestTags.SCAN_REVIEW_DISMISS_TAG_SEPARATOR + tag.id,
                )
                .assertWidthIsAtLeast(MinTouchTarget)
        }
    }

    @Test
    fun `a payee set left with one tag keeps that tag's own cross`() {
        composeRule.setContent {
            AkonTheme {
                ReviewContent(setSuggestionState(tags = SET_TAGS.take(1)), ReviewActions(), SnackbarHostState())
            }
        }
        composeRule
            .onNodeWithTag(
                TestTags.SCAN_REVIEW_DISMISS_TAG_PREFIX + 1L + TestTags.SCAN_REVIEW_DISMISS_TAG_SEPARATOR +
                    SET_TAGS.first().id,
            )
            .assertWidthIsAtLeast(MinTouchTarget)
    }

    @Test
    fun `each tag of a suggested set has its own cross, at least 48 dp to touch`() {
        val dismissed = mutableListOf<Pair<Long, Long>>()
        composeRule.setContent {
            AkonTheme {
                ReviewContent(
                    setSuggestionState(),
                    ReviewActions(
                        row = ReviewRowActions(onDismissSuggestedTag = { row, tag ->
                            dismissed += row to tag
                        }),
                    ),
                    SnackbarHostState(),
                )
            }
        }
        composeRule.onNodeWithText("Suggested · you used these for Zed Cruz (7 times)").assertExists()
        for (tag in SET_TAGS) {
            composeRule
                .onNodeWithTag(
                    TestTags.SCAN_REVIEW_DISMISS_TAG_PREFIX + 1L + TestTags.SCAN_REVIEW_DISMISS_TAG_SEPARATOR + tag.id,
                )
                .assertWidthIsAtLeast(MinTouchTarget)
                .assertHeightIsAtLeast(MinTouchTarget)
                .performClick()
        }
        assertEquals(SET_TAGS.map { 1L to it.id }, dismissed)
    }
}
