package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.settings.widget.ChevronWidget
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.NoteCard
import com.wineff.akonmoney.ui.feature.sync.common.NoteTone
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SecondaryButton
import com.wineff.akonmoney.ui.feature.sync.common.cardColor
import com.wineff.akonmoney.ui.feature.sync.common.scheduleSummary
import com.wineff.akonmoney.ui.feature.sync.common.toneColors
import com.wineff.akonmoney.ui.feature.sync.common.upToDateSummary
import com.wineff.akonmoney.ui.feature.sync.common.waitingSummary
import java.time.LocalDate
import java.util.Locale

private val CardShape = RoundedCornerShape(16.dp)
private const val KEY_STATUS = "status"
private const val KEY_ACCOUNT = "account"
private const val KEY_SECURITY = "security"
private const val KEY_DEVICE = "device"
private const val KEY_PRIVACY = "privacy"
private const val KEY_ROTATION_OWED = "rotation-owed"
private const val KEY_NOTICE = "key-notice"
private const val KEY_DEVICES_HEADER = "devices-header"
private const val KEY_DEVICES_LOADING = "devices-loading"
private const val KEY_DEVICES_FAILED = "devices-failed"
private val StatusIconSize = 44.dp
private val SpinnerSize = 22.dp
private val SpinnerStroke = 2.5.dp

private enum class Tone { Good, Busy, Warn, Bad }

private data class StatusLook(
    val tone: Tone,
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val action: StatusAction?,
)

private enum class StatusAction { SyncNow, SignInAgain, Reset, Rotate }

@Composable
fun AccountPage(state: SyncHubState, actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    val status = state.status ?: return
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.sync_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { snackbarHostState?.let { SnackbarHost(it) } },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TestTags.SYNC_ACCOUNT), contentPadding = padding) {
            banners(state, actions)
            item(key = KEY_STATUS) {
                StatusCard(state, status, actions)
            }
            item(key = KEY_ACCOUNT) {
                PreferenceGroupHeader(title = stringResource(R.string.sync_group_account))
                TextPreferenceWidget(
                    title = status.accountName ?: stringResource(R.string.sync_account_unnamed),
                    subtitle = stringResource(R.string.sync_key_version, status.keyEpoch),
                    icon = SyncIcons.Person,
                )
            }
            devices(state, actions)
            item(key = KEY_SECURITY) { SecurityGroup(actions) }
            item(key = KEY_DEVICE) { ThisDeviceGroup(state.schedule, actions) }
            item(key = KEY_PRIVACY) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.sync_privacy_line),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = actions.onPrivacy, modifier = Modifier.testTag(TestTags.SYNC_PRIVACY)) {
                        Text(text = stringResource(R.string.sync_details))
                    }
                }
            }
        }
    }
}

private fun LazyListScope.banners(state: SyncHubState, actions: SyncActions) {
    if (state.rotationOwed) {
        item(key = KEY_ROTATION_OWED) {
            NoteCard(
                title = stringResource(R.string.sync_rotation_owed_title),
                text = stringResource(R.string.sync_rotation_owed_text),
                tone = NoteTone.Danger,
                icon = SyncIcons.LockReset,
                modifier = Modifier.padding(
                    horizontal = MaterialTheme.padding.medium,
                    vertical = MaterialTheme.padding.small,
                ),
            ) {
                PrimaryButton(text = stringResource(R.string.sync_rotate_keys), onClick = actions.onRotate)
            }
        }
    }
    if (state.keyNotice) {
        item(key = KEY_NOTICE) {
            NoteCard(
                title = stringResource(R.string.sync_key_notice_title),
                text = stringResource(R.string.sync_key_notice_text),
                tone = NoteTone.Warning,
                icon = SyncIcons.Key,
                modifier =
                Modifier
                    .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
                    .testTag(TestTags.SYNC_KEY_NOTICE),
            ) {
                PrimaryButton(text = stringResource(R.string.sync_make_new_key), onClick = actions.onReplaceKey)
            }
        }
    }
}

@Composable
private fun StatusCard(state: SyncHubState, status: SyncStatus, actions: SyncActions) {
    val look = statusLook(state, status)
    Surface(
        shape = CardShape,
        color = cardColor(),
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.SYNC_STATUS),
    ) {
        Column(
            modifier = Modifier.padding(MaterialTheme.padding.medium).animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            AnimatedContent(
                targetState = look,
                contentKey = { it.tone to it.title },
                transitionSpec = { fadeIn().togetherWith(fadeOut()) },
            ) { shown ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusIcon(shown)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = shown.title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = shown.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            StatusCounts(state, status)
            StatusButton(look.action, state.activity is SyncActivity.Running, actions)
        }
    }
}

