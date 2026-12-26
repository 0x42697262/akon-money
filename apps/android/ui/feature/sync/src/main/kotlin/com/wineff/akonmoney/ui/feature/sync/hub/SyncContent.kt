package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.Body
import com.wineff.akonmoney.ui.feature.sync.common.Bullet
import com.wineff.akonmoney.ui.feature.sync.common.Headline
import com.wineff.akonmoney.ui.feature.sync.common.Hero
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import com.wineff.akonmoney.ui.feature.sync.common.KeyPage
import com.wineff.akonmoney.ui.feature.sync.common.NoteTone
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SecondaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SyncPage
import com.wineff.akonmoney.ui.feature.sync.common.stageTransition

@Composable
fun SyncContent(
    state: SyncHubState,
    passphrase: TextFieldState,
    deleteWord: TextFieldState,
    lastGroup: TextFieldState,
    serverAddress: String?,
    actions: SyncActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    AnimatedContent(targetState = state.key, contentKey = { it != null }, transitionSpec = stageTransition()) { key ->
        if (key != null) {
            KeyPage(key, lastGroup, state.status?.accountName, serverAddress, actions.key, snackbarHostState)
        } else {
            HubPages(state, actions, snackbarHostState)
        }
    }
    HubDialog(state, passphrase, deleteWord, actions)
}

@Composable
private fun HubPages(state: SyncHubState, actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    AnimatedContent(
        targetState = state.page,
        transitionSpec = { fadeIn().togetherWith(fadeOut()) },
    ) { page ->
        when (page) {
            HubPage.Loading -> LoadingScreen()
            HubPage.Error -> ErrorScreen(onRetry = actions.onRetry)
            HubPage.NotConfigured -> NotConfiguredPage(actions, snackbarHostState)
            HubPage.SignedOut -> IntroPage(actions, snackbarHostState)
            HubPage.IdentityUnknown -> IdentityUnknownPage(state, actions, snackbarHostState)
            HubPage.SignOutUnfinished -> SignOutUnfinishedPage(state, actions, snackbarHostState)
            HubPage.AccountDeleted -> AccountDeletedPage(state, actions, snackbarHostState)
            HubPage.Account -> AccountPage(state, actions, snackbarHostState)
        }
    }
}

@Composable
private fun host(snackbarHostState: SnackbarHostState?): (@Composable () -> Unit)? =
    snackbarHostState?.let { hostState -> { SnackbarHost(hostState) } }

@Composable
private fun NotConfiguredPage(actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    SyncPage(
        stringResource(R.string.sync_title),
        actions.onBack,
        host(snackbarHostState),
        TestTags.SYNC_NOT_CONFIGURED,
    ) {
        Hero(icon = SyncIcons.CloudOff, tone = NoteTone.Neutral)
        Headline(text = stringResource(R.string.sync_not_configured_title))
        Body(text = stringResource(R.string.sync_not_configured_body), center = true)
    }
}

@Composable
private fun IntroPage(actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    SyncPage(stringResource(R.string.sync_title), actions.onBack, host(snackbarHostState), TestTags.SYNC_INTRO) {
        Hero(icon = SyncIcons.Cloud)
        Headline(text = stringResource(R.string.sync_intro_headline))
        Bullet(icon = SyncIcons.Lock, text = stringResource(R.string.sync_intro_encrypted))
        Bullet(icon = SyncIcons.Smartphone, text = stringResource(R.string.sync_intro_devices))
        Bullet(icon = SyncIcons.Key, text = stringResource(R.string.sync_intro_secrets))
        PrimaryButton(
            text = stringResource(R.string.sync_create_title),
            onClick = actions.onCreate,
            testTag = TestTags.SYNC_INTRO_CREATE,
        )
        SecondaryButton(
            text = stringResource(R.string.sync_intro_sign_in),
            onClick = { actions.onSignIn("") },
            testTag = TestTags.SYNC_INTRO_SIGN_IN,
        )
        Body(text = stringResource(R.string.sync_intro_optional), center = true)
        TextButton(onClick = actions.onPrivacy, modifier = Modifier.testTag(TestTags.SYNC_PRIVACY)) {
            Text(text = stringResource(R.string.sync_privacy_title))
        }
    }
}

@Composable
private fun IdentityUnknownPage(state: SyncHubState, actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    SyncPage(
        stringResource(R.string.sync_title),
        actions.onBack,
        host(snackbarHostState),
        TestTags.SYNC_IDENTITY_UNKNOWN,
    ) {
        Hero(icon = SyncIcons.SyncProblem, tone = NoteTone.Warning)
        Headline(text = stringResource(R.string.sync_identity_unknown_title))
        Body(text = stringResource(R.string.sync_identity_unknown_body), center = true)
        PrimaryButton(
            text = stringResource(R.string.sync_sign_in_again),
            onClick = { actions.onSignIn(state.status?.accountName.orEmpty()) },
            testTag = TestTags.SYNC_SIGN_IN_AGAIN,
        )
    }
}

@Composable
private fun SignOutUnfinishedPage(state: SyncHubState, actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    SyncPage(
        stringResource(R.string.sync_title),
        actions.onBack,
        host(snackbarHostState),
        TestTags.SYNC_SIGN_OUT_UNFINISHED,
    ) {
        Hero(icon = SyncIcons.Logout, tone = NoteTone.Warning)
        Headline(text = stringResource(R.string.sync_sign_out_unfinished_title))
        Body(text = stringResource(R.string.sync_sign_out_unfinished_body), center = true)
        PrimaryButton(
            text = stringResource(R.string.sync_finish_sign_out),
            onClick = actions.onFinishSignOut,
            busy = state.task == HubTask.SigningOut,
            testTag = TestTags.SYNC_FINISH_SIGN_OUT,
        )
    }
}

@Composable
private fun AccountDeletedPage(state: SyncHubState, actions: SyncActions, snackbarHostState: SnackbarHostState?) {
    SyncPage(
        stringResource(R.string.sync_title),
        actions.onBack,
        host(snackbarHostState),
        TestTags.SYNC_ACCOUNT_DELETED,
    ) {
        Hero(icon = SyncIcons.CloudOff, tone = NoteTone.Danger)
        Headline(text = stringResource(R.string.sync_account_deleted_title))
        Body(text = stringResource(R.string.sync_account_deleted_body), center = true)
        PrimaryButton(
            text = stringResource(R.string.sync_keep_data),
            onClick = actions.onKeepData,
            busy = state.task == HubTask.SigningOut,
            testTag = TestTags.SYNC_KEEP_DATA,
        )
        Body(text = stringResource(R.string.sync_account_deleted_next), center = true)
    }
}
