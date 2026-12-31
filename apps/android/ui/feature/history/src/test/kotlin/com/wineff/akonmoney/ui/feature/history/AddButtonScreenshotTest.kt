package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.wineff.akonmoney.domain.preferences.HistoryPage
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
    fun historyLight() = capture("add-button-history-light", ThemeMode.Light)

    @Test
    fun historyDark() = capture("add-button-history-dark", ThemeMode.Dark)

    @Test
    @Config(fontScale = FRAME_LARGE_TEXT_SCALE)
    fun historyLargeText() = capture("add-button-history-font-200", ThemeMode.Dark)

    @Test
    fun historyRightToLeft() = capture("add-button-history-rtl", ThemeMode.Dark, LayoutDirection.Rtl)

    private fun capture(name: String, theme: ThemeMode, direction: LayoutDirection = LayoutDirection.Ltr) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) { Frame() }
            }
        }
    }

    @Composable
    private fun Frame() {
        TabFrame(
            selected = Route.History,
            onSelect = {},
            barVisible = true,
            dialOpen = false,
            onAdd = {},
            onDismissDial = {},
            onOption = {},
            modifier = Modifier.fillMaxSize(),
        ) {
            HistoryContent(
                state = sampleState(),
                pagerState =
                rememberPagerState(initialPage = HistoryPage.Timeline.ordinal) { HistoryPage.entries.size },
                listState = rememberLazyListState(),
                actions = HistoryActions(),
                snackbarHostState = remember { SnackbarHostState() },
            )
        }
    }
}
