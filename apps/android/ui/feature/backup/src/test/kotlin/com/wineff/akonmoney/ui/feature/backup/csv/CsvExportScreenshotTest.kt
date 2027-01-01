package com.wineff.akonmoney.ui.feature.backup.csv

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.CsvBuiltInPreset
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportSummary
import com.wineff.akonmoney.domain.model.CsvPresets
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.test.assertEquals

private val GROCERIES = Tag(1, "Groceries", "#FF9500", "Food", false)
private val POWER = Tag(2, "Electricity", "#30B0C7", "Bills", false)
private val MP2 = Tag(3, "MP2", "#34C759", "Transfers", true)
private const val PREVIEW =
    "spent_at,notes,amount_minor,currency_code,tags\n" +
        "2026/12/30,Groceries · SM,1845.25,PHP,Groceries\n" +
        "2026/12/28,Payment · Meralco,3120.00,PHP,Electricity\n" +
        "2026/12/27,Netflix,15.49,USD,Subscriptions"
private val HEADERS = CsvColumnKey.entries.associateWith {
    it.name.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()
}

private val READY =
    CsvExportState(
        today = LocalDate.of(2026, 12, 31),
        savedPresets = listOf("Taxes"),
        includeTags = listOf(GROCERIES, POWER),
        excludeTags = listOf(MP2),
        groups =
        listOf(
            TagGroup("Food", listOf(GROCERIES)),
            TagGroup("Bills", listOf(POWER)),
            TagGroup("Transfers", listOf(MP2)),
        ),
        currencies = listOf("PHP", "USD"),
        summary = CsvSummaryState.Ready(CsvExportSummary(PREVIEW, 128, 6_144, listOf("PHP", "USD"))),
        defaultHeaders = HEADERS,
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class CsvExportScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(name: String, theme: ThemeMode, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/csv-export-$name.png") {
            AkonTheme(themeMode = theme) { Surface { content() } }
        }
    }

    @Test
    fun screenLight() = capture("light", ThemeMode.Light) { CsvExportContent(READY, CsvExportActions()) }

    @Test
    fun screenDark() = capture("dark", ThemeMode.Dark) { CsvExportContent(READY, CsvExportActions()) }

    @Test
    @Config(fontScale = 2f)
    fun screenLargeText() = capture("font-200", ThemeMode.Dark) { CsvExportContent(READY, CsvExportActions()) }

    @Test
    @Config(qualifiers = "w360dp-h1400dp-xhdpi")
    fun wholeScreenLight() = capture("whole-light", ThemeMode.Light) { CsvExportContent(READY, CsvExportActions()) }

    @Test
    @Config(qualifiers = "w360dp-h1400dp-xhdpi")
    fun wholeScreenDark() = capture("whole-dark", ThemeMode.Dark) { CsvExportContent(READY, CsvExportActions()) }

    @Test
    @Config(qualifiers = "w360dp-h2400dp-xhdpi", fontScale = 2f)
    fun wholeScreenLargeText() = capture("whole-font-200", ThemeMode.Light) {
        CsvExportContent(READY, CsvExportActions())
    }

    @Test
    fun customPresetAndNoRows() = capture("custom-empty", ThemeMode.Light) {
        CsvExportContent(
            READY.copy(
                preset = CsvPresetChoice.Saved("Taxes"),
                range = CsvRange.Custom,
                from = LocalDate.of(2026, 9, 1),
                to = LocalDate.of(2026, 9, 30),
                currencyCode = "USD",
                summary = CsvSummaryState.Ready(CsvExportSummary(PREVIEW.lines().first(), 0, 48, listOf("PHP", "USD"))),
            ),
            CsvExportActions(),
        )
    }

    @Test
    fun columnsSheet() = capture("columns", ThemeMode.Dark) {
        ColumnsSheetContent(READY.copy(layout = READY.layout.rename(CsvColumnKey.Notes, "Memo")), CsvExportActions())
    }

    @Test
    @Config(fontScale = 2f)
    fun columnsSheetLargeText() = capture("columns-font-200", ThemeMode.Light) {
        ColumnsSheetContent(READY, CsvExportActions())
    }

    @Test
    fun formatSheet() = capture("format", ThemeMode.Light) {
        FormatSheetContent(READY.copy(layout = CsvPresets.layout(CsvBuiltInPreset.Reimportable)), CsvExportActions())
    }

    @Test
    fun formatSheetDark() = capture("format-dark", ThemeMode.Dark) { FormatSheetContent(READY, CsvExportActions()) }

    @Test
    fun tagsSheet() = capture("tags", ThemeMode.Dark) {
        TagsSheetContent(CsvExportSheet.Tags(), READY, CsvExportActions())
    }

    @Test
    fun `the bottom bar saves and shares, and the rows open their sheets`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Light) {
                CsvExportContent(
                    READY,
                    CsvExportActions(
                        onSave = { calls += "save" },
                        onShare = { calls += "share" },
                        onOpenSheet = { calls += it.toString() },
                        onPreset = { calls += it.name },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.CSV_SAVE).performClick()
        composeRule.onNodeWithTag(TestTags.CSV_SHARE).performClick()
        composeRule.onNodeWithTag(TestTags.CSV_PRESET_PREFIX + CsvBuiltInPreset.Reimportable.name).performClick()
        composeRule.onNodeWithTag(TestTags.CSV_COLUMNS_ROW).performScrollTo().performClick()
        composeRule.onNodeWithTag(TestTags.CSV_FORMAT_ROW).performScrollTo().performClick()

        assertEquals(
            listOf(
                "save",
                "share",
                CsvBuiltInPreset.Reimportable.name,
                CsvExportSheet.Columns.toString(),
                CsvExportSheet.Format.toString(),
            ),
            calls,
        )
    }

    @Test
    fun `save and share are off when no row matches`() {
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Light) {
                CsvExportContent(READY.copy(summary = CsvSummaryState.NoColumns), CsvExportActions())
            }
        }

        composeRule.onNodeWithTag(TestTags.CSV_SAVE).assertIsNotEnabled()
        composeRule.onNodeWithTag(TestTags.CSV_SHARE).assertIsNotEnabled()
    }
}
