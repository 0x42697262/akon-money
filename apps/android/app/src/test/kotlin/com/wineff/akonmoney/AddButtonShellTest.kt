package com.wineff.akonmoney

import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WAIT_MILLIS = 5_000L
private const val BUTTON_SIZE_DP = 56
private val TAB_TAGS = listOf(TestTags.NAV_HOME, TestTags.NAV_HISTORY, TestTags.NAV_INSIGHTS, TestTags.NAV_MORE)

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class AddButtonShellTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var controller: ActivityController<MainActivity>? = null

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    @Test
    fun theButtonShowsOnHomeAndHistoryOnly() {
        launch()
        assertButtonShown(true)
        open(TestTags.NAV_HISTORY)
        assertButtonShown(true)
        open(TestTags.NAV_INSIGHTS)
        assertButtonShown(false)
        open(TestTags.NAV_MORE)
        assertButtonShown(false)
        open(TestTags.NAV_HOME)
        assertButtonShown(true)
    }

    @Test
    fun theTabsKeepTheirPositionsWithAndWithoutTheButton() {
        launch()
        val withButton = tabBounds()
        open(TestTags.NAV_INSIGHTS)
        assertButtonShown(false)
        val withoutButton = tabBounds()
        assertEquals(withButton, withoutButton)
        val widths = withButton.map { it.width }.distinct()
        assertEquals(1, widths.size, "the four tabs share the width evenly: $withButton")
    }

    @Test
    fun theButtonIsCenteredRaisedAboveTheBarAndA56DpTarget() {
        launch()
        val button = compose.onNodeWithTag(TestTags.ADD_BUTTON).fetchSemanticsNode().boundsInRoot
        val home = compose.onNodeWithTag(TestTags.NAV_HOME).fetchSemanticsNode().boundsInRoot
        val more = compose.onNodeWithTag(TestTags.NAV_MORE).fetchSemanticsNode().boundsInRoot
        val density = compose.density
        with(density) {
            assertEquals(BUTTON_SIZE_DP.dp.toPx(), button.width, 1f)
            assertEquals(BUTTON_SIZE_DP.dp.toPx(), button.height, 1f)
        }
        assertEquals((home.left + more.right) / 2, button.center.x, 1f)
        val above = home.top - button.top
        assertTrue(above > button.height / 2 && above < button.height, "about two-thirds above the bar: $above")
        compose.onNodeWithTag(TestTags.ADD_BUTTON).assertContentDescriptionEquals(text(R.string.add_button_add))
    }

    @Test
    fun theButtonComesAfterTheContentAndBeforeTheTabs() {
        launch()
        val node = compose.onNodeWithTag(TestTags.ADD_BUTTON, useUnmergedTree = true).fetchSemanticsNode()
        val button = node.config.getOrNull(SemanticsProperties.TraversalIndex)
        val bar = groupIndexOf(TestTags.NAV_HOME)
        val contentTag =
            listOf(TestTags.HOME_EMPTY, TestTags.HOME_PAGER).first {
                compose.onAllNodesWithTag(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        val content = groupIndexOf(contentTag)
        assertTrue(button != null && content < button && button < bar, "content $content, button $button, tabs $bar")
    }

    @Test
    fun theSpeedDialIsClosedAfterRecreation() {
        launch(AddButtonStyle.SpeedDial)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_DIAL_SCAN)

        recreate()

        compose.waitForTag(TestTags.ADD_BUTTON)
        assertTrue(compose.onAllNodesWithTag(TestTags.ADD_DIAL_SCAN).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(TestTags.ADD_BUTTON).assertContentDescriptionEquals(text(R.string.add_button_add))
    }

    @Test
    fun theSheetOpensScanFromHistory() {
        launch()
        open(TestTags.NAV_HISTORY)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_CHOOSER)
        compose.onNodeWithTag(TestTags.ADD_SCAN).performClick()
        compose.waitForTag(TestTags.SCAN_SOURCE_CAMERA)
    }

    @Test
    fun theSheetOpensAddExpenseFromHistory() {
        launch()
        open(TestTags.NAV_HISTORY)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_CHOOSER)
        compose.onNodeWithTag(TestTags.ADD_CHOOSER_EXPENSE).performClick()
        compose.waitForTag(TestTags.ADD_SHEET)
    }

    @Test
    fun theSpeedDialOpensScan() {
        launch(AddButtonStyle.SpeedDial)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_DIAL_SCAN)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).assertContentDescriptionEquals(text(R.string.add_button_close))
        compose.onNodeWithTag(TestTags.ADD_DIAL_SCAN).assertIsFocused()
        assertTrue(compose.onAllNodesWithTag(TestTags.ADD_CHOOSER).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(TestTags.ADD_DIAL_SCAN).performClick()
        compose.waitForTag(TestTags.SCAN_SOURCE_CAMERA)
        compose.waitForGone(TestTags.ADD_DIAL_SCAN)
        assertTrue(compose.onAllNodesWithTag(TestTags.ADD_CHOOSER).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theSpeedDialOpensAddExpenseFromHistory() {
        launch(AddButtonStyle.SpeedDial)
        open(TestTags.NAV_HISTORY)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_DIAL_EXPENSE)
        compose.onNodeWithTag(TestTags.ADD_DIAL_EXPENSE).performClick()
        compose.waitForTag(TestTags.ADD_SHEET)
    }

    @Test
    fun backTheScrimAndTheCloseButtonCloseTheSpeedDial() {
        launch(AddButtonStyle.SpeedDial)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_DIAL_SCAN)
        pressBack()
        compose.waitForGone(TestTags.ADD_DIAL_SCAN)
        assertButtonShown(true)

        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_SCRIM)
        compose.onNodeWithTag(TestTags.ADD_SCRIM).performClick()
        compose.waitForGone(TestTags.ADD_DIAL_SCAN)

        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForTag(TestTags.ADD_DIAL_SCAN)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForGone(TestTags.ADD_DIAL_SCAN)
        compose.onNodeWithTag(TestTags.ADD_BUTTON).assertContentDescriptionEquals(text(R.string.add_button_add))
    }

    private fun launch(style: AddButtonStyle = AddButtonStyle.Sheet) {
        val container = ApplicationProvider.getApplicationContext<TestApplication>().container
        container.preferences.prefs.update { it.copy(addButtonStyle = style) }
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.waitForIdle()
        compose.waitForTag(TestTags.NAV_HOME)
    }

    private fun pressBack() {
        compose.runOnUiThread { checkNotNull(controller).get().onBackPressedDispatcher.onBackPressed() }
    }

    private fun open(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun assertButtonShown(shown: Boolean) {
        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.ADD_BUTTON).fetchSemanticsNodes().isNotEmpty() == shown
        }
    }

    private fun tabBounds(): List<Rect> = TAB_TAGS.map { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }

    private fun groupIndexOf(tag: String): Float {
        var node: SemanticsNode? = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        while (node != null) {
            if (node.config.getOrNull(SemanticsProperties.IsTraversalGroup) == true) {
                return node.config.getOrNull(SemanticsProperties.TraversalIndex) ?: 0f
            }
            node = node.parent
        }
        return 0f
    }

    private fun recreate() {
        val current = checkNotNull(controller)
        val saved = Bundle()
        current.pause().stop().saveInstanceState(saved).destroy()
        val out = Parcel.obtain()
        val bytes =
            try {
                out.writeBundle(saved)
                out.marshall()
            } finally {
                out.recycle()
            }
        val input = Parcel.obtain()
        val restored =
            try {
                input.unmarshall(bytes, 0, bytes.size)
                input.setDataPosition(0)
                checkNotNull(input.readBundle(MainActivity::class.java.classLoader))
            } finally {
                input.recycle()
            }
        controller = Robolectric.buildActivity(MainActivity::class.java).setup(restored)
        compose.waitForIdle()
    }

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<TestApplication>().getString(id)

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(WAIT_MILLIS) {
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ComposeTestRule.waitForGone(tag: String) = waitUntil(WAIT_MILLIS) {
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
    }
}
