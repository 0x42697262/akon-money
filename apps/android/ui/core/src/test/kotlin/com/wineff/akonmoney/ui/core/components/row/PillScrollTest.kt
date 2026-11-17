package com.wineff.akonmoney.ui.core.components.row

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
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
private val ROW_REACH = 300.dp

private val MANY_TAGS =
    (1..TAG_COUNT).map { Tag(it.toLong(), "Long tag name $it", "#30B0C7", "Other", false) }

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
