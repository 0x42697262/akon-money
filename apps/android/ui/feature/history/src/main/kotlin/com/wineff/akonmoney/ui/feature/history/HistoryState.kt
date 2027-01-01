package com.wineff.akonmoney.ui.feature.history

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.DayLabel
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

@Immutable
data class HistoryItem(
    val id: Long,
    val note: String,
    val tags: List<Tag>,
    val date: LocalDate,
    val time: LocalTime?,
    val amount: String,
    val amountMinor: Long,
    val isTransfer: Boolean,
    val ratePending: Boolean = false,
    val inMainCurrency: Boolean = true,
)

sealed interface TimelineEntry {
    val key: String
    val date: LocalDate

    @Immutable
    data class Day(
        override val date: LocalDate,
        val label: DayLabel,
        val total: String?,
        val kind: TimelineGroup = TimelineGroup.Timeline,
        val to: LocalDate = date,
    ) : TimelineEntry {
        override val key: String get() = HistoryConstants.DAY_KEY_PREFIX + kind + date
    }

    @Immutable
    data class Summary(val row: SummaryRow) : TimelineEntry {
        override val key: String get() = HistoryConstants.SUMMARY_KEY_PREFIX + row.level + row.from
        override val date: LocalDate get() = row.from
    }

    @Immutable
    data class Row(val item: HistoryItem) : TimelineEntry {
        override val key: String get() = HistoryConstants.ROW_KEY_PREFIX + item.id
        override val date: LocalDate get() = item.date
    }
}

@Immutable
data class SummaryRow(
    val level: TimelineGroup,
    val from: LocalDate,
    val to: LocalDate,
    val label: String,
    val count: Int,
    val days: Int,
    val total: String,
    val fraction: Float,
)

@Immutable
data class TimelineSummary(val total: String, val count: Int)

@Immutable
data class DayBar(
    val date: LocalDate,
    val fraction: Float,
    val mutedFraction: Float,
    val isHigh: Boolean,
    val isFuture: Boolean,
    val amount: String = "",
)

@Immutable
data class DayRange(val start: LocalDate, val end: LocalDate) {
    val dayCount: Int get() = (ChronoUnit.DAYS.between(start, end) + 1).toInt()

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(end)
}

@Immutable
data class SelectedDays(val range: DayRange, val days: List<LocalDate>, val total: String, val items: List<HistoryItem>)

enum class Trend { Up, Down, Flat }

@Immutable
data class MonthCurveUi(
    val cumulative: List<Long>,
    val median: List<Long>,
    val low: List<Long>,
    val high: List<Long>,
    val lastMonth: List<Long>,
    val projection: List<Long>,
    val projectedTotal: String?,
    val projectedShort: String?,
    val perDay: String,
    val medianDay: String,
    val biggest: String,
    val changePercent: String?,
    val lastDay: LocalDate,
)

@Immutable
data class MonthCard(
    val month: YearMonth,
    val total: String,
    val count: Int,
    val isCurrent: Boolean,
    val change: String?,
    val trend: Trend,
    val bars: List<DayBar>,
    val curve: MonthCurveUi? = null,
    val range: DayRange? = null,
    val selectedDays: SelectedDays? = null,
)

sealed interface ActiveFilter {
    val key: String

    data class Dates(val period: Period, val from: LocalDate?, val to: LocalDate?) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_PERIOD_SUFFIX
    }

    data class Include(val tags: List<Tag>) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_INCLUDE_SUFFIX
    }

    data class Exclude(val tags: List<Tag>) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_EXCLUDE_SUFFIX
    }

    data class Amount(val low: String, val high: String?) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_AMOUNT_SUFFIX
    }

    data class Weekdays(val days: List<DayOfWeek>) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_WEEKDAYS_SUFFIX
    }

    data class Sorted(val sort: ExpenseSort) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_SORT_SUFFIX
    }

    data class Grouped(val group: TimelineGroup) : ActiveFilter {
        override val key: String get() = TestTags.HISTORY_CHIP_GROUP_SUFFIX
    }
}

@Immutable
data class BulkTagPicker(val groups: List<TagGroup>, val state: TagPickerState)

@Immutable
data class FilterOptions(
    val groups: List<TagGroup> = emptyList(),
    val includeTags: List<Tag> = emptyList(),
    val excludeTags: List<Tag> = emptyList(),
    val maxAmountMinor: Long = 0,
    val currency: CurrencyFormat = CurrencyFormat("", 0),
)

@Immutable
data class Selection(val count: Int, val total: String, val ids: Set<Long>, val tags: List<Tag>)

sealed interface HistoryDialog {
    data object Filter : HistoryDialog

    data class FilterTags(val query: String = "", val category: String? = null) : HistoryDialog

    data object AddTags : HistoryDialog

    data object RemoveTags : HistoryDialog
}

@Immutable
data class HistoryState(
    val today: LocalDate,
    val load: LoadState = LoadState.Loading,
    val hasExpenses: Boolean = true,
    val startPage: HistoryPage = HistoryPage.Timeline,
    val showTransactionIds: Boolean = false,
    val headerTapFilter: Boolean = true,
    val group: TimelineGroup = TimelineGroup.Timeline,
    val summary: TimelineSummary? = null,
    val filter: HistoryFilter = HistoryFilter(),
    val activeFilters: List<ActiveFilter> = emptyList(),
    val entries: List<TimelineEntry> = emptyList(),
    val total: Long = 0,
    val canLoadMore: Boolean = false,
    val monthTotals: Map<YearMonth, String> = emptyMap(),
    val months: List<MonthCard> = emptyList(),
    val options: FilterOptions = FilterOptions(),
    val selection: Selection? = null,
    val dialog: HistoryDialog? = null,
    val tagPicker: BulkTagPicker? = null,
    val usuallyNext: List<UsualNextRow> = emptyList(),
    val usuallyNextDay: LocalDate = today,
)

sealed interface HistoryEvent {
    data class Deleted(val expenses: List<Expense>) : HistoryEvent

    data object ShowTimeline : HistoryEvent

    data class Error(val code: ErrorCode) : HistoryEvent

    data class SaveFailed(val code: ErrorCode) : HistoryEvent

    data class OpenAdd(val seed: ExpenseSeed) : HistoryEvent
}
