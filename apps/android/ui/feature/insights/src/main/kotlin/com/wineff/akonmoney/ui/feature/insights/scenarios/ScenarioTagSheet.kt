package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.R

private val PanelShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val HandleShape = RoundedCornerShape(2.dp)
private val SwipeClose = 80.dp
private val HeaderAvatar = 32.dp
private val HeaderGlyph = 18.dp
private const val SCRIM_ALPHA = 0.32f
private const val SNAP = 0.5f

@Composable
internal fun TagPanel(sheet: TagSheetUi?, actions: ScenariosActions) {
    AnimatedVisibility(visible = sheet != null, enter = fadeIn(), exit = fadeOut()) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    actions.onCloseSheet()
                },
        )
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = sheet != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            val last = remember { LastSheet() }
            val shown = sheet?.also { last.value = it } ?: last.value
            shown?.let { DraggablePanel(it, actions) }
        }
    }
}

private class LastSheet {
    var value: TagSheetUi? = null
}

@Composable
private fun DraggablePanel(sheet: TagSheetUi, actions: ScenariosActions) {
    var drag by remember { mutableFloatStateOf(0f) }
    val close = with(LocalDensity.current) { SwipeClose.toPx() }
    val state = rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) }
    Surface(
        modifier =
        Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, drag.toInt()) }
            .testTag(TestTags.SCENARIOS_TAG_SHEET),
        shape = PanelShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.navigationBarsPadding().imePadding()) {
            Box(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .draggable(
                        state = state,
                        orientation = Orientation.Vertical,
                        onDragStopped = {
                            if (drag > close) actions.onCloseSheet()
                            drag = 0f
                        },
                    ).padding(vertical = MaterialTheme.padding.medium),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(HandleWidth)
                        .height(HandleHeight)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant, HandleShape),
                )
            }
            TagSheetContent(sheet, actions)
        }
    }
}

@Composable
internal fun TagSheetContent(sheet: TagSheetUi, actions: ScenariosActions) {
    val sides = Modifier.padding(horizontal = MaterialTheme.padding.large)
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = MaterialTheme.padding.medium)) {
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).then(sides),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                TagAvatar(sheet.tag.color(), sheet.tag.glyph(), size = HeaderAvatar, iconSize = HeaderGlyph)
                Text(sheet.name, style = MaterialTheme.typography.titleLarge)
            }
            ModeChips(sheet.mode, actions.onMode)
            when (sheet.mode) {
                ScenarioRuleKind.Multiplier -> CutControls(sheet, actions.onCut)
                ScenarioRuleKind.CapMonthly -> CapControls(sheet, actions)
                ScenarioRuleKind.ZeroMonths -> PauseControls(sheet, actions.onPause)
                null -> ChooseNote(sheet.combined)
            }
        }
        Column(
            modifier = sides.padding(top = MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Preview(sheet)
            SheetButtons(sheet, actions)
        }
    }
}

@Composable
private fun ModeChips(mode: ScenarioRuleKind?, onMode: (ScenarioRuleKind) -> Unit) {
    val labels =
        listOf(
            ScenarioRuleKind.Multiplier to R.string.scenarios_mode_cut,
            ScenarioRuleKind.CapMonthly to R.string.scenarios_mode_cap,
            ScenarioRuleKind.ZeroMonths to R.string.scenarios_mode_pause,
        )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        labels.forEach { (kind, label) ->
            FilterChip(
                selected = mode == kind,
                onClick = { onMode(kind) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.testTag(TestTags.SCENARIOS_MODE_PREFIX + kind.name),
            )
        }
    }
}

@Composable
private fun ChooseNote(combined: Int) {
    val text =
        if (combined > 1) {
            pluralStringResource(R.plurals.scenarios_combined_note, combined, combined)
        } else {
            stringResource(R.string.scenarios_choose_mode)
        }
    HintText(text)
}

