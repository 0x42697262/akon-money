package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.insights.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w360dp-h740dp-night-xhdpi"
private const val LIGHT_PHONE = "w360dp-h740dp-notnight-xhdpi"
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h1600dp-night-xhdpi"
private const val PICKED_TAG = 36L

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class MomentumScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        compose.setContent { AkonTheme(themeMode = theme) { content() } }
        compose.onRoot().captureRoboImage("src/test/screenshots/t100-momentum-$name.png")
    }

    @Test
    fun report() = capture("report") { MomentumContent(momentumState(), MomentumActions()) }

    @Test
    fun scrolled() {
        compose.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) { MomentumContent(momentumState(), MomentumActions()) }
        }
        compose.onNodeWithTag(TestTags.MOMENTUM_LIST).performScrollToNode(hasTestTag(TestTags.MOMENTUM_CATEGORIES))
        compose.onRoot().captureRoboImage("src/test/screenshots/t100-momentum-scrolled.png")
    }

    @Test
    @Config(qualifiers = LIGHT_PHONE)
    fun light() = capture("light", ThemeMode.Light) { MomentumContent(momentumState(), MomentumActions()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reportLargeText() = capture("font-200") { MomentumContent(momentumState(), MomentumActions()) }

    @Test
    fun notEnough() = capture("not-enough") {
        MomentumContent(momentumState(NOT_ENOUGH_MOMENTUM, range = InsightsRange.ThreeMonths), MomentumActions())
    }

    @Test
    fun emptyNoBigPurchases() = capture("empty") {
        MomentumContent(momentumState(NO_BIG_MOMENTUM, custom = true), MomentumActions())
    }

    @Test
    fun emptyNoSpending() = capture("empty-spending") {
        MomentumContent(momentumState(EMPTY_MOMENTUM), MomentumActions())
    }

    @Test
    fun eventSheet() = capture("sheet") { SheetFrame { EventSheetContent(samplePurchase(503L), MOMENTUM_TODAY) {} } }

    @Test
    fun stillCountingSheet() = capture("still-counting") {
        SheetFrame { EventSheetContent(samplePurchase(501L), MOMENTUM_TODAY) {} }
    }

    @Test
    fun adjustAuto() = capture("adjust") {
        SheetFrame { AdjustSheetContent(adjustUi(), InsightsRange.All, MomentumActions()) }
    }

    @Test
    fun adjustCustomError() = capture("adjust-custom-error") {
        SheetFrame {
            AdjustSheetContent(
                adjustUi(custom = true, text = "0", invalid = true),
                InsightsRange.All,
                MomentumActions(),
            )
        }
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun adjustLargeText() = capture("adjust-font-200") {
        SheetFrame { AdjustSheetContent(adjustUi(), InsightsRange.All, MomentumActions()) }
    }

    @Test
    fun tagPicker() = capture("tag-picker") {
        SheetFrame {
            TagPickerContent(
                stringResource(R.string.momentum_left_out_title),
                momentumState().groups,
                TagPickerState(listOf(PICKED_TAG)),
                TagPickerActions(),
            )
        }
    }
}
