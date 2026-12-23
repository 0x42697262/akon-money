package com.wineff.akonmoney.ui.feature.history

import android.view.View
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private const val KEYBOARD_PX = 800
private const val LAST_ITEM_ID = 7L
private const val SCROLL_TO_END = 100_000f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class KeyboardInsetsTest {
    @get:Rule
    val compose = createComposeRule()

    private var hostView: View? = null

    @Test
    fun searchResultsScrollToTheirLastRowAboveTheKeyboard() {
        compose.setContent {
            AkonTheme {
                val view = LocalView.current
                SideEffect { hostView = view }
                HistoryContent(
                    state = sampleState(HistoryFilter(search = "")),
                    pagerState = rememberPagerState { HistoryPage.entries.size },
                    listState = rememberLazyListState(),
                    actions = HistoryActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
        compose.waitForIdle()
        val view = checkNotNull(hostView)
        compose.runOnIdle { view.dispatchKeyboard(KEYBOARD_PX) }
        compose.waitForIdle()
        val keyboardTop = with(compose.density) { (view.height - KEYBOARD_PX).toDp() }
        val last = hasTestTag(TestTags.EXPENSE_ROW_PREFIX + LAST_ITEM_ID)
        compose.onNodeWithTag(TestTags.HISTORY_LIST).performSemanticsAction(SemanticsActions.ScrollBy) {
            it(0f, SCROLL_TO_END)
        }
        compose.waitForIdle()
        val bottom = compose.onNode(last).getBoundsInRoot().bottom
        assertTrue(bottom <= keyboardTop, "bottom $bottom is below the keyboard top $keyboardTop")
    }
}

private fun View.dispatchKeyboard(heightPx: Int) {
    val insets =
        WindowInsetsCompat
            .Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, heightPx))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
    ViewCompat.dispatchApplyWindowInsets(this, insets)
}
