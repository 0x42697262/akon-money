package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.settings.Preference
import com.wineff.akonmoney.ui.core.settings.widget.ChevronWidget
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget

@Composable
fun SyncSettingsContent(state: SettingsState, actions: SettingsActions) {
    val items =
        syncGroup(state.sync, actions)?.preferenceItems
            ?: listOf(
                Preference.PreferenceItem.InfoPreference(title = stringResource(R.string.settings_sync_unavailable)),
            )
    SettingsPage(
        title = stringResource(R.string.settings_sync),
        onBack = actions.onBack,
        items = items,
        modifier = Modifier.testTag(TestTags.SETTINGS_SYNC_PAGE),
    )
}

@Composable
internal fun syncGroup(sync: SyncSettings, actions: SettingsActions): Preference.PreferenceGroup? {
    val items =
        when (sync) {
            SyncSettings.Hidden -> return null
            SyncSettings.SignedOut -> listOf(syncAccountRow(actions))
            is SyncSettings.Active -> scheduleItems(sync.schedule, actions.onSyncSchedule)
        }
    return Preference.PreferenceGroup(title = stringResource(R.string.settings_sync), preferenceItems = items)
}

@Composable
private fun syncAccountRow(actions: SettingsActions): Preference.PreferenceItem {
    val title = stringResource(R.string.settings_sync_account)
    val subtitle = stringResource(R.string.settings_sync_account_summary)
    return Preference.PreferenceItem.CustomPreference(title = title) {
        TextPreferenceWidget(
            modifier = Modifier.testTag(TestTags.SETTINGS_SYNC_ACCOUNT),
            title = title,
            subtitle = subtitle,
            icon = SyncIcons.Cloud,
            widget = { ChevronWidget() },
            onPreferenceClick = actions.onSyncAccount,
        )
    }
}

@Composable
private fun scheduleItems(schedule: SyncSchedule, onChange: (SyncSchedule) -> Unit): List<Preference.PreferenceItem> =
    listOf(
        Preference.PreferenceItem.SwitchPreference(
            title = stringResource(R.string.settings_sync_on_open),
            subtitle = stringResource(R.string.settings_sync_on_open_summary),
            checked = schedule.syncOnOpen,
            onCheckedChange = { onChange(schedule.copy(syncOnOpen = it)) },
        ),
        Preference.PreferenceItem.ListPreference(
            title = stringResource(R.string.settings_sync_background),
            value = schedule.backgroundCheck,
            entries = backgroundCheckEntries(),
            onValueChange = { onChange(schedule.copy(backgroundCheck = it)) },
        ),
        Preference.PreferenceItem.ListPreference(
            title = stringResource(R.string.settings_sync_upload),
            value = schedule.uploadAfterEdit,
            entries = uploadEntries(),
            onValueChange = { onChange(schedule.copy(uploadAfterEdit = it)) },
        ),
        Preference.PreferenceItem.SwitchPreference(
            title = stringResource(R.string.settings_sync_mobile_data),
            subtitle = stringResource(R.string.settings_sync_mobile_data_summary),
            checked = schedule.mobileData,
            onCheckedChange = { onChange(schedule.copy(mobileData = it)) },
        ),
        Preference.PreferenceItem.SwitchPreference(
            title = stringResource(R.string.settings_sync_charging),
            subtitle = stringResource(R.string.settings_sync_charging_summary),
            checked = schedule.onlyWhileCharging,
            onCheckedChange = { onChange(schedule.copy(onlyWhileCharging = it)) },
        ),
        Preference.PreferenceItem.InfoPreference(title = stringResource(R.string.settings_sync_info)),
    )

@Composable
private fun backgroundCheckEntries(): Map<BackgroundCheck, String> = BackgroundCheck.entries.associateWith { check ->
    stringResource(
        when (check) {
            BackgroundCheck.FifteenMinutes -> R.string.settings_sync_background_15m
            BackgroundCheck.Hourly -> R.string.settings_sync_background_1h
            BackgroundCheck.SixHours -> R.string.settings_sync_background_6h
            BackgroundCheck.TwelveHours -> R.string.settings_sync_background_12h
            BackgroundCheck.Daily -> R.string.settings_sync_background_daily
            BackgroundCheck.Off -> R.string.settings_sync_background_off
        },
    )
}

@Composable
private fun uploadEntries(): Map<UploadAfterEdit, String> = UploadAfterEdit.entries.associateWith { upload ->
    stringResource(
        when (upload) {
            UploadAfterEdit.RightAway -> R.string.settings_sync_upload_now
            UploadAfterEdit.AfterTenSeconds -> R.string.settings_sync_upload_10s
            UploadAfterEdit.AfterOneMinute -> R.string.settings_sync_upload_1m
            UploadAfterEdit.OnlyOnSyncNow -> R.string.settings_sync_upload_manual
        },
    )
}
