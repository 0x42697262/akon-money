package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

private const val ROW = "row"
private const val FLING_MILLIS = 40L
private const val SLOW_MILLIS = 600L
private const val SHORT_FRACTION = 0.35f
private const val LONG_FRACTION = 0.75f
private const val START_FRACTION = 0.9f
private const val VERTICAL_REACH = 6f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp")
class SwipeToDeleteBoxTest {
    @get:Rule
    val compose = createComposeRule()

    private var deleted = 0

    private fun show(swipe: SwipeDelete = SwipeDelete.Left) {
        compose.setContent {
            SwipeToDeleteBox(
                onDelete = { deleted++ },
                modifier = Modifier.fillMaxWidth().height(64.dp).testTag(ROW),
                swipe = swipe,
            ) { Text(ROW) }
        }
    }

    private fun drag(fraction: Float, millis: Long, toLeft: Boolean = true) {
        compose.onNodeWithTag(ROW).performTouchInput {
            val startX = if (toLeft) width * START_FRACTION else width * (1f - START_FRACTION)
            val distance = width * fraction * if (toLeft) -1f else 1f
            swipe(Offset(startX, centerY), Offset(startX + distance, centerY), millis)
        }
        compose.waitForIdle()
    }

    @Test
    fun aFastShortFlingDoesNotDelete() {
        show()
        drag(SHORT_FRACTION, FLING_MILLIS)
        assertEquals(0, deleted)
    }

    @Test
    fun aLongDeliberateSwipeDeletes() {
        show()
        drag(LONG_FRACTION, SLOW_MILLIS)
        assertEquals(1, deleted)
    }

    @Test
    fun theOtherDirectionNeverDeletes() {
        show()
        drag(LONG_FRACTION, SLOW_MILLIS, toLeft = false)
        assertEquals(0, deleted)
    }

    @Test
    fun theConfiguredDirectionIsKept() {
        show(SwipeDelete.Right)
        drag(LONG_FRACTION, SLOW_MILLIS, toLeft = false)
        assertEquals(1, deleted)
    }

    @Test
    fun aVerticalDragNeverDeletes() {
        show()
        compose.onNodeWithTag(ROW).performTouchInput {
            swipe(
                Offset(width * START_FRACTION, top),
                Offset(width * SHORT_FRACTION * 2, bottom * VERTICAL_REACH),
                SLOW_MILLIS,
            )
        }
        compose.waitForIdle()
        assertEquals(0, deleted)
    }
}
