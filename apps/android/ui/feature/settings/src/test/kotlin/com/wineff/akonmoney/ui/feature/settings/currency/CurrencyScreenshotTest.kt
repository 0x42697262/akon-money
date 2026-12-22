package com.wineff.akonmoney.ui.feature.settings.currency

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.settings.AED
import com.wineff.akonmoney.ui.feature.settings.EUR
import com.wineff.akonmoney.ui.feature.settings.JPY
import com.wineff.akonmoney.ui.feature.settings.PHP
import com.wineff.akonmoney.ui.feature.settings.USD
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

private val LOADED =
    CurrencySettingsState(
        load = LoadState.Content,
        main = PHP,
        currencies = listOf(PHP, EUR, USD, JPY, AED),
        onlineRates = true,
        addSheetCodes = listOf("PHP", "USD", "JPY", "AED"),
        savedRates =
        listOf(
            SavedRate("AED", "PHP", ExchangeRate("15.62", RateOrigin.Manual, LocalDate.parse("2026-11-14"))),
            SavedRate("USD", "PHP", ExchangeRate("63.813", RateOrigin.Ecb, LocalDate.parse("2026-11-13"))),
        ),
        expenseCount = 2_814,
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class CurrencyScreenshotTest {
    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t028-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun currency() = capture("currency") { CurrencySettingsContent(LOADED, CurrencySettingsActions()) }

    @Test
    fun currencyEmpty() = capture("currency-empty") {
        CurrencySettingsContent(LOADED.copy(savedRates = emptyList(), onlineRates = false), CurrencySettingsActions())
    }

    @Test
    fun confirmSwitch() = capture("switch-confirm") {
        CurrencySettingsContent(LOADED.copy(dialog = CurrencyDialog.ConfirmSwitch(USD)), CurrencySettingsActions())
    }

    @Test
    fun switching() = capture("switch-progress") {
        CurrencySettingsContent(
            LOADED.copy(dialog = CurrencyDialog.Switching(USD, done = 412, total = 664)),
            CurrencySettingsActions(),
        )
    }

    @Test
    fun missingRates() = capture("switch-missing") {
        CurrencySettingsContent(
            LOADED.copy(
                dialog =
                CurrencyDialog.MissingRates(
                    USD,
                    listOf(
                        MissingRate("AED", 3, LocalDate.parse("2026-10-30"), MissingReason.ManualOnly),
                        MissingRate("PHP", 1, LocalDate.parse("2026-11-14"), MissingReason.Unavailable),
                    ),
                ),
            ),
            CurrencySettingsActions(),
        )
    }

    @Test
    fun mainPicker() = capture("main-picker") {
        CurrencySettingsContent(LOADED.copy(dialog = CurrencyDialog.MainPicker), CurrencySettingsActions())
    }

    @Test
    fun addSheetPicker() = capture("add-sheet-picker") {
        CurrencySettingsContent(
            LOADED.copy(dialog = CurrencyDialog.AddSheetPicker(listOf("PHP", "USD"))),
            CurrencySettingsActions(),
        )
    }
}
