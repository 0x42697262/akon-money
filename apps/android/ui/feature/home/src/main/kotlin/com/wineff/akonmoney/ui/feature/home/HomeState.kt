package com.wineff.akonmoney.ui.feature.home

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.state.LoadState
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

@Immutable
data class ExpenseItem(
    val id: Long,
    val note: String,
    val tags: List<Tag>,
    val date: LocalDate,
    val time: LocalTime?,
    val amount: String,
    val isTransfer: Boolean,
    val ratePending: Boolean = false,
)

@Immutable
data class PaceSummary(
    val dayOfMonth: Int,
    val daysInMonth: Int,
    val spent: String,
    val change: String?,
    val changePercent: String?,
    val trend: Trend,
    val previousMonth: YearMonth,
    val projected: String,
    val previousTotal: String?,
    val progress: Float,
    val tick: Float?,
)

enum class Trend { Up, Down, Flat }

@Immutable
data class ShareSlice(val name: String, val color: String, val amount: String, val fraction: Float)

@Immutable
data class WhereItWent(val slices: List<ShareSlice>, val restFraction: Float)

@Immutable
data class BreakdownRow(
    val name: String,
    val color: String,
    val amount: String,
    val fraction: Float,
    val change: BreakdownChange,
)

sealed interface BreakdownChange {
    data class Percent(val text: String, val trend: Trend) : BreakdownChange

    data object New : BreakdownChange

    data object None : BreakdownChange
}

@Immutable
data class Breakdown(
    val groupBy: GroupBy,
    val total: String,
    val count: Long,
    val dayOfMonth: Int,
    val rows: List<BreakdownRow>,
    val biggest: ExpenseItem?,
)

@Immutable
data class CalendarDay(
    val date: LocalDate,
    val total: String?,
    val level: Float,
    val isHigh: Boolean,
    val isFuture: Boolean,
    val isToday: Boolean,
)

@Immutable
data class MonthGrid(val month: YearMonth, val leadingBlanks: Int, val days: List<CalendarDay>)

@Immutable
data class CalendarMonth(
    val month: YearMonth,
    val weekStart: WeekStart,
    val leadingBlanks: Int,
    val days: List<CalendarDay>,
    val selectedDay: LocalDate?,
    val selectedExpenses: List<ExpenseItem>,
    val selectedTotal: String?,
    val previous: MonthGrid? = null,
    val next: MonthGrid? = null,
) {
    val grid: MonthGrid get() = MonthGrid(month, leadingBlanks, days)
}

sealed interface HomeDialog {
    data class ConfirmRestore(val uri: String, val summary: BackupSummary, val signedIn: Boolean = false) : HomeDialog
}

@Immutable
data class HomeState(
    val today: LocalDate,
    val load: LoadState = LoadState.Loading,
    val startPage: HomePage = HomePage.Pace,
    val showTransactionIds: Boolean = false,
    val pace: PaceSummary? = null,
    val whereItWent: WhereItWent = WhereItWent(emptyList(), 0f),
    val todayExpenses: List<ExpenseItem> = emptyList(),
    val todayTotal: String? = null,
    val breakdown: Breakdown? = null,
    val calendar: CalendarMonth? = null,
    val restoring: Boolean = false,
    val dialog: HomeDialog? = null,
)

sealed interface HomeEvent {

    data object Restored : HomeEvent

    data class Error(val code: ErrorCode) : HomeEvent

    data class SaveFailed(val code: ErrorCode) : HomeEvent
}
