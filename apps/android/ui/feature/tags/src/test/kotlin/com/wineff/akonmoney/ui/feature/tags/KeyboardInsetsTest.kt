package com.wineff.akonmoney.ui.feature.tags

import android.view.View
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private const val KEYBOARD_PX = 600
private const val SCROLL_TO_END = 100_000f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class KeyboardInsetsTest {
    @get:Rule
    val compose = createComposeRule()

    private var hostView: View? = null

    @Test
    fun searchingTagsKeepsTheLastRowReachableAboveTheKeyboard() {
        val state = sampleState().copy(search = "")
        compose.setContent {
            AkonTheme {
                val view = LocalView.current
                SideEffect { hostView = view }
                TagsContent(
                    state = state,
                    actions = TagsActions(),
                    snackbarHostState = remember {
                        SnackbarHostState()
                    },
                )
            }
        }
        val keyboardTop = showKeyboard()
        val last = hasTestTag(TestTags.TAGS_ROW_PREFIX + state.sections.last().rows.last().tag.id)
        compose.onNodeWithTag(TestTags.TAGS_LIST).performSemanticsAction(SemanticsActions.ScrollBy) {
            it(0f, SCROLL_TO_END)
        }
        compose.waitForIdle()
        assertAbove(compose.onNode(last).getBoundsInRoot().bottom, keyboardTop)
    }

    @Test
    fun theIconPickerSheetShrinksItsGridAboveTheKeyboard() {
        compose.setContent {
            AkonTheme {
                AdaptiveSheet(onDismissRequest = {}) {
                    val view = LocalView.current
                    SideEffect { hostView = view }
                    IconPickerContent(
                        form = COFFEE_FORM,
                        picker = IconPickerState(group = IconGroup.Food),
                        table = SYMBOLS,
                        actions = TagsActions(),
                    )
                }
            }
        }
        val keyboardTop = showKeyboard()
        val count = compose.onNodeWithTag(TestTags.ICON_PICKER_COUNT, useUnmergedTree = true)
        assertAbove(count.getBoundsInRoot().bottom, keyboardTop)
    }

    private fun showKeyboard(): Dp {
        compose.waitForIdle()
        val view = checkNotNull(hostView)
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
