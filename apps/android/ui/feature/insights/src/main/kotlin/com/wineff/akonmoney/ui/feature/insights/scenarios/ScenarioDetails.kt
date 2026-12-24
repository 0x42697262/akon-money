package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.R

private val TrackShape = RoundedCornerShape(4.dp)
private val TrackHeight = 8.dp
private val ChartHeight = 140.dp
private val LineWidth = 3.dp
private val RowAvatar = 28.dp
private val RowGlyph = 16.dp
private val ListBottom = 24.dp
private val StatWidth = 88.dp
private const val AREA_ALPHA = 0.16f
private const val MID = 2
private const val GOAL_ANIMATION = "goal"

@Composable
internal fun DetailsPage(state: ScenariosState, actions: ScenariosActions, snackbarHostState: SnackbarHostState?) {
    val details = lastShown(state.details)
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(title = details?.name, navigateUp = actions.onBack, scrollBehavior = scrollBehavior)
        },
        keyboardAware = true,
    ) { padding ->
        if (details == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.SCENARIOS_DETAILS),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
        ) {
            item(key = KEY_SAVES) { SavesCard(details) }
            item(key = KEY_BY_TAG) { ByTagCard(details) }
            item(key = KEY_GROWTH) { GrowthCard(details, actions.onAdjust) }
            item(key = KEY_GOAL) { GoalCard(details, actions) }
        }
    }
}

@Composable
private fun SavesCard(details: DetailsUi) {
    InsightCard(title = stringResource(R.string.scenarios_saves_a_year)) {
        Text(
            details.savingsYear,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.akonColors.good,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Stat(details.savingsMonth, stringResource(R.string.scenarios_a_month), Modifier.widthIn(min = StatWidth))
            Stat(details.spentYear, stringResource(R.string.scenarios_spent_a_year), Modifier.widthIn(min = StatWidth))
            Stat(details.share, stringResource(R.string.scenarios_of_spending), Modifier.widthIn(min = StatWidth))
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(value, style = MaterialTheme.typography.titleSmall)
        HintText(label)
    }
}

@Composable
private fun ByTagCard(details: DetailsUi) {
    InsightCard(title = stringResource(R.string.scenarios_by_tag)) {
        if (details.byTag.isEmpty()) HintText(stringResource(R.string.scenarios_no_changes))
        details.byTag.forEachIndexed { index, row -> SavingRow(row, index) }
    }
}

@Composable
private fun SavingRow(row: SavingRowUi, index: Int) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(row.fraction) {
        grow.animateTo(
            row.fraction,
            tween(
                ScenariosConstants.BAR_MILLIS,
                delayMillis =
                index * ScenariosConstants.STAGGER_MILLIS,
            ),
        )
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        TagAvatar(row.tag.color(), row.tag.glyph(), size = RowAvatar, iconSize = RowGlyph)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
        ) {
            Row {
                Text(row.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(row.savings, style = MaterialTheme.typography.bodyMedium)
            }
            Box(
                Modifier.fillMaxWidth().height(
                    TrackHeight,
                ).background(MaterialTheme.colorScheme.surfaceContainerHighest, TrackShape),
            ) {
                Box(
                    Modifier.fillMaxWidth(
                        grow.value.coerceIn(0f, 1f),
                    ).height(TrackHeight).background(row.tag.color(), TrackShape),
                )
            }
        }
    }
}

@Composable
private fun GrowthCard(details: DetailsUi, onAdjust: () -> Unit) {
    InsightCard(
        title = stringResource(R.string.scenarios_growth_title),
        trailing = {
            AssistChip(
                onClick = onAdjust,
                label = { Text(details.rate) },
                leadingIcon = {
                    Icon(AkonIcons.Settings, contentDescription = stringResource(R.string.scenarios_adjust_title))
                },
            )
        },
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Text(details.growthFinal, style = MaterialTheme.typography.headlineSmall)
            HintText(pluralStringResource(R.plurals.scenarios_growth_after, details.years, details.years))
        }
        if (details.growsNothing) HintText(stringResource(R.string.scenarios_growth_none)) else GrowthChart(details)
        Row(modifier = Modifier.fillMaxWidth()) {
            val middle = (details.years / MID).takeIf { details.years % MID == 0 }
            val ticks = listOfNotNull(0, middle, details.years)
            ticks.forEachIndexed { index, year ->
                val align =
                    when (index) {
                        0 -> TextAlign.Start
                        ticks.lastIndex -> TextAlign.End
                        else -> TextAlign.Center
                    }
                Text(
                    if (year ==
                        0
                    ) {
                        stringResource(R.string.scenarios_now)
                    } else {
                        stringResource(R.string.scenarios_year, year)
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = align,
                )
            }
        }
        HintText(stringResource(R.string.scenarios_growth_note, details.savingsYear, details.rate))
    }
}