@Composable
private fun StatusCounts(state: SyncHubState, status: SyncStatus) {
    if (state.failure != null && status.unpushed > 0) {
        Text(
            text =
            pluralStringResource(
                R.plurals.sync_status_waiting_line,
                status.unpushed.toCount(),
                status.unpushed,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (status.pendingRebase > 0) {
        HorizontalDivider()
        Text(
            text =
            pluralStringResource(
                R.plurals.sync_pending_rebase,
                status.pendingRebase.toCount(),
                status.pendingRebase,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(TestTags.SYNC_PENDING_REBASE),
        )
    }
}

@Composable
private fun StatusIcon(look: StatusLook) {
    val (container, content) =
        toneColors(
            when (look.tone) {
                Tone.Good -> NoteTone.Good
                Tone.Busy -> NoteTone.Info
                Tone.Warn -> NoteTone.Warning
                Tone.Bad -> NoteTone.Danger
            },
        )
    Surface(shape = CircleShape, color = container) {
        Box(modifier = Modifier.size(StatusIconSize), contentAlignment = Alignment.Center) {
            if (look.tone == Tone.Busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(SpinnerSize),
                    strokeWidth = SpinnerStroke,
                    color = content,
                )
            } else {
                Icon(imageVector = look.icon, contentDescription = null, tint = content)
            }
        }
    }
}

@Composable
private fun StatusButton(action: StatusAction?, running: Boolean, actions: SyncActions) {
    when (action) {
        StatusAction.SyncNow ->
            SecondaryButton(
                text = stringResource(R.string.sync_now),
                onClick = actions.onSyncNow,
                enabled = !running,
                testTag = TestTags.SYNC_NOW,
            )

        StatusAction.SignInAgain ->
            PrimaryButton(
                text = stringResource(R.string.sync_sign_in_again),
                onClick = { actions.onSignIn("") },
                testTag = TestTags.SYNC_SIGN_IN_AGAIN,
            )

        StatusAction.Reset ->
            PrimaryButton(
                text = stringResource(R.string.sync_reset_title),
                onClick = actions.onReset,
                testTag = TestTags.SYNC_RESET_SERVER,
            )

        StatusAction.Rotate ->
            PrimaryButton(
                text = stringResource(R.string.sync_rotate_keys),
                onClick = actions.onRotate,
                testTag = TestTags.SYNC_ROTATE,
            )

        null -> Unit
    }
}

@Composable
private fun statusLook(state: SyncHubState, status: SyncStatus): StatusLook {
    val stopped = status.stoppedBy
    val activity = state.activity
    val failure = state.failure
    val schedule = state.schedule ?: SyncSchedule()
    return when {
        stopped != null -> stoppedLook(stopped)

        activity is SyncActivity.Running ->
            StatusLook(
                Tone.Busy,
                SyncIcons.Sync,
                stringResource(R.string.sync_status_syncing),
                stringResource(R.string.sync_status_syncing_detail),
                StatusAction.SyncNow,
            )

        status.state == SyncState.Resuming ->
            StatusLook(
                Tone.Busy,
                SyncIcons.Sync,
                stringResource(R.string.sync_status_resuming),
                stringResource(R.string.sync_status_resuming_detail),
                StatusAction.SyncNow,
            )

        failure != null ->
            StatusLook(
                Tone.Warn,
                SyncIcons.SyncProblem,
                stringResource(R.string.sync_status_failed),
                errorMessage(failure),
                if (failure == ErrorCode.SyncClockPoisoned) StatusAction.Rotate else StatusAction.SyncNow,
            )

        status.unpushed > 0 ->
            StatusLook(
                Tone.Warn,
                SyncIcons.CloudUpload,
                pluralStringResource(R.plurals.sync_status_waiting, status.unpushed.toCount(), status.unpushed),
                waitingSummary(schedule),
                StatusAction.SyncNow,
            )

        else -> StatusLook(
            Tone.Good,
            SyncIcons.CloudDone,
            stringResource(R.string.sync_status_up_to_date),
            upToDateDetail(activity, schedule),
            StatusAction.SyncNow,
        )
    }
}

@Composable
private fun upToDateDetail(activity: SyncActivity, schedule: SyncSchedule): String = when (activity) {
    is SyncActivity.Done ->
        stringResource(
            R.string.sync_status_done_detail,
            pluralStringResource(R.plurals.sync_received, activity.pulled.toCount(), activity.pulled),
            pluralStringResource(R.plurals.sync_sent, activity.pushed.toCount(), activity.pushed),
        )

    else -> upToDateSummary(schedule)
}

@Composable
private fun stoppedLook(code: ErrorCode): StatusLook = when (stopKindOf(code)) {
    StopKind.SignInAgain ->
        StatusLook(
            Tone.Bad,
            SyncIcons.PauseCircle,
            stringResource(R.string.sync_status_paused),
            errorMessage(code),
            StatusAction.SignInAgain,
        )

    StopKind.Rollback ->
        StatusLook(
            Tone.Bad,
            SyncIcons.SyncProblem,
            stringResource(R.string.sync_status_stopped),
            stringResource(R.string.sync_rollback_explained),
            StatusAction.Reset,
        )

    StopKind.Tampered, StopKind.Other ->
        StatusLook(
            Tone.Bad,
            SyncIcons.SyncProblem,
            stringResource(R.string.sync_status_stopped),
            errorMessage(code),
            null,
        )
}

private fun LazyListScope.devices(state: SyncHubState, actions: SyncActions) {
    val devices = state.devices
    if (devices == DevicesUi.Hidden) return
    item(key = KEY_DEVICES_HEADER) { PreferenceGroupHeader(title = stringResource(R.string.sync_group_devices)) }
    when (devices) {
        DevicesUi.Hidden -> Unit

        DevicesUi.Loading ->
            item(key = KEY_DEVICES_LOADING) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(SpinnerSize), strokeWidth = SpinnerStroke)
                }
            }

        is DevicesUi.Failed ->
            item(key = KEY_DEVICES_FAILED) {
                TextPreferenceWidget(
                    title = stringResource(R.string.sync_devices_failed),
                    subtitle = stringResource(R.string.sync_devices_failed_detail, errorMessage(devices.code)),
                    icon = AkonIcons.Replay,
                    onPreferenceClick = actions.onReloadDevices,
                )
            }

        is DevicesUi.Loaded -> items(devices.rows, key = {
            it.id
        }) { row -> DeviceItem(row, actions, Modifier.animateItem()) }
    }
}

