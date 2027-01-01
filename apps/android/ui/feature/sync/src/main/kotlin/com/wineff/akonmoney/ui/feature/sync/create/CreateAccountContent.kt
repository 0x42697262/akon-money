package com.wineff.akonmoney.ui.feature.sync.create

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.allCaps
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.SettingScreen
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.ErrorLine
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncPage
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import com.wineff.akonmoney.ui.feature.sync.common.KeyGroupBreaks
import com.wineff.akonmoney.ui.feature.sync.common.KeyInputLocale
import com.wineff.akonmoney.ui.feature.sync.common.KeyLostPage
import com.wineff.akonmoney.ui.feature.sync.common.KeyPage
import com.wineff.akonmoney.ui.feature.sync.common.NameField
import com.wineff.akonmoney.ui.feature.sync.common.NoteCard
import com.wineff.akonmoney.ui.feature.sync.common.NoteTone
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeterView
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SecretField
import com.wineff.akonmoney.ui.feature.sync.common.SecureWindow
import com.wineff.akonmoney.ui.feature.sync.common.SyncPage
import com.wineff.akonmoney.ui.feature.sync.common.isInviteError
import com.wineff.akonmoney.ui.feature.sync.common.isNameError
import com.wineff.akonmoney.ui.feature.sync.common.isPassphraseError
import com.wineff.akonmoney.ui.feature.sync.common.shakeOn
import com.wineff.akonmoney.ui.feature.sync.common.stageTransition

@Stable
class CreateFields(
    val passphrase: TextFieldState,
    val confirmation: TextFieldState,
    val lastGroup: TextFieldState,
    val invite: TextFieldState = TextFieldState(),
)

@Stable
class CreateActions(
    val onBack: () -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onCreate: () -> Unit = {},
    val onSignInInstead: () -> Unit = {},
    val onMakeNewKey: () -> Unit = {},
    val onRetrySync: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val onRemoveSetting: (String) -> Unit = {},
    val onAskRemoveSetting: (String) -> Unit = {},
    val onCancelRemoveSetting: () -> Unit = {},
    val onDismissOversized: () -> Unit = {},
    val key: KeyActions = KeyActions(),
)

@Composable
fun CreateAccountContent(
    state: CreateState,
    fields: CreateFields,
    serverAddress: String?,
    actions: CreateActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    val key = state.key
    AnimatedContent(
        targetState = state.stage,
        contentKey = { it::class },
        transitionSpec = stageTransition(),
    ) { stage ->
        when (stage) {
            is CreateStage.Form -> CreateForm(state, stage, fields, actions, snackbarHostState)

            CreateStage.Key ->
                if (key != null) {
                    KeyPage(key, fields.lastGroup, state.accountName, serverAddress, actions.key, snackbarHostState)
                }

            is CreateStage.KeyLost ->
                KeyLostPage(fields.passphrase, stage.busy, stage.error, actions.onMakeNewKey, actions.onFinish)

            is CreateStage.Syncing -> FirstSyncPage(stage.sync, actions.onRetrySync, actions.onFinish)
        }
    }
    state.oversized?.let { OversizedDialog(it, actions) }
}

@Composable
private fun CreateForm(
    state: CreateState,
    stage: CreateStage.Form,
    fields: CreateFields,
    actions: CreateActions,
    snackbarHostState: SnackbarHostState?,
) {
    SecureWindow()
    BackHandler(enabled = stage.busy) {}
    val error = stage.error
    SyncPage(
        title = stringResource(R.string.sync_create_title),
        onBack = actions.onBack.takeUnless { stage.busy },
        snackbarHost = snackbarHostState?.let { host -> { SnackbarHost(host) } },
        listTag = TestTags.SYNC_CREATE,
    ) {
        NameField(
            value = state.accountName,
            onValueChange = actions.onNameChange,
            label = stringResource(R.string.sync_account_name),
            error = error?.takeIf { it.isNameError() }?.let { errorMessage(it) },
            enabled = !stage.busy,
            testTag = TestTags.SYNC_ACCOUNT_NAME,
        )
        InviteField(fields.invite, error?.takeIf { it.isInviteError() }, enabled = !stage.busy)
        SecretField(
            state = fields.passphrase,
            label = stringResource(R.string.sync_passphrase),
            error = error?.takeIf { it.isPassphraseError() }?.let { errorMessage(it) },
            enabled = !stage.busy,
            testTag = TestTags.SYNC_PASSPHRASE,
        )
        PassphraseMeterView(state.meter)
        SecretField(
            state = fields.confirmation,
            label = stringResource(R.string.sync_passphrase_confirm),
            error = if (state.mismatch) stringResource(R.string.sync_passphrase_mismatch) else null,
            enabled = !stage.busy,
            imeAction = ImeAction.Done,
            onDone = actions.onCreate,
            testTag = TestTags.SYNC_PASSPHRASE_CONFIRM,
        )
        NoteCard(
            title = stringResource(R.string.sync_create_warning_title),
            text = stringResource(R.string.sync_create_warning),
        )
        CreateFormActions(state, stage, actions)
    }
}