@Composable
private fun GrowthChart(details: DetailsUi) {
    val line = MaterialTheme.colorScheme.primary
    val draw = remember { Animatable(0f) }
    LaunchedEffect(details.growth) {
        draw.snapTo(0f)
        draw.animateTo(1f, tween(ScenariosConstants.GROWTH_DRAW_MILLIS))
    }
    val description = stringResource(R.string.scenarios_growth_chart, details.growthFinal)
    Canvas(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(ChartHeight)
            .semantics { contentDescription = description }
            .testTag(TestTags.SCENARIOS_GROWTH),
    ) {
        val points = details.growth
        if (points.size < MID) return@Canvas
        val stroke = LineWidth.toPx()
        val usable = size.height - stroke
        val step = size.width / (points.size - 1)
        val path = Path()
        points.forEachIndexed { index, value ->
            val point = Offset(step * index, size.height - stroke / MID - usable * value)
            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        val area = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(area, line.copy(alpha = AREA_ALPHA * draw.value))
        val measure = PathMeasure().apply { setPath(path, false) }
        val drawn = Path()
        measure.getSegment(0f, measure.length * draw.value, drawn, true)
        drawPath(drawn, line, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun GoalCard(details: DetailsUi, actions: ScenariosActions) {
    InsightCard(title = stringResource(R.string.scenarios_goal_title)) {
        AmountField(
            details.goalText,
            actions.onGoalText,
            stringResource(R.string.scenarios_goal_field),
            details,
            details.goalError,
            Modifier.testTag(TestTags.SCENARIOS_GOAL_FIELD),
            null,
        )
        AmountField(
            details.setAsideText,
            actions.onSetAsideText,
            stringResource(R.string.scenarios_set_aside_field),
            details,
            details.setAsideError,
            Modifier.testTag(TestTags.SCENARIOS_SET_ASIDE_FIELD),
            stringResource(R.string.scenarios_a_month),
        )
        val goal = details.goal
        if (goal == null) {
            HintText(stringResource(R.string.scenarios_goal_hint))
        } else {
            GoalResult(goal)
        }
    }
}

@Composable
private fun AmountField(
    text: String,
    onText: (String) -> Unit,
    label: String,
    details: DetailsUi,
    error: ErrorCode?,
    modifier: Modifier,
    suffix: String?,
) {
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        prefix = { Text(details.symbol) },
        suffix = suffix?.let { { Text(it) } },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { code -> { Text(errorMessage(code)) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

@Composable
private fun GoalResult(goal: GoalUi) {
    Column(
        modifier = Modifier.testTag(TestTags.SCENARIOS_GOAL_RESULT),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        GoalLine(
            stringResource(R.string.scenarios_goal_now, durationText(goal.baselineMonths)),
            1f,
            MaterialTheme.colorScheme.outline,
        )
        GoalLine(
            stringResource(R.string.scenarios_goal_whatif, durationText(goal.scenarioMonths)),
            goal.fraction,
            MaterialTheme.colorScheme.primary,
        )
        val sooner = goal.sooner
        val note =
            if (sooner > 0) {
                stringResource(R.string.scenarios_goal_sooner, durationText(sooner))
            } else {
                stringResource(R.string.scenarios_goal_same)
            }
        Text(
            note,
            style = MaterialTheme.typography.bodyMedium,
            color = if (sooner >
                0
            ) {
                MaterialTheme.akonColors.good
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun GoalLine(label: String, fraction: Float, color: Color) {
    val width by animateFloatAsState(
        fraction.coerceIn(0f, 1f),
        tween(ScenariosConstants.BAR_MILLIS),
        label = GOAL_ANIMATION,
    )
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Box(
            Modifier.fillMaxWidth().height(
                TrackHeight,
            ).background(MaterialTheme.colorScheme.surfaceContainerHighest, TrackShape),
        ) {
            Box(Modifier.fillMaxWidth(width).height(TrackHeight).background(color, TrackShape))
        }
    }
}

private const val KEY_SAVES = "saves"
private const val KEY_BY_TAG = "by_tag"
private const val KEY_GROWTH = "growth"
private const val KEY_GOAL = "goal"
