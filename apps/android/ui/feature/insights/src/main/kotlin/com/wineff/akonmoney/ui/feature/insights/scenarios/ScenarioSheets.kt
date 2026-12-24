package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.R

private val OptionShape = RoundedCornerShape(16.dp)
private val SolveAvatar = 28.dp
private val SolveGlyph = 16.dp
private const val DISABLED_ALPHA = 0.5f
private const val SNAP = 0.5f
private const val PRESET_NAME_SHARE = 0.6f
private const val STEP_ANIMATION = "newStep"

@Composable
internal fun ScenarioSheets(state: ScenariosState, actions: ScenariosActions) {
    when (val sheet = state.sheet) {
        is ScenarioSheet.New -> SheetFrame(actions.onCloseSheet) { NewSheetContent(sheet, actions) }
        is ScenarioSheet.Suggest -> SheetFrame(actions.onCloseSheet) { SuggestContent(sheet.presets, actions) }
        is ScenarioSheet.Solve -> SheetFrame(actions.onCloseSheet) { MergeSolveContent(sheet.solver, actions) }
        is ScenarioSheet.Name -> SheetFrame(actions.onCloseSheet) { NameContent(sheet.ui, actions) }
        is ScenarioSheet.Adjust -> SheetFrame(actions.onCloseSheet) { AdjustContent(sheet.ui, actions) }
        is ScenarioSheet.TagChange, null -> Unit
    }
    if (state.unsavedDialog) UnsavedDialog(state.editor?.name.orEmpty(), actions)
}

@Composable
private fun SheetFrame(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    AdaptiveSheet(onDismissRequest = onDismiss) { SheetBody(content) }
}

@Composable
internal fun SheetBody(content: @Composable () -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.large, vertical = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) { content() }
}

