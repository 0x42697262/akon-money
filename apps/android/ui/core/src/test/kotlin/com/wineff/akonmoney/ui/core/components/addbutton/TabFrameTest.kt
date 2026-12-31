package com.wineff.akonmoney.ui.core.components.addbutton

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.Route
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val CONTENT = "frame_content"
private val INDICATOR_WIDTH = 56.dp
private val INDICATOR_HEIGHT = 32.dp
private val INDICATOR_TOP = 12.dp
private val PILL_CLEARANCE = 4.dp
private val SIDE_BAR = 48.dp
private val GESTURE_BAR = 24.dp
private const val EDGE_PROBE_PX = 3
private const val COLOR_TOLERANCE = 0.02f

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class TabFrameTest {
    @get:Rule
    val compose = createComposeRule()

    private var view: View? = null

    @Test
    fun theButtonsOwnNodeIsReadAfterTheContentAndBeforeTheTabs() {
        show(mutableStateOf(Route.Home), mutableStateOf(false))
        val button = compose.onNodeWithTag(TestTags.ADD_BUTTON, useUnmergedTree = true).fetchSemanticsNode()
        val own = assertNotNull(button.config.getOrNull(SemanticsProperties.TraversalIndex), "the button's own index")
        val content = groupIndexOf(CONTENT)
        val tabs = groupIndexOf(TestTags.NAV_HOME)
        assertTrue(content < own && own < tabs, "content $content, button $own, tabs $tabs")
    }

    @Test
    fun theOpenSpeedDialHidesTheContentAndTheTabsFromAccessibility() {
        val open = mutableStateOf(true)
        show(mutableStateOf(Route.Home), open)
        assertTrue(present(TestTags.ADD_DIAL_SCAN))
        assertTrue(!reachable(CONTENT), "the content behind the scrim is reachable")
        assertTrue(!reachable(TestTags.NAV_HOME), "the tabs behind the scrim are reachable")
        compose.runOnIdle { open.value = false }
        compose.waitForIdle()
        assertTrue(reachable(CONTENT))
        assertTrue(reachable(TestTags.NAV_HOME))
    }

    @Test
    fun anotherTabClosesTheSpeedDial() {
        val selected = mutableStateOf<Route>(Route.Home)
        compose.setContent {
            val dial = rememberAddDialState(selected.value, barVisible = true)
            TabFrame(
                selected = selected.value,
                onSelect = { selected.value = it },
                barVisible = true,
                dialOpen = dial.open,
                onAdd = { dial.open = true },
                onDismissDial = { dial.open = false },
                onOption = {},
                modifier = Modifier.fillMaxSize(),
            ) { Text(text = CONTENT, modifier = Modifier.testTag(CONTENT)) }
        }
        compose.onNodeWithTag(TestTags.ADD_BUTTON).performClick()
        compose.waitForIdle()
        assertTrue(present(TestTags.ADD_DIAL_SCAN))
        compose.runOnIdle { selected.value = Route.Insights }
        compose.waitForIdle()
        compose.runOnIdle { selected.value = Route.Home }
        compose.waitForIdle()
        assertTrue(!present(TestTags.ADD_DIAL_SCAN), "the dial came back after a tab change")
    }

    @Test
    fun theSelectedHistoryPillClearsTheNotch() = assertPillClears(Route.History, TestTags.NAV_HISTORY)

    @Test
    fun theSelectedHomePillClearsTheNotch() = assertPillClears(Route.Home, TestTags.NAV_HOME)

    @Test
    @Config(qualifiers = "w320dp-h740dp-xhdpi")
    fun theSelectedHistoryPillClearsTheNotchOnANarrowPhone() = assertPillClears(Route.History, TestTags.NAV_HISTORY)

    @Test
    @Config(qualifiers = "w800dp-h360dp-xhdpi")
    fun theButtonAndTheNotchCenterOnTheTabsBesideASideNavigationBar() {
        show(mutableStateOf(Route.Home), mutableStateOf(false))
        dispatchNavigationBars(Insets.of(0, 0, px(SIDE_BAR), 0))
        val home = bounds(TestTags.NAV_HOME)
        val more = bounds(TestTags.NAV_MORE)
        val tabsCenter = (home.left + more.right) / 2
        val button = bounds(TestTags.ADD_BUTTON)
        val rootWidth = compose.onRoot().fetchSemanticsNode().size.width
        assertTrue(abs(rootWidth / 2f - tabsCenter) > px(SIDE_BAR) / 4f, "the side inset moved the tabs")
        assertEquals(tabsCenter, button.center.x, 1f, "button center")
        assertEquals(tabsCenter, notchCenterX(home.top.toInt()), 2f, "notch center")
    }

    @Test
    fun theButtonStaysOnTheBarTopWithAGestureNavigationInset() {
        show(mutableStateOf(Route.Home), mutableStateOf(false))
        val before = bounds(TestTags.ADD_BUTTON).top - bounds(TestTags.NAV_HOME).top
        dispatchNavigationBars(Insets.of(0, 0, 0, px(GESTURE_BAR)))
        val home = bounds(TestTags.NAV_HOME)
        val rootHeight = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue(rootHeight - home.bottom >= px(GESTURE_BAR) - 1, "the tabs sit above the gesture inset")
        assertEquals(before, bounds(TestTags.ADD_BUTTON).top - home.top, 1f)
    }

    private fun assertPillClears(route: Route, tabTag: String) {
        show(mutableStateOf(route), mutableStateOf(false))
        val tab = bounds(tabTag)
        val notch = bounds(TestTags.ADD_BUTTON).center
        val radius = INDICATOR_HEIGHT.toPx() / 2
        val arcOffset = INDICATOR_WIDTH.toPx() / 2 - radius
        val arcY = tab.top + INDICATOR_TOP.toPx() + radius
        val nearestX = notch.x.coerceIn(tab.center.x - arcOffset, tab.center.x + arcOffset)
        val gap = hypot(notch.x - nearestX, notch.y - arcY) - radius - AddButtonDimens.NotchRadius.toPx()
        assertTrue(gap >= PILL_CLEARANCE.toPx() - 1, "the pill is ${gap / compose.density.density} dp from the notch")
    }

    private fun show(selected: MutableState<Route>, open: MutableState<Boolean>) {
        compose.setContent {
            val current = LocalView.current
            SideEffect { view = current }
            TabFrame(
                selected = selected.value,
                onSelect = { selected.value = it },
                barVisible = true,
                dialOpen = open.value,
                onAdd = { open.value = true },
                onDismissDial = { open.value = false },
                onOption = {},
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Text(text = CONTENT, modifier = Modifier.testTag(CONTENT))
                }
            }
        }
        compose.waitForIdle()
    }

    private fun dispatchNavigationBars(insets: Insets) {
        val target = checkNotNull(view)
        val all =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), insets)
                .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                .build()
        compose.runOnIdle { ViewCompat.dispatchApplyWindowInsets(target, all) }
        compose.waitForIdle()
    }

    private fun notchCenterX(barTop: Int): Float {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val row = barTop + EDGE_PROBE_PX
        val bar = pixels[EDGE_PROBE_PX, row]
        val off =
            (0 until pixels.width).filter { x ->
                val color = pixels[x, row]
                abs(color.red - bar.red) + abs(color.green - bar.green) + abs(color.blue - bar.blue) > COLOR_TOLERANCE
            }
        return (off.first() + off.last()) / 2f
    }

    private fun present(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun reachable(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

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

    private fun Dp.toPx(): Float = with(compose.density) { toPx() }

    private fun px(value: Dp): Int = with(compose.density) { value.roundToPx() }
}