@Composable
private fun CutControls(sheet: TagSheetUi, onCut: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        sheet.quickCuts.forEach { cut ->
            FilterChip(
                selected = sheet.cutPct == cut,
                onClick = { onCut(cut) },
                label = {
                    Text(
                        if (cut >= ScenariosConstants.WHOLE_PERCENT) {
                            stringResource(R.string.scenarios_cut_all)
                        } else {
                            stringResource(R.string.scenarios_cut_chip, cut)
                        },
                    )
                },
                modifier = Modifier.testTag(TestTags.SCENARIOS_CUT_PREFIX + cut),
            )
        }
    }
    val steps = (ScenariosConstants.WHOLE_PERCENT / sheet.cutStep.coerceAtLeast(1)) - 1
    val label = changeText(cutWords(sheet.cutPct))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = sheet.cutPct.coerceIn(0, ScenariosConstants.WHOLE_PERCENT).toFloat(),
            onValueChange = { onCut((it + SNAP).toInt()) },
            valueRange = 0f..ScenariosConstants.WHOLE_PERCENT.toFloat(),
            steps = steps.coerceAtLeast(0),
            colors = quietTicks(),
            modifier = Modifier.weight(1f).semantics {
                contentDescription = label
            }.testTag(TestTags.SCENARIOS_CUT_SLIDER),
        )
        Text(
            label,
            modifier = Modifier.padding(start = MaterialTheme.padding.small),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun CapControls(sheet: TagSheetUi, actions: ScenariosActions) {
    OutlinedTextField(
        value = sheet.capText,
        onValueChange = actions.onCapText,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.SCENARIOS_CAP_FIELD),
        label = { Text(stringResource(R.string.scenarios_cap_field)) },
        prefix = { Text(sheet.symbol) },
        suffix = { Text(stringResource(R.string.scenarios_a_month)) },
        singleLine = true,
        isError = sheet.capError != null,
        supportingText = sheet.capError?.let { code -> { Text(errorMessage(code)) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        visualTransformation = GroupedDigits,
    )
    val step = sheet.capStepMinor.coerceAtLeast(1L)
    val stops = (sheet.capMaxMinor / step).toInt().coerceAtLeast(1)
    val position = (sheet.capMinor.coerceIn(0L, sheet.capMaxMinor) / step).toInt()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = position.toFloat(),
            onValueChange = { actions.onCap((it + SNAP).toInt() * step) },
            valueRange = 0f..stops.toFloat(),
            steps = (stops - 1).coerceAtLeast(0),
            colors = quietTicks(),
            modifier = Modifier.weight(1f).testTag(TestTags.SCENARIOS_CAP_SLIDER),
        )
        Text(
            sheet.capChosen,
            modifier = Modifier.padding(start = MaterialTheme.padding.small),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
internal fun quietTicks() =
    SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent)

@Composable
private fun PauseControls(sheet: TagSheetUi, onPause: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.large, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val less = stringResource(R.string.scenarios_pause_less)
        val more = stringResource(R.string.scenarios_pause_more)
        FilledTonalIconButton(
            onClick = { onPause(sheet.pauseMonths - 1) },
            enabled = sheet.pauseMonths > sheet.pauseMin,
            modifier = Modifier.semantics { contentDescription = less }.testTag(TestTags.SCENARIOS_PAUSE_LESS),
        ) {
            Text(stringResource(R.string.scenarios_minus), style = MaterialTheme.typography.titleLarge)
        }
        Text(
            pluralStringResource(R.plurals.scenarios_months, sheet.pauseMonths, sheet.pauseMonths),
            style = MaterialTheme.typography.titleMedium,
        )
        FilledTonalIconButton(
            onClick = { onPause(sheet.pauseMonths + 1) },
            enabled = sheet.pauseMonths < sheet.pauseMax,
            modifier = Modifier.semantics { contentDescription = more }.testTag(TestTags.SCENARIOS_PAUSE_MORE),
        ) {
            Text(stringResource(R.string.scenarios_plus), style = MaterialTheme.typography.titleLarge)
        }
    }
    HintText(
        pluralStringResource(R.plurals.scenarios_pause_note, sheet.pauseMax, sheet.name, sheet.pauseMax),
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Preview(sheet: TagSheetUi) {
    val next = sheet.next
    val savings = sheet.savings
    val text =
        if (next != null && savings != null) {
            highlighted(stringResource(R.string.scenarios_preview_change, sheet.now, next, savings), savings)
        } else {
            AnnotatedString(stringResource(R.string.scenarios_preview_now, sheet.now))
        }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.SCENARIOS_TAG_PREVIEW),
    ) {
        Column(modifier = Modifier.padding(MaterialTheme.padding.medium)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (sheet.noSpending) {
                Text(
                    stringResource(R.string.scenarios_no_spending),
                    style = MaterialTheme.typography.bodySmall,
                    color = scenarioWarn(),
                )
            }
        }
    }
}

@Composable
private fun SheetButtons(sheet: TagSheetUi, actions: ScenariosActions) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        OutlinedButton(
            onClick = actions.onRemoveChange,
            enabled = sheet.mode != null || sheet.combined > 0,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_REMOVE_CHANGE),
        ) {
            Text(stringResource(R.string.scenarios_remove_change), textAlign = TextAlign.Center)
        }
        Button(
            onClick = actions.onCloseSheet,
            enabled = sheet.canFinish,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_TAG_DONE),
        ) {
            Text(stringResource(R.string.scenarios_done))
        }
    }
}