@Composable
private fun CreateFormActions(state: CreateState, stage: CreateStage.Form, actions: CreateActions) {
    val error = stage.error
    if (error == ErrorCode.SyncAlreadyRegistered) {
        NoteCard(text = errorMessage(ErrorCode.SyncAlreadyRegistered), tone = NoteTone.Info, icon = AkonIcons.Info)
        PrimaryButton(
            text = stringResource(R.string.sync_sign_in),
            onClick = actions.onSignInInstead,
            testTag = TestTags.SYNC_SIGN_IN_INSTEAD,
        )
    } else {
        if (error != null && !error.isFieldError()) ErrorLine(error)
        PrimaryButton(
            text = stringResource(R.string.sync_create),
            onClick = actions.onCreate,
            enabled = state.canCreate,
            busy = stage.busy,
            busyText = stringResource(R.string.sync_creating),
            testTag = TestTags.SYNC_SUBMIT,
        )
    }
}

private fun ErrorCode.isFieldError(): Boolean = isNameError() || isPassphraseError() || isInviteError()

@Composable
private fun InviteField(state: TextFieldState, error: ErrorCode?, enabled: Boolean) {
    OutlinedTextField(
        state = state,
        modifier = Modifier.fillMaxWidth().shakeOn(error).testTag(TestTags.SYNC_INVITE_CODE),
        enabled = enabled,
        label = { Text(text = stringResource(R.string.sync_invite_code)) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        isError = error != null,
        supportingText = {
            Text(text = error?.let { errorMessage(it) } ?: stringResource(R.string.sync_invite_code_optional))
        },
        outputTransformation = KeyGroupBreaks,
        inputTransformation = InputTransformation.allCaps(KeyInputLocale),
        keyboardOptions =
        KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Next,
        ),
    )
}

@Composable
private fun OversizedDialog(dialog: OversizedDialog, actions: CreateActions) {
    AlertDialog(
        onDismissRequest = actions.onDismissOversized,
        modifier = Modifier.testTag(TestTags.SYNC_OVERSIZED_DIALOG),
        title = { Text(text = stringResource(R.string.sync_oversized_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.sync_oversized_intro))
                dialog.values.forEach { value -> OversizedRow(value, dialog.removing == null, actions) }
                dialog.error?.let { Text(text = errorMessage(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onDismissOversized) { Text(text = stringResource(R.string.sync_close)) }
        },
    )
    dialog.confirming?.let { key -> RemoveSettingDialog(key, actions) }
}

@Composable
private fun OversizedRow(value: OversizedValue, enabled: Boolean, actions: CreateActions) {
    val key = value.settingKey
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(text = oversizedLabel(value), modifier = Modifier.weight(1f))
        if (key != null && value.removable) {
            TextButton(
                onClick = { actions.onAskRemoveSetting(key) },
                enabled = enabled,
                modifier = Modifier.testTag(TestTags.SYNC_REMOVE_SETTING_PREFIX + key),
            ) {
                Text(text = stringResource(R.string.sync_oversized_remove))
            }
        }
    }
}

@Composable
private fun RemoveSettingDialog(key: String, actions: CreateActions) {
    AlertDialog(
        onDismissRequest = actions.onCancelRemoveSetting,
        title = { Text(text = stringResource(R.string.sync_oversized_remove_title)) },
        text = { Text(text = stringResource(R.string.sync_oversized_remove_text)) },
        confirmButton = {
            TextButton(
                onClick = { actions.onRemoveSetting(key) },
                modifier = Modifier.testTag(TestTags.SYNC_REMOVE_SETTING_CONFIRM),
            ) {
                Text(text = stringResource(R.string.sync_oversized_remove), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onCancelRemoveSetting) { Text(text = stringResource(R.string.sync_cancel)) }
        },
    )
}

@Composable
private fun oversizedLabel(value: OversizedValue): String {
    val screen = value.screen
    return when {
        value.kind == SyncEntityKind.Expense -> stringResource(R.string.sync_oversized_expense)
        value.kind == SyncEntityKind.Tag -> stringResource(R.string.sync_oversized_tag)
        value.kind == SyncEntityKind.Rate -> stringResource(R.string.sync_oversized_rate)
        value.removable -> stringResource(R.string.sync_oversized_setting_retired)
        screen != null -> stringResource(R.string.sync_oversized_setting_in, stringResource(screenName(screen)))
        else -> stringResource(R.string.sync_oversized_setting_unknown)
    }
}

private fun screenName(screen: SettingScreen): Int = when (screen) {
    SettingScreen.Tags -> R.string.sync_screen_tags
    SettingScreen.Settings -> R.string.sync_screen_settings
    SettingScreen.Currency -> R.string.sync_screen_currency
    SettingScreen.Insights -> R.string.sync_screen_insights
    SettingScreen.Projection -> R.string.sync_screen_projection
    SettingScreen.CompareTags -> R.string.sync_screen_compare
    SettingScreen.UnusualSpending -> R.string.sync_screen_unusual
    SettingScreen.Scenarios -> R.string.sync_screen_scenarios
    SettingScreen.Momentum -> R.string.sync_screen_momentum
    SettingScreen.Impulse -> R.string.sync_screen_impulse
    SettingScreen.LifestyleInflation -> R.string.sync_screen_inflation
    SettingScreen.CsvExport -> R.string.sync_screen_csv_export
}
