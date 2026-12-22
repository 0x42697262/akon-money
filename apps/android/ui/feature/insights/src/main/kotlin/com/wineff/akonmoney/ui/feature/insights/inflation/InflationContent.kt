package com.wineff.akonmoney.ui.feature.insights.inflation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.MonthBars
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle

private val ListBottom = 16.dp
private val ChartCalloutHeight = 36.dp
private val ChartLabelHeight = 18.dp
private val MarkerGap = 4.dp
private val MarkerStroke = 1.5.dp
private val MarkerDash = 4.dp
private val SheetSpacing = 12.dp
private const val TIER_BACKGROUND_ALPHA = 0.18f
private const val MONTHS_PER_ROW = 4
private const val KEY_MIGRATION = "migration"
private const val KEY_BODY = "body"
private const val KEY_CHART = "chart"
private const val KEY_INCOME = "income"
private const val KEY_ADD = "add"

@Composable
fun InflationContent(state: InflationState, actions: InflationActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.inflation_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        if (state.load == LoadState.Loading) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        if (state.load == LoadState.Error) {
            ErrorScreen(actions.onRetry, Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.INFLATION_LIST),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
        ) {
            state.migration?.let { migration -> item(key = KEY_MIGRATION) { MigrationCard(migration, actions) } }
            when (val body = state.body) {
                is InflationBody.Report -> {
                    item(key = KEY_BODY) { HeadlineCard(body.report) }
                    item(key = KEY_CHART) { ChartCard(body.report, state.monthSelection, actions.onSelectMonths) }
                }

                is InflationBody.NotEnoughData -> item(key = KEY_BODY) { NotEnoughCard(body) }

                InflationBody.Empty -> item(key = KEY_BODY) { EmptyCard() }
            }
            item(key = KEY_INCOME) { PreferenceGroupHeader(stringResource(R.string.inflation_income)) }
            items(state.steps, key = { "step_" + it.month }) { step -> StepRow(step, actions.onEditStep) }
            item(key = KEY_ADD) { AddStepRow(actions.onAddStep) }
        }
    }
    state.sheet?.let { sheet ->
        AdaptiveSheet(onDismissRequest = actions.onDismissSheet) {
            when (sheet) {
                is InflationSheet.Step -> StepSheet(sheet, state.currencySymbol, actions)
                is InflationSheet.Migrate -> MigrationSheet(sheet, actions)
            }
        }
    }
}

@Composable
private fun HeadlineCard(report: InflationReportUi) {
    InsightCard(modifier = Modifier.testTag(TestTags.INFLATION_HEADLINE)) {
        Text(
            text = sinceText(report.change, report.changeMonth),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = headlineText(report.headline), style = MaterialTheme.typography.headlineSmall)
        headlineDetail(report.headline)?.let { detail ->
            Text(text = detail, style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            val color = tierColor(report.tier)
            Pill(
                text = tierLabel(report.tier),
                color = color.copy(alpha = TIER_BACKGROUND_ALPHA),
                contentColor = color,
                style = MaterialTheme.typography.labelMedium,
            )
            HintText(stringResource(R.string.inflation_ratio, report.ratio))
        }
    }
}

@Composable
private fun ChartCard(report: InflationReportUi, selection: BarSelection, onSelection: (BarSelection) -> Unit) {
    InsightCard(title = stringResource(R.string.inflation_chart_title)) {
        val fraction = if (report.bars.isEmpty()) 0f else report.changeIndex.toFloat() / report.bars.size
        MarkerLabel(markerText(report.change), fraction)
        Box {
            MonthBars(report.bars, selection, onSelection, TestTags.INFLATION_BAR_PREFIX)
            ChangeMarker(fraction, Modifier.matchParentSize())
        }
        HintText(stringResource(R.string.inflation_averages, report.beforeAverage, report.afterAverage))
    }
}

@Composable
private fun MarkerLabel(text: String, fraction: Float) {
    val gap = MarkerGap
    Layout(
        content = {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0))
        val width = constraints.maxWidth
        layout(width, placeable.height) {
            val x = (width * fraction + gap.toPx()).toInt().coerceAtMost(width - placeable.width).coerceAtLeast(0)
            placeable.place(x, 0)
        }
    }
}

@Composable
private fun ChangeMarker(fraction: Float, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier = modifier) {
        val x = size.width * fraction
        val dash = MarkerDash.toPx()
        drawLine(
            color = color,
            start = Offset(x, ChartCalloutHeight.toPx()),
            end = Offset(x, size.height - ChartLabelHeight.toPx()),
            strokeWidth = MarkerStroke.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
        )
    }
}

