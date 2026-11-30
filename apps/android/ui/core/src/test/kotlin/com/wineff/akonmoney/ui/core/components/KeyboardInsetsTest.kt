package com.wineff.akonmoney.ui.core.components

import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private const val KEYBOARD_PX = 600
private const val TAG_COUNT = 30L
private const val SHEET_BODY = "sheet_body"
private const val LAST_LINE = "last_line"
private val TAGS = (1L..TAG_COUNT).map { Tag(it, "Tag $it", "#FF9500", "Food", false) }

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class KeyboardInsetsTest {
    @get:Rule
    val compose = createComposeRule()

    private var sheetView: View? = null

    @Test
    fun theSheetWindowLetsComposeHandleTheKeyboardInsteadOfPanning() {
        compose.setContent {
            AdaptiveSheet(onDismissRequest = {}) {
                val view = LocalView.current
                SideEffect { sheetView = view }
                Text(text = SHEET_BODY, modifier = Modifier.testTag(SHEET_BODY))
            }
        }
        compose.waitForIdle()
        val window = (sheetView?.parent as DialogWindowProvider).window
        val adjust = window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
        assertTrue(
            adjust == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING ||
                adjust == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            "soft input adjust mode was $adjust",
        )
    }

    @Test
    fun theTagPickerSheetEndsAboveTheKeyboardAndScrollsToItsLastTag() {
        compose.setContent {
            AdaptiveSheet(onDismissRequest = {}) {
                val view = LocalView.current
                SideEffect { sheetView = view }
                TagPickerContent(
                    title = SHEET_BODY,
                    groups = listOf(TagGroup("Food", TAGS)),
                    state = TagPickerState(emptyList(), query = "tag"),
                    actions = TagPickerActions(),
                )
            }
        }
        val keyboardTop = showKeyboard()
        assertAbove(
            compose.onNodeWithTag(TestTags.TAG_PICKER, useUnmergedTree = true).getBoundsInRoot().bottom,
            keyboardTop,
        )
        val last = hasTestTag(TestTags.TAG_PICKER_ROW_PREFIX + TAGS.last().id)
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToNode(last)
        compose.onNode(last, useUnmergedTree = true).assertIsDisplayed()
        assertAbove(compose.onNode(last, useUnmergedTree = true).getBoundsInRoot().bottom, keyboardTop)
    }

    @Test
    fun aSheetListKeepsItsLastLineReachableAboveTheKeyboard() {
        compose.setContent {
            AdaptiveSheet(onDismissRequest = {}) {
                val view = LocalView.current
                SideEffect { sheetView = view }
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(TAGS) { Text(text = it.name, modifier = Modifier.testTag(it.name)) }
                    item { Text(text = LAST_LINE, modifier = Modifier.testTag(LAST_LINE)) }
                }
            }
        }
        val keyboardTop = showKeyboard()
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToNode(hasTestTag(LAST_LINE))
        assertAbove(compose.onNodeWithTag(LAST_LINE, useUnmergedTree = true).getBoundsInRoot().bottom, keyboardTop)
    }

    private fun showKeyboard(): Dp {
        compose.waitForIdle()
        val view = checkNotNull(sheetView)
        compose.runOnIdle { view.dispatchKeyboard(KEYBOARD_PX) }
        compose.waitForIdle()
        return with(compose.density) { (view.height - KEYBOARD_PX).toDp() }
    }
}

private fun assertAbove(bottom: Dp, keyboardTop: Dp) =
    assertTrue(bottom <= keyboardTop, "bottom $bottom is below the keyboard top $keyboardTop")

private fun View.dispatchKeyboard(heightPx: Int) {
    val insets =
        WindowInsetsCompat
            .Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, heightPx))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
    ViewCompat.dispatchApplyWindowInsets(this, insets)
}
