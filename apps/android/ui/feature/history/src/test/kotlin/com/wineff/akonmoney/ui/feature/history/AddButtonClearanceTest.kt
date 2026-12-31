package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.addbutton.TabFrame
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private const val LAST_ROW_ID = 7L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class AddButtonClearanceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLastTimelineRowClearsTheAddButtonAtTheEndOfTheList() {
        compose.setContent {
            AkonTheme {
                TabFrame(
                    selected = Route.History,
                    onSelect = {},
                    barVisible = true,
                    dialOpen = false,
                    onAdd = {},
                    onDismissDial = {},
                    onOption = {},
                    modifier = Modifier.fillMaxSize(),
                ) {
                    HistoryContent(
                        state = sampleState(),
                        pagerState =
                        rememberPagerState(initialPage = HistoryPage.Timeline.ordinal) { HistoryPage.entries.size },
                        listState = rememberLazyListState(),
                        actions = HistoryActions(),
                        snackbarHostState = remember { SnackbarHostState() },
                    )
                }
            }
        }
        val lastRow = TestTags.EXPENSE_ROW_PREFIX + LAST_ROW_ID
        val list = hasScrollToIndexAction() and hasAnyDescendant(hasTestTag(lastRow))
        val counts =
            compose.onAllNodes(list).fetchSemanticsNodes().map {
                it.config.getOrNull(SemanticsProperties.CollectionInfo)?.rowCount ?: 0
            }
        val vertical = counts.indexOfFirst { it > 1 }
        compose.onAllNodes(list)[vertical].performScrollToIndex(counts[vertical] - 1)
        compose.waitForIdle()
        val row = compose.onNodeWithTag(lastRow).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithTag(TestTags.ADD_BUTTON).fetchSemanticsNode().boundsInRoot
        assertTrue(row.bottom <= button.top, "last row bottom ${row.bottom}, button top ${button.top}")
    }
}
