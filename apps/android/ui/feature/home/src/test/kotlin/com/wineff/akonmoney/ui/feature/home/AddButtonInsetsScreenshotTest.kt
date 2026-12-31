package com.wineff.akonmoney.ui.feature.home

import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.components.addbutton.TabFrame
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val GESTURE_BAR = 24.dp
private val SIDE_BAR = 48.dp

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class AddButtonInsetsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var view: View? = null

    @Test
    fun gestureNavigation() = capture("add-button-home-gesture-nav", Insets.of(0, 0, 0, px(GESTURE_BAR)))

    @Test
    @Config(qualifiers = "w800dp-h360dp-xhdpi")
    fun sideNavigationBarInLandscape() = capture("add-button-home-side-nav", Insets.of(0, 0, px(SIDE_BAR), 0))

    private fun capture(name: String, insets: Insets) {
        compose.setContent {
            val current = LocalView.current
            SideEffect { view = current }
            AkonTheme(themeMode = ThemeMode.Dark) {
                TabFrame(
                    selected = Route.Home,
                    onSelect = {},
                    barVisible = true,
                    dialOpen = false,
                    onAdd = {},
                    onDismissDial = {},
                    onOption = {},
                    modifier = Modifier.fillMaxSize(),
                ) {
                    HomeContent(
                        state = sampleState(),
                        pagerState = rememberPagerState(initialPage = HomePage.Pace.ordinal) { HomePage.entries.size },
                        actions = HomeActions(),
                        snackbarHostState = remember { SnackbarHostState() },
                    )
                }
            }
        }
        compose.waitForIdle()
        val target = checkNotNull(view)
        val all =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), insets)
                .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                .build()
        compose.runOnIdle { ViewCompat.dispatchApplyWindowInsets(target, all) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private fun px(value: Dp): Int = with(compose.density) { value.roundToPx() }
}