@Composable
private fun SheetTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun NewSheetContent(sheet: ScenarioSheet.New, actions: ScenariosActions) {
    AnimatedContent(targetState = sheet.step, transitionSpec = {
        fadeIn() togetherWith fadeOut()
    }, label = STEP_ANIMATION) { step ->
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
            when (step) {
                NewStep.Menu -> NewMenu(sheet, actions)

                NewStep.Suggest -> {
                    SheetTitle(stringResource(R.string.scenarios_start_suggest))
                    PresetList(sheet.presets) { code, name -> actions.onStartPreset(code, name) }
                    BackButton(actions)
                }

                NewStep.Solve -> {
                    SheetTitle(stringResource(R.string.scenarios_solve_title))
                    sheet.solver?.let { solver ->
                        SolverBody(solver, actions)
                        val name = solver.target?.let { stringResource(R.string.scenarios_solve_name, it) }.orEmpty()
                        TwoButtons(
                            stringResource(R.string.scenarios_back),
                            { actions.onNewStep(NewStep.Menu) },
                            stringResource(R.string.scenarios_solve_create),
                            solver.canApply,
                        ) { actions.onStartSolve(name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewMenu(sheet: ScenarioSheet.New, actions: ScenariosActions) {
    SheetTitle(stringResource(R.string.scenarios_new))
    StartOption(
        InsightIcons.Bolt,
        stringResource(R.string.scenarios_start_suggest),
        stringResource(R.string.scenarios_start_suggest_body),
        TestTags.SCENARIOS_START_PREFIX + NewStep.Suggest.name,
    ) { actions.onNewStep(NewStep.Suggest) }
    StartOption(
        AkonIcons.Savings,
        stringResource(R.string.scenarios_start_solve, sheet.symbol),
        stringResource(R.string.scenarios_start_solve_body),
        TestTags.SCENARIOS_START_PREFIX + NewStep.Solve.name,
    ) { actions.onNewStep(NewStep.Solve) }
    val scratch = stringResource(R.string.scenarios_default_name)
    StartOption(
        AkonIcons.Edit,
        stringResource(R.string.scenarios_start_scratch),
        stringResource(R.string.scenarios_start_scratch_body),
        TestTags.SCENARIOS_START_PREFIX + NewStep.Menu.name,
    ) { actions.onStartScratch(scratch) }
}

@Composable
private fun StartOption(icon: ImageVector, title: String, body: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = OptionShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                HintText(body)
            }
            Icon(AkonIcons.ChevronRight, contentDescription = null)
        }
    }
}

@Composable
private fun PresetList(presets: List<PresetUi>, onPick: (ScenarioPresetCode, String) -> Unit) {
    presets.forEach { preset ->
        val title = presetTitle(preset.code, preset.trimCount)
        val block = preset.block
        Surface(
            onClick = { onPick(preset.code, title) },
            enabled = block == null,
            shape = OptionShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.SCENARIOS_PRESET_PREFIX + preset.code.name),
        ) {
            val alpha = if (block == null) 1f else DISABLED_ALPHA
            Box(modifier = Modifier.padding(MaterialTheme.padding.medium)) {
                SideOrStack(
                    nameShare = PRESET_NAME_SHARE,
                    name = {
                        Column(modifier = Modifier.padding(end = MaterialTheme.padding.medium)) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                            )
                            Text(
                                if (block == null) presetDetail(preset) else blockText(block, preset),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    amount = {
                        if (block == null) {
                            Text(
                                stringResource(R.string.scenarios_preset_saves, preset.savings),
                                style = MaterialTheme.typography.titleSmall,
                                color = scenarioGood(),
                                textAlign = TextAlign.End,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun presetDetail(preset: PresetUi): String {
    val body = presetBody(preset)
    val countsItself = preset.code == ScenarioPresetCode.TrimTop || preset.code == ScenarioPresetCode.PauseTag
    return if (countsItself) {
        body
    } else {
        body + DOT +
            pluralStringResource(R.plurals.scenarios_tag_count, preset.tagCount, preset.tagCount)
    }
}

@Composable
private fun BackButton(actions: ScenariosActions) {
    OutlinedButton(onClick = {
        actions.onNewStep(NewStep.Menu)
    }, modifier = Modifier.testTag(TestTags.SCENARIOS_SHEET_BACK)) {
        Text(stringResource(R.string.scenarios_back))
    }
}

@Composable
private fun SuggestContent(presets: List<PresetUi>, actions: ScenariosActions) {
    SheetTitle(stringResource(R.string.scenarios_add_suggestions))
    HintText(stringResource(R.string.scenarios_merge_note))
    PresetList(presets) { code, _ -> actions.onMergePreset(code) }
}

@Composable
private fun MergeSolveContent(solver: SolverUi?, actions: ScenariosActions) {
    SheetTitle(stringResource(R.string.scenarios_solve_title))
    solver ?: return
    SolverBody(solver, actions)
    HintText(stringResource(R.string.scenarios_merge_note))
    TwoButtons(
        stringResource(R.string.scenarios_cancel),
        actions.onCloseSheet,
        stringResource(R.string.scenarios_solve_add),
        solver.canApply,
        actions.onMergeSolve,
    )
}

@Composable
private fun SolverBody(solver: SolverUi, actions: ScenariosActions) {
    OutlinedTextField(
        value = solver.text,
        onValueChange = actions.onSolveText,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.SCENARIOS_SOLVE_AMOUNT),
        label = { Text(stringResource(R.string.scenarios_solve_field)) },
        prefix = { Text(solver.symbol) },
        suffix = { Text(stringResource(R.string.scenarios_a_year)) },
        singleLine = true,
        isError = solver.error != null,
        supportingText = solver.error?.let { code -> { Text(errorMessage(code)) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        visualTransformation = GroupedDigits,
    )
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .toggleable(value = solver.leaveBills, role = Role.Checkbox, onValueChange = actions.onLeaveBills)
            .testTag(TestTags.SCENARIOS_LEAVE_BILLS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = solver.leaveBills, onCheckedChange = null)
        Text(
            stringResource(R.string.scenarios_leave_bills),
            modifier = Modifier.padding(start = MaterialTheme.padding.small),
        )
    }
    if (solver.rows.isEmpty()) {
        HintText(stringResource(R.string.scenarios_solve_hint))
        return
    }
    HintText(stringResource(R.string.scenarios_solve_intro, solver.maxCutPct))
    solver.rows.forEach { row ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            TagAvatar(row.tag.color(), row.tag.glyph(), size = SolveAvatar, iconSize = SolveGlyph)
            Column(modifier = Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.bodyMedium)
                HintText(stringResource(R.string.scenarios_row_saves, row.savings))
            }
            Text(changeText(row.words), style = MaterialTheme.typography.bodyMedium)
        }
    }
    val achieved = solver.achieved.orEmpty()
    HintText(
        if (solver.short) {
            stringResource(R.string.scenarios_solve_short, achieved, solver.target.orEmpty())
        } else {
            stringResource(R.string.scenarios_solve_reaches, achieved)
        },
    )
}

@Composable
private fun TwoButtons(
    dismiss: String,
    onDismiss: () -> Unit,
    confirm: String,
    enabled: Boolean,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        OutlinedButton(
            onClick = onDismiss,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_SHEET_BACK),
        ) {
            Text(dismiss)
        }
        Button(
            onClick = onConfirm,
            enabled = enabled,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_SOLVE_APPLY),
        ) {
            Text(confirm)
        }
    }
}

@Composable
internal fun NameContent(ui: NameSheetUi, actions: ScenariosActions) {
    SheetTitle(stringResource(R.string.scenarios_name_title))
    OutlinedTextField(
        value = ui.text,
        onValueChange = actions.onNameText,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.SCENARIOS_NAME_FIELD),
        label = { Text(stringResource(R.string.scenarios_name_field)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (ui.canSubmit) actions.onConfirmName() }),
        supportingText =
        if (ui.replaces) {
            {
                Text(
                    stringResource(R.string.scenarios_name_replaces),
                    modifier = Modifier.testTag(TestTags.SCENARIOS_NAME_NOTE),
                )
            }
        } else {
            null
        },
    )
    val confirm =
        when {
            ui.thenSave && ui.replaces -> R.string.scenarios_replace
            ui.thenSave -> R.string.scenarios_save
            else -> R.string.scenarios_done
        }
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        OutlinedButton(onClick = actions.onCloseSheet, modifier = Modifier.weight(1f).fillMaxHeight()) {
            Text(stringResource(R.string.scenarios_cancel))
        }
        Button(
            onClick = actions.onConfirmName,
            enabled = ui.canSubmit,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_NAME_OK),
        ) { Text(stringResource(confirm)) }
    }
}

@Composable
internal fun AdjustContent(ui: AdjustUi, actions: ScenariosActions) {
    Column(
        modifier = Modifier.testTag(TestTags.SCENARIOS_ADJUST),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        SheetTitle(stringResource(R.string.scenarios_adjust_title))
        Text(stringResource(R.string.scenarios_adjust_growth), style = MaterialTheme.typography.titleSmall)
        val step = ui.stepBp.coerceAtLeast(1)
        val stops = (ui.maxBp / step).coerceAtLeast(1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = (ui.rateBp / step).toFloat(),
                onValueChange = { actions.onRate((it + SNAP).toInt() * step) },
                valueRange = 0f..stops.toFloat(),
                steps = (stops - 1).coerceAtLeast(0),
                colors = quietTicks(),
                modifier = Modifier.weight(1f).testTag(TestTags.SCENARIOS_RATE),
            )
            Text(
                stringResource(R.string.scenarios_rate_a_year, ui.rate),
                modifier = Modifier.padding(start = MaterialTheme.padding.small),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(stringResource(R.string.scenarios_adjust_length), style = MaterialTheme.typography.titleSmall)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ui.choices.forEachIndexed { index, years ->
                SegmentedButton(
                    selected = ui.years == years,
                    onClick = { actions.onYears(years) },
                    shape = SegmentedButtonDefaults.itemShape(index, ui.choices.size),
                    modifier = Modifier.testTag(TestTags.SCENARIOS_YEARS_PREFIX + years),
                ) { Text(pluralStringResource(R.plurals.scenarios_years, years, years)) }
            }
        }
        HintText(pluralStringResource(R.plurals.scenarios_adjust_note, ui.windowMonths, ui.windowMonths))
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            OutlinedButton(
                onClick = actions.onResetAdjust,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_ADJUST_RESET),
            ) {
                Text(stringResource(R.string.scenarios_reset), textAlign = TextAlign.Center)
            }
            Button(
                onClick = actions.onSaveAdjust,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.SCENARIOS_ADJUST_DONE),
            ) {
                Text(stringResource(R.string.scenarios_done))
            }
        }
    }
}

@Composable
internal fun UnsavedDialog(name: String, actions: ScenariosActions) {
    AlertDialog(
        onDismissRequest = actions.onKeepEditing,
        modifier = Modifier.testTag(TestTags.SCENARIOS_DIALOG),
        title = { Text(stringResource(R.string.scenarios_dialog_title)) },
        text = { Text(stringResource(R.string.scenarios_dialog_body, name)) },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = actions.onKeepEditing,
                    modifier = Modifier.testTag(TestTags.SCENARIOS_DIALOG_KEEP),
                ) {
                    Text(stringResource(R.string.scenarios_keep_editing))
                }
                TextButton(
                    onClick = actions.onDiscard,
                    modifier = Modifier.testTag(TestTags.SCENARIOS_DIALOG_DISCARD),
                ) {
                    Text(stringResource(R.string.scenarios_discard))
                }
                TextButton(
                    onClick = actions.onSaveAndLeave,
                    modifier = Modifier.testTag(TestTags.SCENARIOS_DIALOG_SAVE),
                ) {
                    Text(stringResource(R.string.scenarios_save))
                }
            }
        },
    )
}

private const val DOT = "\u00A0· "
