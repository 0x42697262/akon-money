package com.wineff.akonmoney

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.navigator.Navigator
import com.wineff.akonmoney.shell.AppRouteNavigator
import com.wineff.akonmoney.shell.TabsScreen
import com.wineff.akonmoney.ui.core.navigation.Route
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class NestedFlowNavigationTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `finishing recovery opened from sign in pops back to the sync page`() {
        lateinit var stack: Navigator
        compose.setContent { Navigator(screen = TabsScreen) { navigator -> stack = navigator } }
        compose.waitForIdle()
        val routes = AppRouteNavigator(stack, mutableStateOf(Route.More), mutableStateOf(null), FakeDebugLog()) {}

        compose.runOnUiThread {
            routes.navigate(Route.Sync)
            routes.navigate(Route.SyncSignIn("juan"))
            routes.navigate(Route.SyncRecover("juan"))
        }
        val sync = stack.items[1]
        compose.runOnUiThread { routes.backTo(Route.Sync) }
        compose.waitForIdle()

        assertEquals(listOf(TabsScreen, sync), stack.items)
    }

    @Test
    fun `a route that is not on the stack falls back to one step back`() {
        lateinit var stack: Navigator
        compose.setContent { Navigator(screen = TabsScreen) { navigator -> stack = navigator } }
        compose.waitForIdle()
        val routes = AppRouteNavigator(stack, mutableStateOf(Route.More), mutableStateOf(null), FakeDebugLog()) {}

        compose.runOnUiThread {
            routes.navigate(Route.SyncSignIn("juan"))
            routes.navigate(Route.SyncRecover("juan"))
            routes.backTo(Route.Sync)
        }
        compose.waitForIdle()

        assertEquals(2, stack.items.size)
    }
}
