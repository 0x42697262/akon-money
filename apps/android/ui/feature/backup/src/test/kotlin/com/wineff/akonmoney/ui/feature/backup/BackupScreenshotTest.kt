package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CSV_SIZE = 186_400L

private val LOADED =
    BackupState(load = LoadState.Content, stats = DbStats(1_258_291, 2_814, 48, 7), defaultCsvSize = CSV_SIZE)

private val COLUMNS =
    DEFAULT_COLUMNS.map { CsvColumnDraft(it, defaultHeader = it.header, enabled = it.key != CsvColumnKey.Id) }

private const val LARGE_TEXT_SCALE = 2f

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class BackupScreenshotTest {
    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t048-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun backupAndRestore() = capture("backup") { BackupContent(LOADED, BackupActions()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE)
    fun backupLargeText() = capture("backup-font-200") { BackupContent(LOADED, BackupActions()) }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun backupBusy() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) {
                BackupContent(LOADED.copy(task = BackupTask.Restoring), BackupActions())
            }
        }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/t048-backup-busy.png")
    }

    @Test
    fun restoreConfirmation() = capture("restore-confirm") {
        BackupContent(
            LOADED.copy(dialog = BackupDialog.ConfirmRestore("content://backup.db", BackupSummary(2_169, 41, 6))),
            BackupActions(),
        )
    }

    @Test
    fun csvDialog() = capture("csv-dialog") {
        BackupContent(
            LOADED.copy(dialog = BackupDialog.CsvExport(COLUMNS, CsvSize.Known(CSV_SIZE))),
            BackupActions(),
        )
    }
}
