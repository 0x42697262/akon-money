package com.wineff.akonmoney.ui.core.components.row

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.test.assertTrue

private const val ROW = "row"
private const val TOLERANCE_PX = 1f
private val EATING_OUT = Tag(3, "Eating Out", "#FF9500", "Food", false)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class RowAlignmentTest {
    @get:Rule
    val compose = createComposeRule()

    private fun assertCentered(appearance: RowAppearance, note: String) {
        compose.setContent {
            AkonTheme {
                ExpenseListRow(
                    data = ExpenseRowData(1, note, listOf(EATING_OUT), "₱1,128.75", "19:42", isTransfer = false),
                    modifier = Modifier.fillMaxWidth().testTag(ROW),
                    appearance = appearance,
                )
            }
        }
        val row = compose.onNodeWithTag(ROW).fetchSemanticsNode().boundsInRoot.center.y
        listOf(TestTags.ROW_CIRCLE, TestTags.ROW_AMOUNT).forEach { tag ->
            val center = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.y
            assertTrue(abs(center - row) <= TOLERANCE_PX, "$tag center $center vs row $row")
        }
    }

    @Test
    fun theIconCircleAndAmountColumnAreCenteredOnTheWholeRow() = assertCentered(RowAppearance(), "Dinner date, Samgyup")

    @Test
    fun theyStayCenteredWithoutANoteLine() = assertCentered(RowAppearance(emptyNote = EmptyNoteMode.Empty), "")
}
