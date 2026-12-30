package com.wineff.akonmoney.ui.feature.editor

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.testing.textOverflows
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.editor.add.AddActions
import com.wineff.akonmoney.ui.feature.editor.add.AddContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val LARGE_TEXT_SCALE = 2f
private val SAVE_LABEL_MIN_INSET = 6.dp
private val NOTE_COUNTER_MIN_INSET = 4.dp
private const val NOTE_FIELD = "note_field"
private const val TYPED_NOTE_LENGTH = 14

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-xhdpi", fontScale = LARGE_TEXT_SCALE)
class LargeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `the Save key label stays on one line at 200 percent text`() {
        composeRule.setContent { AkonTheme { AddContent(state = s3State(), actions = AddActions()) } }

        val save = composeRule.onNodeWithText(resources.getString(R.string.editor_save), useUnmergedTree = true)
        assertFalse(save.textOverflows(singleLine = true), "the Save label wraps or is clipped")
    }

    @Test
    fun `the Save key label keeps clear of the key edges at 200 percent text`() {
        composeRule.setContent { AkonTheme { AddContent(state = s3State(), actions = AddActions()) } }

        val key = composeRule.onNodeWithTag(TestTags.ADD_SAVE).getBoundsInRoot()
        val label =
            composeRule.onNodeWithText(resources.getString(R.string.editor_save), useUnmergedTree = true)
                .getBoundsInRoot()
        val insets = listOf(label.left - key.left, key.right - label.right)
        assertTrue(insets.all { it >= SAVE_LABEL_MIN_INSET }, "the Save label insets are $insets")
    }

    @Test
    fun `the note counter keeps clear of the field border at 200 percent text`() {
        composeRule.setContent {
            AkonTheme {
                NoteField(
                    note = "x".repeat(TYPED_NOTE_LENGTH),
                    onNote = {},
                    modifier = Modifier.fillMaxWidth().testTag(NOTE_FIELD),
                    label = resources.getString(R.string.edit_note),
                )
            }
        }

        val field = composeRule.onNodeWithTag(NOTE_FIELD).getBoundsInRoot()
        val counter = composeRule.onNodeWithTag(TestTags.NOTE_COUNTER, useUnmergedTree = true).getBoundsInRoot()
        val inset = field.right - counter.right
        assertTrue(inset >= NOTE_COUNTER_MIN_INSET, "the note counter is $inset from the field border")
    }
}