@Composable
private fun DeviceItem(row: DeviceRow, actions: SyncActions, modifier: Modifier) {
    val locale = currentLocale()
    TextPreferenceWidget(
        modifier = modifier.testTag(TestTags.SYNC_DEVICE_PREFIX + row.id),
        title =
        if (row.current) {
            stringResource(R.string.sync_device_this)
        } else {
            stringResource(R.string.sync_device_added, day(row.added, locale))
        },
        subtitle =
        when {
            row.current -> stringResource(R.string.sync_device_added, day(row.added, locale))
            row.lastSeen != null -> stringResource(R.string.sync_device_seen, day(row.lastSeen, locale))
            else -> stringResource(R.string.sync_device_never_seen)
        },
        icon = SyncIcons.Smartphone,
        widget =
        if (row.current) {
            null
        } else {
            {
                IconButton(
                    onClick = { actions.onRemove(row.id) },
                    modifier = Modifier.testTag(TestTags.SYNC_DEVICE_REMOVE_PREFIX + row.id),
                ) {
                    Icon(
                        imageVector = AkonIcons.Close,
                        contentDescription = stringResource(R.string.sync_remove_device),
                    )
                }
            }
        },
    )
}

private fun day(date: LocalDate, locale: Locale): String = DateFormats.format(date, DateSkeleton.DayYear, locale)

@Composable
private fun SecurityGroup(actions: SyncActions) {
    Column {
        PreferenceGroupHeader(title = stringResource(R.string.sync_group_security))
        TextPreferenceWidget(
            modifier = Modifier.testTag(TestTags.SYNC_CHANGE_PASSPHRASE_ROW),
            title = stringResource(R.string.sync_change_title),
            subtitle = stringResource(R.string.sync_change_summary),
            icon = SyncIcons.Password,
            onPreferenceClick = actions.onChangePassphrase,
        )
        TextPreferenceWidget(
            modifier = Modifier.testTag(TestTags.SYNC_REPLACE_KEY),
            title = stringResource(R.string.sync_make_new_key),
            subtitle = stringResource(R.string.sync_replace_key_summary),
            icon = SyncIcons.Key,
            onPreferenceClick = actions.onReplaceKey,
        )
        TextPreferenceWidget(
            modifier = Modifier.testTag(TestTags.SYNC_ROTATE_ROW),
            title = stringResource(R.string.sync_rotate_keys),
            subtitle = stringResource(R.string.sync_rotate_summary),
            icon = SyncIcons.LockReset,
            onPreferenceClick = actions.onRotate,
        )
    }
}

@Composable
private fun ThisDeviceGroup(schedule: SyncSchedule?, actions: SyncActions) {
    Column {
        PreferenceGroupHeader(title = stringResource(R.string.sync_group_this_device))
        if (schedule != null) {
            TextPreferenceWidget(
                modifier = Modifier.testTag(TestTags.SYNC_SCHEDULE),
                title = stringResource(R.string.sync_schedule_title),
                subtitle = scheduleSummary(schedule),
                icon = SyncIcons.Sync,
                widget = { ChevronWidget() },
                onPreferenceClick = actions.onSchedule,
            )
        }
        TextPreferenceWidget(
            modifier = Modifier.testTag(TestTags.SYNC_SIGN_OUT),
            title = stringResource(R.string.sync_sign_out),
            subtitle = stringResource(R.string.sync_sign_out_summary),
            icon = SyncIcons.Logout,
            onPreferenceClick = actions.onSignOut,
        )
        TextPreferenceWidget(
            modifier = Modifier.testTag(TestTags.SYNC_DELETE),
            title = stringResource(R.string.sync_delete_title),
            subtitle = stringResource(R.string.sync_delete_summary),
            icon = AkonIcons.Delete,
            iconTint = MaterialTheme.colorScheme.error,
            onPreferenceClick = actions.onDelete,
        )
    }
}
