package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationSummary
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumSummary
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualSummary
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

internal data class Window(val from: LocalDate, val to: LocalDate) {
    fun drill(kind: InsightDrillKind, key: String): InsightTarget =
        InsightTarget.Drill(InsightDrill(kind, key, from, to))
}

enum class InsightsTab { Overview, Categories, Trends, Days, Reports }

sealed interface InsightTarget {
    data class Drill(val drill: InsightDrill) : InsightTarget

    data class History(val seed: HistorySeed) : InsightTarget
}

enum class StatKind { Spent, Expenses, PerDay, Median }

data class StatTile(val kind: StatKind, val value: String)

sealed interface HighlightItem {
    val target: InsightTarget

    data class Above(val name: String, val percent: Int, override val target: InsightTarget) : HighlightItem

    data class Below(val name: String, val percent: Int, override val target: InsightTarget) : HighlightItem

    data class New(val name: String, val total: String, override val target: InsightTarget) : HighlightItem

    data class BiggestDay(val date: LocalDate, val total: String, val count: Int, override val target: InsightTarget) :
        HighlightItem
}

sealed interface ChangeLabel {
    data object None : ChangeLabel

    data object New : ChangeLabel

    data class Percent(val text: String, val trend: Trend) : ChangeLabel
}

enum class Trend { Up, Down, Flat }

data class BarRow(
    val key: String,
    val label: String,
    val color: String?,
    val amount: String,
    val fraction: Float,
    val change: ChangeLabel,
    val target: InsightTarget,
)

data class ChartBar(val key: String, val value: Double, val highlighted: Boolean, val amount: String)

data class OverviewUi(
    val stats: List<StatTile>,
    val highlights: List<HighlightItem>,
    val comparisons: List<BarRow>,
    val lastTwelveMonths: List<ChartBar>,
)

data class GroupRowUi(
    val key: String,
    val name: String,
    val color: String,
    val total: String,
    val share: Int,
    val count: Long,
    val average: String,
    val fraction: Float,
    val presence: Int?,
    val growth: ChangeLabel,
    val target: InsightTarget,
)

data class DailyPointUi(
    val date: LocalDate,
    val total: Double,
    val avg7: Double,
    val avg30: Double,
    val amount: String,
)

data class TrendsUi(val months: List<ChartBar>, val daily: List<DailyPointUi>, val monthChange: ChangeLabel)

data class ListRowUi(
    val key: String,
    val title: String,
    val subtitle: String,
    val amount: String,
    val target: InsightTarget,
)

data class SpanUi(val days: Long, val from: LocalDate, val to: LocalDate, val target: InsightTarget)

data class DaysUi(
    val weekdays: List<ChartBar>,
    val topDays: List<ListRowUi>,
    val topTransactions: List<ListRowUi>,
    val tiers: List<BarRow>,
    val longestStreak: SpanUi?,
    val longestGap: SpanUi?,
)

enum class ReportKind { LifestyleInflation, Projection, CompareTags, Unusual, Momentum, Impulse, Scenarios }

sealed interface InsightsDialog {
    data object CustomRange : InsightsDialog

    data class ConfirmResetFilters(val groupBy: GroupBy) : InsightsDialog
}

@Immutable
data class InsightsState(
    val load: LoadState = LoadState.Loading,
    val range: InsightsRange = InsightsRange.ThisMonth,
    val from: LocalDate = LocalDate.MIN,
    val to: LocalDate = LocalDate.MIN,
    val tab: InsightsTab = InsightsTab.Overview,
    val groupBy: GroupBy = GroupBy.Category,
    val empty: Boolean = false,
    val overview: OverviewUi? = null,
    val categories: List<GroupRowUi> = emptyList(),
    val trends: TrendsUi? = null,
    val days: DaysUi? = null,
    val reports: List<ReportKind> = ReportKind.entries,
    val inflation: InflationSummary = InflationSummary.NeedsIncome,
    val projection: ProjectionSummary = ProjectionSummary.Empty,
    val compare: CompareSummary = CompareSummary.Empty,
    val unusual: UnusualSummary = UnusualSummary.NotEnoughData,
    val momentum: MomentumSummary = MomentumSummary.NoSpending,
    val impulse: ImpulseSummary = ImpulseSummary.NoSpending,
    val scenarios: ScenariosSummary = ScenariosSummary.NoSpending,
    val dialog: InsightsDialog? = null,
    val monthSelection: BarSelection = BarSelection(),
    val selectedMonths: List<YearMonth> = emptyList(),
    val weekdaySelection: BarSelection = BarSelection(),
    val selectedWeekdays: List<DayOfWeek> = emptyList(),
    val selectedDay: LocalDate? = null,
)

sealed interface InsightsEvent {
    data class SaveFailed(val code: ErrorCode) : InsightsEvent

    data class FiltersUnreadable(val groupBy: GroupBy) : InsightsEvent

    data object FiltersReset : InsightsEvent
}
