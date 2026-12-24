package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.momentum.SheetFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.YearMonth

private const val PHONE = "w360dp-h740dp-night-xhdpi"
private const val TALL_PHONE = "w360dp-h1900dp-night-xhdpi"
private const val LIGHT_PHONE = "w360dp-h1900dp-notnight-xhdpi"
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h3200dp-night-xhdpi"
private const val SATURDAY_EVENING = 23

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ImpulseScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        compose.setContent { AkonTheme(themeMode = theme) { content() } }
        compose.onRoot().captureRoboImage("src/test/screenshots/t110-impulse-$name.png")
    }

    @Test
    fun report() = capture("report") { ImpulseContent(impulseState(), ImpulseActions()) }

    @Test
    @Config(qualifiers = TALL_PHONE)
    fun fullLength() = capture("full") { ImpulseContent(impulseState(), ImpulseActions()) }

    @Test
    fun heatSelected() {
        compose.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) {
                ImpulseContent(
                    impulseState(month = YearMonth.of(2026, 10), cell = SATURDAY_EVENING),
                    ImpulseActions(),
                )
            }
        }
        compose.onNodeWithTag(TestTags.IMPULSE_LIST).performScrollToNode(hasTestTag(TestTags.IMPULSE_UNTIMED))
        compose.onRoot().captureRoboImage("src/test/screenshots/t110-impulse-heat-selected.png")
    }

    @Test
    @Config(qualifiers = LIGHT_PHONE)
    fun light() = capture("light", ThemeMode.Light) {
        ImpulseContent(impulseState(month = YearMonth.of(2026, 10), cell = SATURDAY_EVENING), ImpulseActions())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reportLargeText() = capture("font-200") {
        ImpulseContent(impulseState(cell = SATURDAY_EVENING), ImpulseActions())
    }

    @Test
    fun thisMonthOnly() = capture("this-month") {
        val november = SAMPLE_IMPULSE.months.takeLast(1)
        ImpulseContent(
            impulseState(SAMPLE_IMPULSE.copy(months = november), range = InsightsRange.ThisMonth),
            ImpulseActions(),
        )
    }

    @Test
    fun emptyHistory() = capture("empty") { ImpulseContent(impulseState(EMPTY_IMPULSE), ImpulseActions()) }

    @Test
    fun emptyPeriod() = capture("empty-period") {
        ImpulseContent(impulseState(NO_PERIOD_IMPULSE, range = InsightsRange.LastMonth), ImpulseActions())
    }

    @Test
    fun error() = capture("error") { ImpulseContent(ImpulseState(load = LoadState.Error), ImpulseActions()) }

    @Test
    fun adjustAuto() = capture("adjust") { SheetFrame { AdjustSheetContent(impulseAdjust(), ImpulseActions()) } }

    @Test
    fun adjustErrors() = capture("adjust-errors") {
        SheetFrame {
            AdjustSheetContent(
                impulseAdjust(custom = true, text = "0", error = ErrorCode.AmountNotPositive, tags = emptyList()),
                ImpulseActions(),
            )
        }
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun adjustLargeText() = capture("adjust-font-200") {
        SheetFrame { AdjustSheetContent(impulseAdjust(), ImpulseActions()) }
    }

    @Test
    fun tagPicker() = capture("tag-picker") {
        SheetFrame {
            TagPickerContent(
                stringResource(R.string.impulse_picker_title),
                impulseState().groups,
                TagPickerState(DEFAULT_TAG_IDS),
                TagPickerActions(),
            )
        }
    }
}
