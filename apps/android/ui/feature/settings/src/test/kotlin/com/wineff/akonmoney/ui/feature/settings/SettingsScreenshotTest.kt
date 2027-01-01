package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.ui.core.settings.widget.ListPreferenceDialog
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedActions
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedContent
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedState
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogActions
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogContent
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val LOADED = SettingsState(load = LoadState.Content, preferences = Preferences(), payeeUsualWindow = 20)

private val LOG_LINES =
    listOf(
        "2026-11-15 14:23:01.123  INFO   log        set_debug_logging enabled=true outcome=ok",
        "2026-11-15 14:23:04.870  INFO   app        app_start version=\"1.0.0-next\" version_code=1000000 sdk=34",
        "2026-11-15 14:23:09.002  INFO   ui         screen_open screen=\"settings\"",
        "2026-11-15 14:23:11.415  INFO   ui         screen_open screen=\"settings_advanced\"",
        "2026-11-15 14:24:30.950  ERROR  repository  error kind=\"validation\"",
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class SettingsScreenshotTest {
    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/t047-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun settingsRoot() = capture("settings") { SettingsRootContent(SettingsActions()) }

    @Test
    fun appearance() = capture("appearance") { AppearanceContent(LOADED, SettingsActions()) }

    @Test
    fun general() = capture("general") { GeneralContent(LOADED, SettingsActions()) }

    @Test
    fun addButtonDialog() = capture("general-add-button-dialog") {
        GeneralContent(LOADED, SettingsActions())
        ListPreferenceDialog(
            title = stringResource(R.string.settings_add_button),
            value = AddButtonStyle.Sheet,
            entries = addButtonEntries(),
            entrySummaries = addButtonSummaries(),
            onValueChange = {},
            onDismissRequest = {},
        )
    }

    @Test
    fun swipeDeleteDialog() = capture("general-swipe-dialog") {
        GeneralContent(LOADED, SettingsActions())
        ListPreferenceDialog(
            title = stringResource(R.string.settings_swipe_delete),
            value = SwipeDelete.Left,
            entries = swipeDeleteEntries(),
            entrySummaries = swipeDeleteSummaries(),
            onValueChange = {},
            onDismissRequest = {},
        )
    }

    @Test
    fun customEmptyNote() = captureRoboImage("src/test/screenshots/t058-general-empty-note-custom.png") {
        AkonTheme(themeMode = ThemeMode.Dark) {
            GeneralContent(
                LOADED.copy(
                    preferences =
                    Preferences(
                        rowStyle = RowStyle.NotesFirst,
                        tagIconsMode = TagIconsMode.Pills,
                        emptyNoteMode = EmptyNoteMode.Custom,
                        emptyNoteText = "—",
                    ),
                ),
                SettingsActions(),
                editingEmptyNote = true,
            )
        }
    }

    @Test
    fun tagsSettings() = capture("tags") { TagsSettingsContent(LOADED, SettingsActions()) }

    @Test
    fun payeeTagDialog() = capture("tags-payee-dialog") {
        TagsSettingsContent(LOADED, SettingsActions())
        ListPreferenceDialog(
            title = stringResource(R.string.settings_payee_tags),
            value = PayeeTagMode.UsualTags,
            entries = payeeTagEntries(),
            entrySummaries = payeeTagSummaries(LOADED.payeeUsualWindow),
            onValueChange = {},
            onDismissRequest = {},
        )
    }

    @Test
    fun advanced() = capture("advanced") {
        AdvancedContent(
            AdvancedState(
                load = LoadState.Content,
                log = DebugLogInfo(enabled = true, sizeBytes = 18_640, entries = 212),
                stats = DbStats(1_258_291, 2_814, 48, 7),
            ),
            AdvancedActions(),
        )
    }

    @Test
    fun debugLog() = capture("debug-log") {
        DebugLogContent(
            DebugLogState(load = LoadState.Content, info = DebugLogInfo(true, 512, LOG_LINES.size), lines = LOG_LINES),
            DebugLogActions(),
        )
    }

    @Test
    fun debugLogClear() = capture("debug-log-clear") {
        DebugLogContent(
            DebugLogState(
                load = LoadState.Content,
                info = DebugLogInfo(true, 512, LOG_LINES.size),
                lines = LOG_LINES,
                confirmClear = true,
            ),
            DebugLogActions(),
        )
    }

    @Test
    fun debugLogEmpty() = capture("debug-log-empty") {
        DebugLogContent(DebugLogState(load = LoadState.Content), DebugLogActions())
    }
}
