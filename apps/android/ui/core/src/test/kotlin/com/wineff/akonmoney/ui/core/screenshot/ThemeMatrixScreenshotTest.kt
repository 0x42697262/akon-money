package com.wineff.akonmoney.ui.core.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.ExpenseRow
import com.wineff.akonmoney.ui.core.components.PaceCard
import com.wineff.akonmoney.ui.core.components.PaceTrend
import com.wineff.akonmoney.ui.core.components.SampleColors
import com.wineff.akonmoney.ui.core.components.TagGlyph
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val peso = CurrencyFormat(symbol = "₱", exponent = 2)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class ThemeMatrixScreenshotTest {
    @Test
    fun defaultDark() = capture("default-dark", ThemeMode.Dark, ThemePreset.Default, pureBlack = false)

    @Test
    fun defaultLight() = capture("default-light", ThemeMode.Light, ThemePreset.Default, pureBlack = false)

    @Test
    fun pureBlack() = capture("default-pure-black", ThemeMode.Dark, ThemePreset.Default, pureBlack = true)

    @Test
    fun catppuccinDark() = capture("catppuccin-dark", ThemeMode.Dark, ThemePreset.Catppuccin, pureBlack = false)

    private fun capture(name: String, mode: ThemeMode, preset: ThemePreset, pureBlack: Boolean) {
        captureRoboImage("src/test/screenshots/theme-$name.png") {
            AkonTheme(themeMode = mode, preset = preset, pureBlack = pureBlack) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    HomeSample()
                }
            }
        }
    }
}

@Composable
private fun HomeSample() {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        PaceCard(
            title = stringResource(R.string.sample_pace_title),
            amount = formatMoney(1_842_000, peso),
            change = stringResource(R.string.sample_pace_change),
            changeSuffix = stringResource(R.string.sample_pace_change_suffix),
            trend = PaceTrend.Up,
            progress = 0.47f,
            tick = 0.43f,
            footerStart = stringResource(R.string.sample_pace_footer_start),
            footerEnd = stringResource(R.string.sample_pace_footer_end),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        DayHeader(label = stringResource(R.string.day_today), total = formatMoney(52_000, peso))
        ExpenseRow(
            title = stringResource(R.string.sample_expense_lunch),
            subtitle = stringResource(R.string.sample_expense_lunch_meta),
            amount = formatMoney(18_900, peso),
            avatarColor = SampleColors.food,
            icon = TagGlyph.Vector(AkonIcons.Restaurant),
        )
        ExpenseRow(
            title = stringResource(R.string.sample_expense_grab),
            subtitle = stringResource(R.string.sample_expense_grab_meta),
            amount = formatMoney(24_500, peso),
            avatarColor = SampleColors.transport,
            icon = TagGlyph.Vector(AkonIcons.DirectionsCar),
        )
        ExpenseRow(
            title = stringResource(R.string.sample_expense_savings),
            subtitle = stringResource(R.string.sample_expense_savings_meta),
            amount = formatMoney(500_000, peso),
            avatarColor = SampleColors.savings,
            icon = TagGlyph.Vector(AkonIcons.Savings),
            muted = true,
        )
    }
}
