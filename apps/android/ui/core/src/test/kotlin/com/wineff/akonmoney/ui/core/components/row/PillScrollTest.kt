package com.wineff.akonmoney.ui.core.components.row

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.SwipeToDeleteBox
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROW = "row"
private const val SLOW_MILLIS = 600L
private const val START_FRACTION = 0.9f
private const val PILL_START_FRACTION = 0.95f
private const val LONG_FRACTION = 0.75f
private const val TAG_COUNT = 9
private const val FAST_MILLIS = 40L
private const val FAR_START_FRACTION = 0.98f
private const val FAR_END_FRACTION = 0.02f
private const val DRAG_REPEATS = 3
private const val FEW_TAG_COUNT = 4
private const val PAGE_COUNT = 3
private const val MIDDLE_PAGE = 1
private val ROW_REACH = 300.dp

private val MANY_TAGS =
    (1..TAG_COUNT).map { Tag(it.toLong(), "Long tag name $it", "#30B0C7", "Other", false) }

private val FEW_TAGS =
    (1..FEW_TAG_COUNT).map { Tag(it.toLong(), "Long tag name $it", "#30B0C7", "Other", false) }

private val ONE_TAG = listOf(Tag(1, "Food", "#30B0C7", "Other", false))

private fun TouchInjectionScope.dragLeft(millis: Long) {
    swipe(
        Offset(width * FAR_START_FRACTION, centerY),
        Offset(width * FAR_END_FRACTION, centerY),
        millis,
    )
}

private fun TouchInjectionScope.dragRight(millis: Long) {
    swipe(
        Offset(width * FAR_END_FRACTION, centerY),
        Offset(width * FAR_START_FRACTION, centerY),
        millis,
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp")
class PillScrollTest {
    @get:Rule
    val compose = createComposeRule()

    private var deleted = 0

    private fun show() {
        compose.setContent {
            AkonTheme {
                SwipeToDeleteBox(
                    onDelete = { deleted++ },
                    modifier = Modifier.fillMaxWidth().testTag(ROW),
                    swipe = SwipeDelete.Left,
                ) {
                    ExpenseListRow(
                        data = ExpenseRowData(1, "Weekly restock", MANY_TAGS, "₱2,370", "18:42", isTransfer = false),
                    )
                }
            }
        }
    }

    private lateinit var pager: PagerState

    private fun showInPager(tags: List<Tag>, swipe: SwipeDelete) {
        compose.setContent {
            AkonTheme {
                pager = rememberPagerState(initialPage = MIDDLE_PAGE) { PAGE_COUNT }
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (page == MIDDLE_PAGE) {
                            SwipeToDeleteBox(
                                onDelete = { deleted++ },
                                modifier = Modifier.fillMaxWidth().testTag(ROW),
                                swipe = swipe,
                            ) {
                                ExpenseListRow(
                                    data = ExpenseRowData(
                                        1,
                                        "Weekly restock",
                                        tags,
                                        "₱2,370",
                                        "18:42",
                                        isTransfer = false,
                                    ),
                                )
                            }
                        } else {
                            Text(text = "Page $page")
                        }
                    }
                }
            }
        }
    }

    private fun pillRange() = compose
        .onNodeWithTag(TestTags.ROW_PILLS, useUnmergedTree = true)
        .fetchSemanticsNode()
        .config[SemanticsProperties.HorizontalScrollAxisRange]

    private fun dragPills(gesture: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag(TestTags.ROW_PILLS, useUnmergedTree = true).performTouchInput(gesture)
        compose.waitForIdle()
    }

    private fun dragPillsKeepingPage(gesture: TouchInjectionScope.() -> Unit) {
        dragPills(gesture)
        assertEquals(MIDDLE_PAGE, pager.currentPage)
        assertEquals(0, deleted)
    }

    @Test
    fun draggingOverflowingPillsPastTheirEndNeverChangesThePageOrDeletes() {
        showInPager(FEW_TAGS, SwipeDelete.Left)
        repeat(DRAG_REPEATS) { dragPillsKeepingPage { dragLeft(SLOW_MILLIS) } }
        assertEquals(pillRange().maxValue(), pillRange().value())
        repeat(DRAG_REPEATS) { dragPillsKeepingPage { dragRight(SLOW_MILLIS) } }
        assertEquals(0f, pillRange().value())
    }

    @Test
    fun flingingOverflowingPillsPastTheirEndNeverChangesThePageOrDeletes() {
        showInPager(FEW_TAGS, SwipeDelete.Right)
        repeat(DRAG_REPEATS) { dragPillsKeepingPage { dragLeft(FAST_MILLIS) } }
        assertEquals(pillRange().maxValue(), pillRange().value())
        repeat(DRAG_REPEATS) { dragPillsKeepingPage { dragRight(FAST_MILLIS) } }
        assertEquals(0f, pillRange().value())
    }

    @Test
    fun draggingPillsThatFitStillChangesThePage() {
        showInPager(ONE_TAG, SwipeDelete.Off)
        assertEquals(0f, pillRange().maxValue())
        dragPills { dragLeft(SLOW_MILLIS) }
        assertEquals(MIDDLE_PAGE + 1, pager.currentPage)
    }

    @Test
    fun aHorizontalDragOnOverflowingPillsScrollsThemInsteadOfDeleting() {
        show()
        compose.onNodeWithTag(TestTags.ROW_PILLS, useUnmergedTree = true).performTouchInput {
            val startX = width * PILL_START_FRACTION
            swipe(Offset(startX, centerY), Offset(startX - ROW_REACH.toPx(), centerY), SLOW_MILLIS)
        }
        compose.waitForIdle()
        assertEquals(0, deleted)
        val range =
            compose
                .onNodeWithTag(TestTags.ROW_PILLS, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(range.value() > 0f)
    }

    @Test
    fun aDragElsewhereOnTheRowStillDeletes() {
        show()
        compose.onNodeWithTag(ROW).performTouchInput {
            val startX = width * START_FRACTION
            swipe(Offset(startX, centerY), Offset(startX - width * LONG_FRACTION, centerY), SLOW_MILLIS)
        }
        compose.waitForIdle()
        assertEquals(1, deleted)
    }
}
