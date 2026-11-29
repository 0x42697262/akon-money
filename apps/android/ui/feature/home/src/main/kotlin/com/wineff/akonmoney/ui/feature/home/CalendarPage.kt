package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.format.FormatConstants
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.format.DateTimeFormatter

private val CellGap = 4.dp
private val CellShape = RoundedCornerShape(8.dp)
private val SelectedBorder = 2.dp
private val TotalTextSize = 9.sp
private val GridBottomGap = 8.dp
private val MonthSwipeThreshold = 48.dp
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

private fun orderedWeekdays(weekStart: WeekStart): List<Int> =
    if (weekStart == WeekStart.Sunday) listOf(weekdayLabels.last()) + weekdayLabels.dropLast(1) else weekdayLabels

@Composable
internal fun CalendarPage(state: HomeState, actions: HomeActions, contentPadding: PaddingValues) {
    val calendar = state.calendar ?: return
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = KEY_GRID) { CalendarGrid(calendar, actions) }
        val selected = calendar.selectedDay
        if (selected == null) {
            item(key = KEY_HINT) { HintText(text = stringResource(R.string.home_calendar_pick_day)) }
        } else {
            item(key = KEY_HEADER) {
                val dateText = selected.format(
                    DateTimeFormatter.ofPattern(FormatConstants.DAY_PATTERN, currentLocale()),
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
private fun CalendarGrid(calendar: CalendarMonth, actions: HomeActions) {
    val cells: List<CalendarDay?> = List(calendar.leadingBlanks) { null } + calendar.days
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = GridBottomGap)
            .monthSwipe(actions.onNextMonth, actions.onPreviousMonth)
            .testTag(TestTags.HOME_CALENDAR_GRID),
        verticalArrangement = Arrangement.spacedBy(CellGap),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(CellGap)) {
            orderedWeekdays(calendar.weekStart).forEach { label ->
                Text(
                    text = stringResource(label),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        cells.chunked(HomeConstants.DAYS_PER_WEEK).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(CellGap)) {
                week.forEach { day ->
                    if (day == null) {
                        Spacer(modifier = Modifier.weight(1f).aspectRatio(CELL_ASPECT))
                    } else {
                        DayCell(
                            day = day,
                            selected = day.date == calendar.selectedDay,
                            onClick = { actions.onSelectDay(day.date) },
                            onLongClick = { actions.onAddOn(day.date) },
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
private fun Modifier.monthSwipe(onNextMonth: () -> Unit, onPreviousMonth: () -> Unit): Modifier {
    val onNext by rememberUpdatedState(onNextMonth)
    val onPrevious by rememberUpdatedState(onPreviousMonth)
    return pointerInput(Unit) {
        var dragged = 0f
        detectHorizontalDragGestures(
            onDragStart = { dragged = 0f },
            onDragEnd = {
                val threshold = MonthSwipeThreshold.toPx()
                when {
                    dragged <= -threshold -> onNext()
                    dragged >= threshold -> onPrevious()
                }
            },
            onHorizontalDrag = { change, amount ->
                change.consume()
                dragged += amount
            },
        )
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
