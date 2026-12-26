package com.wineff.akonmoney.ui.feature.sync.common

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.allCaps
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val KeyShape = RoundedCornerShape(12.dp)
private val GroupWidth = 84.dp
private val LastGroupWidth = 220.dp
private val SmallIconSize = 18.dp
private const val SLIDE_FRACTION = 4
private const val LAST_GROUP_LENGTH = 5
private const val STEP_MILLIS = 240

@Stable
class KeyActions(
    val onStored: () -> Unit = {},
    val onShowAgain: () -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onAskLeave: () -> Unit = {},
    val onStay: () -> Unit = {},
    val onLeave: () -> Unit = {},
)

@Composable
fun KeyPage(
    ui: RecoveryKeyUi,
    lastGroup: TextFieldState,
    accountName: String?,
    serverAddress: String?,
    actions: KeyActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    SecureWindow()
    BackHandler(onBack = actions.onAskLeave)
    val groups = remember(ui.key) { ui.key.groups() }
    SyncPage(
        title = stringResource(
            if (ui.step ==
                KeyStep.Show
            ) {
                R.string.sync_key_title
            } else {
                R.string.sync_key_confirm_title
            },
        ),
        onBack = null,
        snackbarHost = snackbarHostState?.let { host -> { SnackbarHost(host) } },
        listTag = TestTags.SYNC_KEY_PAGE,
    ) {
        AnimatedContent(
            targetState = ui.step,
            transitionSpec = {
                val forward = targetState == KeyStep.Confirm
                (
                    slideInHorizontally(tween(STEP_MILLIS)) { width ->
                        if (forward) width / SLIDE_FRACTION else -width / SLIDE_FRACTION
                    } + fadeIn()
                    )
                    .togetherWith(fadeOut(tween(STEP_MILLIS / 2)))
            },
        ) { step ->
            when (step) {
                KeyStep.Show -> KeyShowStep(groups, accountName, serverAddress, actions)
                KeyStep.Confirm -> KeyConfirmStep(ui, groups.size, lastGroup, actions)
            }
        }
    }
    if (ui.leaving) LeaveKeyDialog(actions)
}

@Composable
private fun KeyShowStep(groups: List<String>, accountName: String?, serverAddress: String?, actions: KeyActions) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose { clearCopiedRecoveryKey(context) } }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
        Body(text = stringResource(R.string.sync_key_intro))
        KeyGrid(groups)
        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            OutlinedButton(
                onClick = {
                    copyRecoveryKey(context, groups)
                    scope.launch {
                        delay(SyncUiConstants.CLIPBOARD_CLEAR_MILLIS)
                        clearCopiedRecoveryKey(context)
                    }
                },
                modifier = Modifier.weight(1f).testTag(TestTags.SYNC_KEY_COPY),
            ) {
                Icon(
                    imageVector = AkonIcons.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(SmallIconSize),
                )
                Text(
                    text = stringResource(R.string.sync_key_copy),
                    modifier = Modifier.padding(start = MaterialTheme.padding.small),
                )
            }
            OutlinedButton(
                onClick = {
                    val sheet = printableSheet(resources, groups, accountName, serverAddress)
                    printRecoveryKey(context, resources.getString(R.string.sync_key_print_job), sheet)
                },
                modifier = Modifier.weight(1f).testTag(TestTags.SYNC_KEY_PRINT),
            ) {
                Icon(imageVector = SyncIcons.Print, contentDescription = null, modifier = Modifier.size(SmallIconSize))
                Text(
                    text = stringResource(R.string.sync_key_print),
                    modifier = Modifier.padding(start = MaterialTheme.padding.small),
                )
            }
        }
        Text(
            text = stringResource(R.string.sync_key_copy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ScreenshotsBlocked()
        PrimaryButton(
            text = stringResource(R.string.sync_key_stored),
            onClick = actions.onStored,
            testTag = TestTags.SYNC_KEY_STORED,
        )
    }
}

@Composable
private fun KeyGrid(groups: List<String>) {
    Surface(
        shape = KeyShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        FlowRow(
            modifier = Modifier.padding(MaterialTheme.padding.medium).testTag(TestTags.SYNC_KEY_GROUPS),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            groups.forEachIndexed { index, group ->
                Column(
                    modifier = Modifier.widthIn(min = GroupWidth),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = group,
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                    Text(
                        text = (index + 1).toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScreenshotsBlocked() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = SyncIcons.VisibilityOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(SmallIconSize),
        )
        Text(
            text = stringResource(R.string.sync_key_screenshots_blocked),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KeyConfirmStep(ui: RecoveryKeyUi, groupCount: Int, lastGroup: TextFieldState, actions: KeyActions) {
    Column(
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Body(text = stringResource(R.string.sync_key_confirm_intro, groupCount))
        OutlinedTextField(
            state = lastGroup,
            modifier = Modifier.widthIn(max = LastGroupWidth).fillMaxWidth().testTag(TestTags.SYNC_KEY_LAST_GROUP),
            enabled = !ui.busy,
            textStyle =
            MaterialTheme.typography.headlineSmall.merge(
                TextStyle(fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center),
            ),
            label = { Text(text = stringResource(R.string.sync_key_last_group, groupCount)) },
            isError = ui.error != null,
            supportingText = ui.error?.let { code -> { Text(text = errorMessage(code)) } },
            inputTransformation = InputTransformation.maxLength(LAST_GROUP_LENGTH).allCaps(KeyInputLocale),
            keyboardOptions =
            KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = KeyboardActionHandler { actions.onConfirm() },
        )
        PrimaryButton(
            text = stringResource(R.string.sync_key_confirm),
            onClick = actions.onConfirm,
            busy = ui.busy,
            testTag = TestTags.SYNC_KEY_CONFIRM,
        )
        TextButton(
            onClick = actions.onShowAgain,
            enabled = !ui.busy,
            modifier = Modifier.testTag(TestTags.SYNC_KEY_SHOW_AGAIN),
        ) {
            Text(text = stringResource(R.string.sync_key_show_again))
        }
    }
}

@Composable
private fun LeaveKeyDialog(actions: KeyActions) {
    AlertDialog(
        onDismissRequest = actions.onStay,
        title = { Text(text = stringResource(R.string.sync_key_leave_title)) },
        text = { Text(text = stringResource(R.string.sync_key_leave_text)) },
        confirmButton = {
            TextButton(onClick = actions.onStay) { Text(text = stringResource(R.string.sync_key_leave_stay)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onLeave, modifier = Modifier.testTag(TestTags.SYNC_KEY_LEAVE)) {
                Text(text = stringResource(R.string.sync_key_leave_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

private fun printableSheet(
    resources: Resources,
    groups: List<String>,
    accountName: String?,
    serverAddress: String?,
): RecoveryKeySheet = RecoveryKeySheet(
    title = resources.getString(R.string.sync_key_sheet_title),
    details =
    listOfNotNull(
        accountName?.let { resources.getString(R.string.sync_key_sheet_account, it) },
        serverAddress?.let { resources.getString(R.string.sync_key_sheet_server, it) },
    ),
    groups = groups,
    instructions =
    listOf(
        resources.getString(R.string.sync_key_sheet_use),
        resources.getString(R.string.sync_key_sheet_keep),
    ),
)
