package com.wineff.akonmoney.ui.feature.editor

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.editor.add.AddChooserFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class AddChooserBackTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var dismissed = 0
    private val routes = mutableListOf<Route>()
    private val navigator =
        object : RouteNavigator {
            override fun navigate(route: Route) {
                routes += route
            }

            override fun back() = Unit
        }

    @Test
    fun backOnTheSourceStepOpenedFromTheSpeedDialClosesTheSheet() {
        show(startWithSource = true)
        assertTrue(present(TestTags.SCAN_SOURCE_CAMERA))

        pressBack()

        assertEquals(1, dismissed)
        assertTrue(!present(TestTags.ADD_CHOOSER), "Back fell back to the chooser")
    }

    @Test
    fun backOnTheSourceStepOpenedFromTheChooserReturnsToTheChooser() {
        show(startWithSource = false)
        compose.onNodeWithTag(TestTags.ADD_SCAN).performClick()
        compose.waitForIdle()
        assertTrue(present(TestTags.SCAN_SOURCE_CAMERA))

        pressBack()

        assertEquals(0, dismissed)
        assertTrue(present(TestTags.ADD_CHOOSER))
        assertEquals(emptyList(), routes)
    }

    private fun show(startWithSource: Boolean) {
        compose.setContent {
            AkonTheme {
                CompositionLocalProvider(LocalRouteNavigator provides navigator) {
                    AddChooserFlow(onDismiss = { dismissed += 1 }, startWithSource = startWithSource)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun present(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
}
