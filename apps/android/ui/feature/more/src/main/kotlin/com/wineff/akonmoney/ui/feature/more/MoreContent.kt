// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.feature.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.text.NumberFormat
import com.wineff.akonmoney.ui.core.R as CoreR

private val LogoSize = 64.dp
private val LogoIconSize = 36.dp
private val LogoShape = RoundedCornerShape(18.dp)
private val LogoTopPadding = 48.dp
private val LogoBottomPadding = 24.dp

@Stable
class MoreActions(val onOpen: (MoreItem) -> Unit = {}, val onRetry: () -> Unit = {})

@Composable
fun MoreContent(
    state: MoreState,
    actions: MoreActions,
    versionName: String,
    showGallery: Boolean,
    snackbarHostState: SnackbarHostState? = null,
) {
    Scaffold(snackbarHostState = snackbarHostState) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TestTags.MORE_LIST), contentPadding = padding) {
            item { LogoHeader(state, actions.onRetry) }
            state.sync?.let { summary -> item { SyncRow(summary, actions) } }
            if (state.load == LoadState.Content && state.undatedCount > 0) {
                item { NeedsDateRow(state.undatedCount, actions) }
            }
            item {
                MoreRow(
                    item = MoreItem.Tags,
                    title = stringResource(R.string.more_tags),
                    subtitle = tagsSummary(state),
                    icon = AkonIcons.Sell,
                    actions = actions,
                )
            }
            item {
                MoreRow(
                    MoreItem.Backup,
                    stringResource(R.string.more_backup),
                    stringResource(R.string.more_backup_summary),
                    AkonIcons.SettingsBackupRestore,
                    actions,
                )
            }
            item { HorizontalDivider() }
            item {
                MoreRow(MoreItem.Settings, stringResource(R.string.more_settings), null, AkonIcons.Settings, actions)
            }
            item {
                MoreRow(MoreItem.DebugLog, stringResource(R.string.more_debug_log), null, AkonIcons.BugReport, actions)
            }
            item {
                MoreRow(
                    MoreItem.About,
                    stringResource(R.string.more_about),
                    stringResource(R.string.more_about_summary, versionName),
                    AkonIcons.Info,
                    actions,
                )
            }
            if (showGallery) {
                item {
                    MoreRow(MoreItem.Gallery, stringResource(R.string.more_gallery), null, AkonIcons.Palette, actions)
                }
            }
        }
    }
}

@Composable
private fun LogoHeader(state: MoreState, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = LogoTopPadding, bottom = LogoBottomPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = LogoShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Box(modifier = Modifier.size(LogoSize), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = AkonIcons.Payments,
                        contentDescription = stringResource(R.string.more_app_name),
                        modifier = Modifier.size(LogoIconSize),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            if (state.load == LoadState.Error) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.padding(top = MaterialTheme.padding.small).testTag(TestTags.ERROR_RETRY),
                ) {
                    Text(text = stringResource(CoreR.string.error_load_row))
                }
                return@Column
            }
            Text(
                text =
                if (state.load != LoadState.Content) {
                    stringResource(R.string.more_app_name)
                } else {
                    pluralStringResource(
                        R.plurals.more_header,
                        state.expenseCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        NumberFormat.getIntegerInstance(currentLocale()).format(state.expenseCount),
                    )
                },
                modifier = Modifier.padding(top = MaterialTheme.padding.medium),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider()
    }
}

@Composable
private fun NeedsDateRow(count: Int, actions: MoreActions) {
    MoreRow(
        item = MoreItem.NeedsDate,
        title = stringResource(R.string.more_needs_date),
        subtitle =
        pluralStringResource(
            R.plurals.more_needs_date_summary,
            count,
            NumberFormat.getIntegerInstance(currentLocale()).format(count),
        ),
        icon = AkonIcons.Event,
        actions = actions,
    )
}

@Composable
private fun SyncRow(summary: SyncSummary, actions: MoreActions) {
    MoreRow(MoreItem.Sync, stringResource(R.string.more_sync), syncLine(summary), syncIcon(summary), actions)
}

@Composable
private fun syncLine(summary: SyncSummary): String = when (summary) {
    SyncSummary.Unavailable -> stringResource(R.string.more_sync_unavailable)

    SyncSummary.Off -> stringResource(R.string.more_sync_off)

    SyncSummary.UpToDate -> stringResource(R.string.more_sync_up_to_date)

    SyncSummary.Syncing -> stringResource(R.string.more_sync_syncing)

    is SyncSummary.Waiting ->
        pluralStringResource(
            R.plurals.more_sync_waiting,
            summary.changes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            NumberFormat.getIntegerInstance(currentLocale()).format(summary.changes),
        )

    SyncSummary.Failed -> stringResource(R.string.more_sync_failed)

    SyncSummary.Paused -> stringResource(R.string.more_sync_paused)

    SyncSummary.RotationOwed -> stringResource(R.string.more_sync_rotation_owed)
}

private fun syncIcon(summary: SyncSummary): ImageVector = when (summary) {
    SyncSummary.UpToDate -> SyncIcons.CloudDone
    SyncSummary.Syncing -> SyncIcons.Sync
    is SyncSummary.Waiting -> SyncIcons.CloudUpload
    SyncSummary.Failed, SyncSummary.Paused, SyncSummary.RotationOwed -> SyncIcons.SyncProblem
    SyncSummary.Unavailable, SyncSummary.Off -> SyncIcons.Cloud
}

@Composable
private fun tagsSummary(state: MoreState): String? {
    if (state.load != LoadState.Content) return null
    return stringResource(
        R.string.more_tags_summary,
        pluralStringResource(R.plurals.more_tag_count, state.tagCount, state.tagCount),
        pluralStringResource(R.plurals.more_category_count, state.categoryCount, state.categoryCount),
    )
}

@Composable
private fun MoreRow(item: MoreItem, title: String, subtitle: String?, icon: ImageVector, actions: MoreActions) {
    TextPreferenceWidget(
        modifier = Modifier.testTag(TestTags.MORE_ROW_PREFIX + item.name.lowercase()),
        title = title,
        subtitle = subtitle,
        icon = icon,
        onPreferenceClick = { actions.onOpen(item) },
    )
}