@Composable
private fun NotEnoughCard(body: InflationBody.NotEnoughData) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.INFLATION_NOT_ENOUGH),
        title = stringResource(R.string.inflation_not_enough),
    ) {
        Text(
            text =
            pluralStringResource(
                R.plurals.inflation_months_missing,
                body.monthsMissing,
                body.monthsMissing,
                monthLabel(body.changeMonth),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun EmptyCard() {
    InsightCard(modifier = Modifier.testTag(TestTags.INFLATION_EMPTY)) {
        Text(text = stringResource(R.string.inflation_empty), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MigrationCard(migration: MigrationUi, actions: InflationActions) {
    InsightCard(modifier = Modifier.testTag(TestTags.INFLATION_MIGRATION)) {
        Text(
            text = stringResource(R.string.inflation_migration, migration.before, migration.now),
            style = MaterialTheme.typography.bodyLarge,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small, Alignment.End),
        ) {
            TextButton(
                onClick = actions.onDismissMigration,
                modifier = Modifier.testTag(TestTags.INFLATION_MIGRATION_DISMISS),
            ) { Text(text = stringResource(R.string.inflation_migration_dismiss)) }
            FilledTonalButton(
                onClick = actions.onOpenMigration,
                modifier = Modifier.testTag(TestTags.INFLATION_MIGRATION_CHOOSE),
            ) { Text(text = stringResource(R.string.inflation_migration_choose)) }
        }
    }
}

@Composable
private fun StepRow(step: IncomeStepUi, onEdit: (YearMonth) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { onEdit(step.month) }
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.medium)
            .testTag(TestTags.INFLATION_STEP_PREFIX + step.month),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.inflation_step_from, monthLabel(step.month)),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(R.string.inflation_step_amount, step.amount),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun AddStepRow(onAdd: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onAdd)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.medium)
            .testTag(TestTags.INFLATION_ADD_STEP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(AkonIcons.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
            text = stringResource(R.string.inflation_add_step),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun StepSheet(sheet: InflationSheet.Step, currencySymbol: String, actions: InflationActions) {
    SheetColumn {
        Text(
            text =
            stringResource(
                if (sheet.editing == null) R.string.inflation_step_add_title else R.string.inflation_step_edit_title,
            ),
            style = MaterialTheme.typography.titleLarge,
        )
        SheetLabel(stringResource(R.string.inflation_step_month))
        MonthPicker(sheet.month, actions.onStepMonth, TestTags.INFLATION_MONTH_PREFIX)
        OutlinedTextField(
            value = sheet.amount,
            onValueChange = actions.onStepAmount,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.INFLATION_STEP_AMOUNT),
            label = { Text(text = stringResource(R.string.inflation_step_amount_label)) },
            prefix = { Text(text = currencySymbol) },
            singleLine = true,
            isError = sheet.error != null,
            supportingText =
            if (sheet.error != null) {
                { Text(text = stringResource(R.string.inflation_invalid_amount)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (sheet.editing != null) {
                TextButton(
                    onClick = actions.onDeleteStep,
                    modifier = Modifier.testTag(TestTags.INFLATION_DELETE),
                ) {
                    Text(text = stringResource(R.string.inflation_delete), color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            SheetButtons(actions.onDismissSheet, actions.onSaveStep)
        }
    }
}

@Composable
internal fun MigrationSheet(sheet: InflationSheet.Migrate, actions: InflationActions) {
    SheetColumn {
        Text(text = stringResource(R.string.inflation_migration_title), style = MaterialTheme.typography.titleLarge)
        SheetLabel(stringResource(R.string.inflation_migration_from, sheet.before))
        MonthPicker(sheet.beforeMonth, actions.onMigrationBefore, TestTags.INFLATION_BEFORE_MONTH_PREFIX)
        SheetLabel(stringResource(R.string.inflation_migration_from, sheet.now))
        MonthPicker(sheet.nowMonth, actions.onMigrationNow, TestTags.INFLATION_MONTH_PREFIX)
        if (sheet.error != null) {
            Text(
                text = stringResource(R.string.inflation_month_order),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SheetButtons(actions.onDismissSheet, actions.onAcceptMigration)
        }
    }
}

@Composable
private fun SheetColumn(content: @Composable () -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(SheetSpacing),
    ) { content() }
}

@Composable
private fun SheetLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SheetButtons(onCancel: () -> Unit, onSave: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        TextButton(onClick = onCancel) { Text(text = stringResource(R.string.inflation_cancel)) }
        Button(onClick = onSave, modifier = Modifier.testTag(TestTags.INFLATION_SAVE)) {
            Text(text = stringResource(R.string.inflation_save))
        }
    }
}

@Composable
private fun MonthPicker(selected: YearMonth, onSelect: (YearMonth) -> Unit, tagPrefix: String) {
    var year by rememberSaveable(selected.year) { mutableIntStateOf(selected.year) }
    val locale = currentLocale()
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                year -= 1
            }, modifier = Modifier.testTag(tagPrefix + TestTags.INFLATION_YEAR_PREVIOUS)) {
                Icon(AkonIcons.ChevronLeft, contentDescription = stringResource(R.string.inflation_previous_year))
            }
            Text(
                text = year.toString(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            IconButton(onClick = { year += 1 }, modifier = Modifier.testTag(tagPrefix + TestTags.INFLATION_YEAR_NEXT)) {
                Icon(AkonIcons.ChevronRight, contentDescription = stringResource(R.string.inflation_next_year))
            }
        }
        Month.entries.chunked(MONTHS_PER_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                row.forEach { month ->
                    val value = YearMonth.of(year, month)
                    FilterChip(
                        selected = value == selected,
                        onClick = { onSelect(value) },
                        modifier = Modifier.weight(1f).testTag(tagPrefix + value),
                        label = {
                            Text(
                                text = month.getDisplayName(TextStyle.SHORT, locale),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        },
                    )
                }
            }
        }
    }
}
