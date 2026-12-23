package com.wineff.akonmoney.ui.feature.editor

import android.content.Context
import android.view.View
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.editor.add.AddActions
import com.wineff.akonmoney.ui.feature.editor.add.AddContent
import com.wineff.akonmoney.ui.feature.editor.edit.EditActions
import com.wineff.akonmoney.ui.feature.editor.edit.EditContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private const val KEYBOARD_PX = 800

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class KeyboardInsetsTest {
    @get:Rule
    val compose = createComposeRule()

    private var hostView: View? = null

    @Test
    fun theFocusedEditNoteStaysAboveTheKeyboard() {
        compose.setContent {
            AkonTheme {
                CaptureView()
                EditContent(
                    state = s4State(showIds = true),
                    actions = EditActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
        compose.onNodeWithTag(TestTags.EDIT_NOTE).performClick()
        val keyboardTop = showKeyboard()
        assertAbove(compose.onNodeWithTag(TestTags.EDIT_NOTE).getBoundsInRoot().bottom, keyboardTop)
    }

    @Test
    fun theAddSheetNoteAndTagsStayAboveTheKeyboard() {
        compose.setContent {
            AkonTheme {
                AdaptiveSheet(onDismissRequest = {}) {
                    CaptureView()
                    AddContent(state = s3State(), actions = AddActions())
                }
            }
        }
        compose.onNodeWithTag(TestTags.ADD_NOTE, useUnmergedTree = true).performClick()
        val keyboardTop = showKeyboard()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tags = compose.onNodeWithText(context.getString(R.string.editor_tags_most_used), useUnmergedTree = true)
        assertAbove(
            compose.onNodeWithTag(TestTags.ADD_NOTE, useUnmergedTree = true).getBoundsInRoot().bottom,
            keyboardTop,
        )
        assertAbove(tags.getBoundsInRoot().bottom, keyboardTop)
    }

    @Composable
    private fun CaptureView() {
        val view = LocalView.current
        SideEffect { hostView = view }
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

internal fun View.dispatchKeyboard(heightPx: Int) {
    val insets =
        WindowInsetsCompat
            .Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, heightPx))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
    ViewCompat.dispatchApplyWindowInsets(this, insets)
}
