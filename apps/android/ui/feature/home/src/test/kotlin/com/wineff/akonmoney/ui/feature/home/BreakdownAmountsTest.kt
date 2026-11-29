package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val BIG_AMOUNT = "₱1,234,567.89"

private const val PIXEL_TOLERANCE = 0.5f

private fun shownInFull() = SemanticsMatcher("text is shown in full on one line") { node ->
    val layouts = mutableListOf<TextLayoutResult>()
    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    layouts.isNotEmpty() &&
        layouts.all { layout ->
            layout.lineCount == 1 &&
                layout.getLineEnd(0) == layout.layoutInput.text.length &&
                !layout.isLineEllipsized(0) &&
                layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width + PIXEL_TOLERANCE
        }
}

private fun bigBreakdown(): HomeState {
    val state = sampleState()
    val breakdown = state.breakdown ?: error("sample breakdown")
    val big =
        BreakdownRow("Extraordinarily long tag", "#FF9500", BIG_AMOUNT, 1f, BreakdownChange.Percent("+180%", Trend.Up))
    return state.copy(breakdown = breakdown.copy(rows = listOf(big) + breakdown.rows.drop(1)))
}

@Composable
private fun BreakdownOnly(state: HomeState) {
    AkonTheme(themeMode = ThemeMode.Dark) {
        val pagerState = rememberPagerState(initialPage = HomePage.Breakdown.ordinal) { HomePage.entries.size }
        HomeContent(
            state = state,
            pagerState = pagerState,
            actions = HomeActions(),
            snackbarHostState = remember { SnackbarHostState() },
        )
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class BreakdownAmountsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun breakdownAmountsKeepEveryDigit() {
        compose.setContent { BreakdownOnly(bigBreakdown()) }

        compose.onNodeWithText(BIG_AMOUNT, useUnmergedTree = true).assert(shownInFull())
    }

    @Test
    fun bigBreakdownScreenshot() {
        captureRoboImage("src/test/screenshots/t092-home-breakdown-big-amount.png") { BreakdownOnly(bigBreakdown()) }
    }
}
