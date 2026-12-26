package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.AutomaticBackupKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val SIGNED_IN =
    BackupState(
        load = LoadState.Content,
        stats = DbStats(1_258_291, 2_814, 48, 8),
        defaultCsvSize = 186_400,
        sync =
        BackupSync(
            signedIn = true,
            backups =
            listOf(
                AutomaticBackup("akon-money-before-sign-in-2026-11-15.db", AutomaticBackupKind.BeforeSignIn, 1_258_291),
                AutomaticBackup("akon-money-before-re-join-2026-11-10.db", AutomaticBackupKind.BeforeRejoin, 1_204_224),
            ),
            totalBytes = 2_462_515,
        ),
        signedIn = true,
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class BackupSyncScreenshotTest {
    private fun capture(name: String, theme: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/sync-backup-$name.png") { AkonTheme(themeMode = theme) { content() } }
    }

    @Test
    fun automaticBackups() = capture("automatic") { BackupContent(SIGNED_IN, BackupActions()) }

    @Test
    fun automaticBackupsLight() = capture("automatic-light", ThemeMode.Light) {
        BackupContent(SIGNED_IN, BackupActions())
    }

    @Test
    @Config(fontScale = 2f)
    fun automaticBackupsLargeText() = capture("automatic-font-200") { BackupContent(SIGNED_IN, BackupActions()) }

    @Test
    fun signedInRestoreWarning() = capture("restore-signed-in") {
        BackupContent(
            SIGNED_IN.copy(
                dialog = BackupDialog.ConfirmRestore("content://backup.db", BackupSummary(2_169, 41, 5)),
            ),
            BackupActions(),
        )
    }

    @Test
    fun deleteAutomatic() = capture("delete-automatic") {
        BackupContent(
            SIGNED_IN.copy(dialog = BackupDialog.DeleteAutomatic("akon-money-before-sign-in-2026-11-15.db")),
            BackupActions(),
        )
    }
}
