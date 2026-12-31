package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.components.AdaptiveSheetContent
import com.wineff.akonmoney.ui.core.components.addbutton.AddChooserContent
import com.wineff.akonmoney.ui.core.components.addbutton.TabFrame
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val FRAME_LARGE_TEXT_SCALE = 2f

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class AddButtonScreenshotTest {
    @Test
    fun homeLight() = capture("add-button-home-light", ThemeMode.Light)

    @Test
    fun homeDark() = capture("add-button-home-dark", ThemeMode.Dark)

    @Test
    @Config(fontScale = FRAME_LARGE_TEXT_SCALE)
    fun homeLargeText() = capture("add-button-home-font-200", ThemeMode.Dark)

    @Test
    fun homeRightToLeft() = capture("add-button-home-rtl", ThemeMode.Dark, direction = LayoutDirection.Rtl)

    @Test
    fun speedDialDark() = capture("add-button-speed-dial-dark", ThemeMode.Dark, dialOpen = true)

    @Test
    fun speedDialLight() = capture("add-button-speed-dial-light", ThemeMode.Light, dialOpen = true)

    @Test
    fun sheetOpenLight() = capture("add-button-sheet-open-light", ThemeMode.Light, sheetOpen = true)

    @Test
    fun sheetOpenDark() = capture("add-button-sheet-open-dark", ThemeMode.Dark, sheetOpen = true)

    private fun capture(
        name: String,
        theme: ThemeMode,
        dialOpen: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
        sheetOpen: Boolean = false,
    ) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Frame(dialOpen)
                        if (sheetOpen) {
                            AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {
                            }) {
                                AddChooserContent(onScan = {}, onAddExpense = {})
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Frame(dialOpen: Boolean) {
        TabFrame(
            selected = Route.Home,
            onSelect = {},
            barVisible = true,
            dialOpen = dialOpen,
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
