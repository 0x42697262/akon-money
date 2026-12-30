package com.wineff.akonmoney

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.shell.SheetStores
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TIMEOUT_MILLIS = 5_000L

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class AddChooserFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var controller: ActivityController<MainActivity>? = null

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    @Test
    fun homePlusOpensTheAddChooserAndAddExpenseOpensQuickAdd() {
        launch()
        compose.waitForTag(TestTags.HOME_ADD_FAB)
        compose.onNodeWithTag(TestTags.HOME_ADD_FAB).performClick()
        compose.waitForTag(TestTags.ADD_CHOOSER)
        assertTrue(
            compose.onAllNodesWithTag(TestTags.ADD_SHEET, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )

        compose.onNodeWithTag(TestTags.ADD_CHOOSER_EXPENSE).performClick()

        compose.waitForTag(TestTags.ADD_SHEET)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.ADD_CHOOSER, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun addExpenseFromTheChooserReleasesTheChooserSheetStore() {
        launch()
        compose.waitForTag(TestTags.HOME_ADD_FAB)
        compose.onNodeWithTag(TestTags.HOME_ADD_FAB).performClick()
        compose.waitForTag(TestTags.ADD_CHOOSER)
        compose.onNodeWithTag(TestTags.ADD_CHOOSER_EXPENSE).performClick()
        compose.waitForTag(TestTags.ADD_SHEET)
        compose.waitForIdle()

        val stores = ViewModelProvider(checkNotNull(controller).get())[SheetStores::class.java]
        assertEquals(1, stores.open, "only the quick Add sheet holds a store")
    }

    private fun launch() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.waitForIdle()
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }
}
