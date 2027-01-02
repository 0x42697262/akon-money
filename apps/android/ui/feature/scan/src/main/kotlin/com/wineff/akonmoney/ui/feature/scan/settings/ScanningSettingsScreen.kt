package com.wineff.akonmoney.ui.feature.scan.settings

import android.os.Build
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.model.ScanSpeed
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.core.settings.widget.ListPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.SwitchPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R
import java.util.Locale

private val ProgressSize = 24.dp
private const val MILLIS_PER_SECOND = 1000.0
private const val SECONDS_FORMAT = "%.1f"

@Stable
class ScanningActions(
    val onBack: () -> Unit = {},
    val onSuggestTags: (Boolean) -> Unit = {},
    val onReader: (ScanReader) -> Unit = {},
    val onDetail: (ScanDetail) -> Unit = {},
    val onLayout: (ScanReviewLayout) -> Unit = {},
    val onTestSpeed: () -> Unit = {},
    val onDismissResult: () -> Unit = {},
)

@Composable
fun ScanningSettingsScreen() {
    val viewModel = routeViewModel<ScanningSettingsViewModel>(Route.SettingsScanning)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ScanningEvent.Error -> snackbarHostState.showSnackbar(errorMessage(resources, event.code))
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            ScanningActions(
                onBack = navigator::back,
                onSuggestTags = viewModel::setSuggestTags,
                onReader = viewModel::setReader,
                onDetail = viewModel::setDetail,
                onLayout = viewModel::setLayout,
                onTestSpeed = viewModel::testSpeed,
                onDismissResult = viewModel::dismissResult,
            )
        }
    ScanningSettingsContent(state, actions, snackbarHostState)
}

@Composable
fun ScanningSettingsContent(state: ScanningState, actions: ScanningActions, snackbarHostState: SnackbarHostState) {
    Scaffold(
        topBar = {
            AppBar(title = stringResource(R.string.scanning_title), navigateUp = actions.onBack, scrollBehavior = it)
        },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding).testTag(TestTags.SETTINGS_SCANNING)) {
            item { PreferenceGroupHeader(title = stringResource(R.string.scanning_group_scanning)) }
            item {
                SwitchPreferenceWidget(
                    title = stringResource(R.string.scanning_suggest_tags),
                    subtitle = stringResource(R.string.scanning_suggest_tags_text),
                    checked = state.settings.suggestTags,
                    onCheckedChanged = actions.onSuggestTags,
                    modifier = Modifier.testTag(TestTags.SCANNING_SUGGEST_TAGS),
                )
            }
            item { DetailRow(state.settings.detail, actions.onDetail) }
            item { LayoutRow(state.settings.layout, actions.onLayout) }
            item { PreferenceGroupHeader(title = stringResource(R.string.scanning_group_reader)) }
            item { ReaderRow(state.settings.reader, actions.onReader) }
            item { PreferenceGroupHeader(title = stringResource(R.string.scanning_group_phone)) }
            item { TestSpeedRow(state, actions.onTestSpeed) }
            item {
                Text(
                    text = stringResource(R.string.scanning_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(MaterialTheme.padding.medium),
                )
            }
        }
    }
    val speed = state.lastSpeed
    if (state.showResult && speed != null) SpeedDialog(speed, actions.onDismissResult)
}

@Composable
private fun ReaderRow(reader: ScanReader, onReader: (ScanReader) -> Unit) {
    val entries =
        mapOf(
            ScanReader.Automatic to stringResource(R.string.scanning_reader_automatic),
            ScanReader.Small to stringResource(R.string.scanning_reader_small),
            ScanReader.Tiny to stringResource(R.string.scanning_reader_tiny),
        )
    Row(modifier = Modifier.testTag(TestTags.SCANNING_READER)) {
        ListPreferenceWidget(
            value = reader,
            title = stringResource(R.string.scanning_reader),
            subtitle = if (reader ==
                ScanReader.Automatic
            ) {
                stringResource(R.string.scanning_reader_automatic_text)
            } else {
                entries[reader]
            },
            icon = null,
            entries = entries,
            onValueChange = onReader,
        )
    }
}

@Composable
private fun DetailRow(detail: ScanDetail, onDetail: (ScanDetail) -> Unit) {
    val entries =
        mapOf(
            ScanDetail.Minimal to stringResource(R.string.scanning_detail_minimal),
            ScanDetail.Standard to stringResource(R.string.scanning_detail_standard),
            ScanDetail.Detailed to stringResource(R.string.scanning_detail_detailed),
            ScanDetail.Technical to stringResource(R.string.scanning_detail_technical),
        )
    val subtitle =
        when (detail) {
            ScanDetail.Minimal -> R.string.scanning_detail_minimal_text
            ScanDetail.Standard -> R.string.scanning_detail_standard_text
            ScanDetail.Detailed -> R.string.scanning_detail_detailed_text
            ScanDetail.Technical -> R.string.scanning_detail_technical_text
        }
    Row(modifier = Modifier.testTag(TestTags.SCANNING_DETAIL)) {
        ListPreferenceWidget(
            value = detail,
            title = stringResource(R.string.scanning_detail),
            subtitle = stringResource(subtitle),
            icon = null,
            entries = entries,
            onValueChange = onDetail,
        )
    }
}

@Composable
private fun LayoutRow(layout: ScanReviewLayout, onLayout: (ScanReviewLayout) -> Unit) {
    val entries =
        mapOf(
            ScanReviewLayout.Sections to stringResource(R.string.scanning_layout_sections),
            ScanReviewLayout.Tabs to stringResource(R.string.scanning_layout_tabs),
        )
    val subtitle =
        if (layout == ScanReviewLayout.Sections) {
            R.string.scanning_layout_sections_text
        } else {
            R.string.scanning_layout_tabs_text
        }
    Row(modifier = Modifier.testTag(TestTags.SCANNING_LAYOUT)) {
        ListPreferenceWidget(
            value = layout,
            title = stringResource(R.string.scanning_layout),
            subtitle = stringResource(subtitle),
            icon = null,
            entries = entries,
            onValueChange = onLayout,
        )
    }
}

@Composable
private fun TestSpeedRow(state: ScanningState, onTestSpeed: () -> Unit) {
    val speed = state.lastSpeed
    TextPreferenceWidget(
        title = stringResource(R.string.scanning_test_speed),
        subtitle =
        when {
            state.testing -> stringResource(R.string.scanning_testing)
            speed != null -> stringResource(R.string.scanning_last_test, seconds(speed.readMillis + speed.parseMillis))
            else -> stringResource(R.string.scanning_test_speed_text)
        },
        icon = ScanIcons.Speed,
        widget = if (state.testing) ({ CircularProgressIndicator(modifier = Modifier.size(ProgressSize)) }) else null,
        enabled = !state.testing,
        onPreferenceClick = onTestSpeed,
        modifier = Modifier.testTag(TestTags.SCANNING_TEST_SPEED),
    )
}

@Composable
fun SpeedDialog(speed: ScanSpeed, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.scanning_test_result_title)) },
        text = {
            Text(
                text =
                stringResource(
                    R.string.scanning_test_result,
                    seconds(speed.readMillis + speed.parseMillis),
                    speed.rows,
                    seconds(speed.readMillis),
                    seconds(speed.parseMillis),
                    Build.MANUFACTURER + " " + Build.MODEL,
                ),
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.review_date_ok)) } },
    )
}

private fun seconds(millis: Long): String = String.format(Locale.US, SECONDS_FORMAT, millis / MILLIS_PER_SECOND)
