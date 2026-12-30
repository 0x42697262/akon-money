package com.wineff.akonmoney.ui.feature.scan.processing

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R
import kotlinx.coroutines.launch

private val GlyphSize = 72.dp
private val StepIconSize = 20.dp
private val StepStroke = 2.dp

@Stable
class ProcessingActions(
    val onCancel: () -> Unit = {},
    val onBackground: () -> Unit = {},
    val onRetry: (ScanFailure) -> Unit = {},
    val onManual: () -> Unit = {},
)

@Composable
fun ScanProcessingScreen() {
    val viewModel = routeViewModel<ProcessingViewModel>(Route.ScanProcessing)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val appSnackbar = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val notifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.keepUsingTheApp() }
    VisibleWhileStarted(viewModel)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ProcessingEvent.OpenReview -> navigator.replace(Route.ScanReview)

                ProcessingEvent.Canceled -> {
                    navigator.back()
                    launch { appSnackbar.showSnackbar(resources.getString(R.string.processing_canceled)) }
                }

                ProcessingEvent.Background -> {
                    navigator.navigate(Route.Home)
                    launch { appSnackbar.showSnackbar(resources.getString(R.string.processing_in_background)) }
                }
            }
        }
    }
    BackHandler(onBack = viewModel::cancel)
    val actions =
        remember(viewModel, navigator) {
            ProcessingActions(
                onCancel = viewModel::cancel,
                onBackground = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.keepUsingTheApp()
                    }
                },
                onRetry = { failure ->
                    val fromCamera = viewModel.state.value.fromCamera
                    viewModel.dismissFailure()
                    val source = if (failure == ScanFailure.NoRows ||
                        !fromCamera
                    ) {
                        ScanSource.Gallery
                    } else {
                        ScanSource.Camera
                    }
                    navigator.replace(Route.ScanCapture(source))
                },
                onManual = {
                    viewModel.dismissFailure()
                    navigator.back()
                    navigator.navigate(Route.AddExpense(ExpenseSeed()))
                },
            )
        }
    ProcessingContent(state, actions)
}

@Composable
private fun VisibleWhileStarted(viewModel: ProcessingViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onVisible(true)
                Lifecycle.Event.ON_STOP -> viewModel.onVisible(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.onVisible(false)
        }
    }
}

@Composable
fun ProcessingContent(state: ProcessingState, actions: ProcessingActions, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = actions.onCancel) {
                        Icon(AkonIcons.Close, contentDescription = stringResource(R.string.scan_close))
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding).testTag(TestTags.SCAN_PROCESSING)) {
            AnimatedContent(targetState = state.failure, label = FAILURE_LABEL) { failure ->
                if (failure == null) Reading(state, actions) else Failure(failure, state.fromCamera, actions)
            }
        }
    }
}

@Composable
private fun Reading(state: ProcessingState, actions: ProcessingActions) {
    Column(
        modifier =
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(
            if (state.step == ProcessingStep.Reading) ScanIcons.PhotoCamera else AkonIcons.ReceiptLong,
            contentDescription = null,
            modifier = Modifier.size(GlyphSize),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(text = stringResource(R.string.processing_headline), style = MaterialTheme.typography.headlineSmall)
        Column(
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Step(
                stringResource(R.string.processing_step_text),
                active = state.step == ProcessingStep.Reading,
                done = state.step != ProcessingStep.Reading,
                fraction = state.fraction,
            )
            Step(
                stringResource(R.string.processing_step_rows),
                active = state.step == ProcessingStep.Understanding,
                done = false,
                fraction = state.fraction,
            )
        }
        LinearProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
        state.secondsLeft?.let {
            Text(
                text = stringResource(R.string.processing_seconds_left, it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            text = stringResource(R.string.processing_info),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(
            onClick = actions.onBackground,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_PROCESSING_BACKGROUND),
        ) { Text(text = stringResource(R.string.processing_background), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun Step(label: String, active: Boolean, done: Boolean, fraction: Float) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Box(modifier = Modifier.size(StepIconSize), contentAlignment = Alignment.Center) {
            when {
                done -> Icon(ScanIcons.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)

                active ->
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.size(StepIconSize),
                        strokeWidth = StepStroke,
                    )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (active ||
                done
            ) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun Failure(failure: ScanFailure, fromCamera: Boolean, actions: ProcessingActions) {
    val title =
        when (failure) {
            ScanFailure.Unreadable -> stringResource(R.string.error_blurry_title)
            ScanFailure.NoRows -> stringResource(R.string.error_no_rows_title)
            is ScanFailure.Error -> stringResource(R.string.error_failed_title)
        }
    val text =
        when (failure) {
            ScanFailure.Unreadable -> stringResource(R.string.error_blurry_text)
            ScanFailure.NoRows -> stringResource(R.string.error_no_rows_text)
            is ScanFailure.Error -> errorMessage(failure.code)
        }
    val retry =
        when (failure) {
            ScanFailure.Unreadable -> if (fromCamera) R.string.error_retake else R.string.error_choose_another
            ScanFailure.NoRows -> R.string.error_choose_another
            is ScanFailure.Error -> R.string.error_try_again
        }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(
            if (failure == ScanFailure.Unreadable) ScanIcons.BlurOn else ScanIcons.SearchOff,
            contentDescription = null,
            modifier = Modifier.size(GlyphSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = {
            actions.onRetry(failure)
        }, modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_ERROR_RETRY)) {
            Text(text = stringResource(retry))
        }
        OutlinedButton(
            onClick = actions.onManual,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_ERROR_MANUAL),
        ) {
            Text(text = stringResource(R.string.error_add_by_hand))
        }
    }
}

private const val FAILURE_LABEL = "failure"
