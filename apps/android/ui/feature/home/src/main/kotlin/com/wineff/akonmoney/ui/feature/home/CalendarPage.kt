package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private val CellGap = 4.dp
private val CellShape = RoundedCornerShape(8.dp)
private val SelectedBorder = 2.dp
private val TotalTextSize = 9.sp
private val GridBottomGap = 8.dp
private val MonthGap = 16.dp
private const val CELL_ASPECT = 1.05f
private const val HEAT_MIN_ALPHA = 0.12f
private const val HEAT_RANGE_ALPHA = 0.5f
private const val FUTURE_ALPHA = 0.38f
private const val KEY_GRID = "grid"
private const val KEY_HEADER = "header"
private const val KEY_HINT = "hint"

private val weekdayLabels =
    listOf(
        R.string.home_weekday_monday,
        R.string.home_weekday_tuesday,
        R.string.home_weekday_wednesday,
        R.string.home_weekday_thursday,
        R.string.home_weekday_friday,
        R.string.home_weekday_saturday,
        R.string.home_weekday_sunday,
    )

internal val LocalDayCellProbe = staticCompositionLocalOf<(LocalDate) -> Unit> { {} }

private fun orderedWeekdays(weekStart: WeekStart): List<Int> =
    if (weekStart == WeekStart.Sunday) listOf(weekdayLabels.last()) + weekdayLabels.dropLast(1) else weekdayLabels

@Composable
internal fun CalendarPage(
    state: HomeState,
    actions: HomeActions,
    contentPadding: PaddingValues,
    stepper: MonthStepper,
) {
    val calendar = state.calendar ?: return
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = KEY_GRID) { CalendarGrid(calendar, actions, stepper) }
        val selected = calendar.selectedDay
        if (selected == null) {
            item(key = KEY_HINT) { HintText(text = stringResource(R.string.home_calendar_pick_day)) }
        } else {
            item(key = KEY_HEADER) {
                val dateText = selected.format(
                    DateFormats.formatter(DateSkeleton.WeekdayDay, currentLocale()),
                )
                val label =
                    if (selected == state.today) {
                        stringResource(R.string.home_calendar_today_label, dateText)
                    } else {
                        dateText
                    }
                DayHeader(label = label, total = calendar.selectedTotal)
            }
            if (calendar.selectedExpenses.isEmpty()) {
                item(key = KEY_HINT) { HintText(text = stringResource(R.string.home_calendar_day_empty)) }
            }
            items(calendar.selectedExpenses, key = { it.id }) { item ->
                HomeExpenseRow(
                    item = item,
                    showId = state.showTransactionIds,
                )
            }
        }
    }
}

@Composable
private fun CalendarGrid(calendar: CalendarMonth, actions: HomeActions, stepper: MonthStepper) {
    val scope = rememberCoroutineScope()
    val hasPrevious = calendar.previous != null
    val hasNext = calendar.next != null
    val swipe = remember(calendar.month, hasPrevious, hasNext) { MonthSwipe(scope, hasPrevious, hasNext) }
    SideEffect {
        swipe.onPrevious = actions.onPreviousMonth
        swipe.onNext = actions.onNextMonth
    }
    DisposableEffect(swipe, stepper) {
        stepper.target = swipe
        onDispose { if (stepper.target === swipe) stepper.target = null }
    }
    val direction by remember(swipe) { derivedStateOf { neighborDirection(swipe.offset.floatValue) } }
    val neighbor =
        when (direction) {
            -1 -> calendar.next
            1 -> calendar.previous
            else -> null
        }
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = GridBottomGap)
            .monthSwipe(swipe)
            .testTag(TestTags.HOME_CALENDAR_GRID),
        verticalArrangement = Arrangement.spacedBy(CellGap),
    ) {
        WeekdayRow(calendar.weekStart)
        SlidingMonths(swipe, direction) {
            MonthWeeks(calendar.grid, calendar.selectedDay, actions.onSelectDay, actions.onAddOn)
            neighbor?.let { MonthWeeks(it, null, actions.onSelectDay, actions.onAddOn) }
        }
    }
}

@Composable
private fun WeekdayRow(weekStart: WeekStart) {
    Row(horizontalArrangement = Arrangement.spacedBy(CellGap)) {
        orderedWeekdays(weekStart).forEach { label ->
            Text(
                text = stringResource(label),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SlidingMonths(swipe: MonthSwipe, direction: Int, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth().clipToBounds()) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val placeables = measurables.map { it.measure(loose) }
        val width = constraints.maxWidth
        val span = width + MonthGap.roundToPx()
        swipe.width = span.toFloat()
        val current = placeables.first()
        val neighbor = placeables.getOrNull(1)
        val height =
            if (neighbor == null || width == 0) {
                current.height
            } else {
                val progress = (abs(swipe.offset.floatValue) / span).coerceIn(0f, 1f)
                current.height + ((neighbor.height - current.height) * progress).roundToInt()
            }
        layout(width, height) {
            current.placeWithLayer(0, 0) { translationX = swipe.offset.floatValue }
            neighbor?.placeWithLayer(0, 0) { translationX = swipe.offset.floatValue - direction * span }
        }
    }
}

@Composable
private fun MonthWeeks(
    grid: MonthGrid,
    selectedDay: LocalDate?,
    onSelectDay: (LocalDate) -> Unit,
    onAddOn: (LocalDate) -> Unit,
) {
    val weeks = remember(grid) { (List(grid.leadingBlanks) { null } + grid.days).chunked(HomeConstants.DAYS_PER_WEEK) }
    Column(
        modifier = Modifier.fillMaxWidth().testTag(TestTags.HOME_CALENDAR_MONTH_PREFIX + grid.month),
        verticalArrangement = Arrangement.spacedBy(CellGap),
    ) {
        weeks.forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(CellGap)) {
                week.forEach { day ->
                    if (day == null) {
                        Spacer(modifier = Modifier.weight(1f).aspectRatio(CELL_ASPECT))
                    } else {
                        DayCell(
                            day = day,
                            selected = day.date == selectedDay,
                            onClick = { onSelectDay(day.date) },
                            onLongClick = { onAddOn(day.date) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                repeat(HomeConstants.DAYS_PER_WEEK - week.size) {
                    Spacer(modifier = Modifier.weight(1f).aspectRatio(CELL_ASPECT))
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: CalendarDay,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
) {
    LocalDayCellProbe.current(day.date)
    val colors = MaterialTheme.colorScheme
    val background =
        when {
            day.isFuture -> Color.Transparent

            day.isHigh -> colors.errorContainer

            day.total == null -> colors.surfaceContainerLow

            else -> colors.primary.copy(
                alpha = HEAT_MIN_ALPHA + HEAT_RANGE_ALPHA * day.level,
            ).compositeOver(colors.surface)
        }
    val content = if (day.isFuture) colors.onSurface.copy(alpha = FUTURE_ALPHA) else colors.onSurface
    Column(
        modifier =
        modifier
            .aspectRatio(CELL_ASPECT)
            .clip(CellShape)
            .background(background)
            .then(if (selected) Modifier.border(SelectedBorder, colors.primary, CellShape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag(TestTags.HOME_CALENDAR_DAY_PREFIX + day.date.dayOfMonth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = day.date.dayOfMonth.toString(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (day.isToday) FontWeight.Bold else FontWeight.Normal,
            color = content,
        )
        day.total?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = TotalTextSize,
                    fontFamily = FontFamily.Monospace,
                ),
                color = content,
                maxLines = 1,
            )
        }
    }
}
