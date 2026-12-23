package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualSeverity
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.state.LoadState
import java.time.LocalDate
import java.time.YearMonth

enum class UnusualTab { Expenses, Spikes }

@Immutable
data class UnusualRowUi(
    val id: Long,
    val tag: Tag,
    val date: LocalDate,
    val amount: String,
    val note: String,
    val severity: UnusualSeverity,
    val multiple: String?,
    val median: String,
    val history: HistorySeed,
)

@Immutable
data class SpikeRowUi(
    val id: Long,
    val tag: Tag,
    val date: LocalDate,
    val amount: String,
    val note: String,
    val kind: SpikeKind,
    val ratio: String?,
    val baseline: String,
    val gapDays: Long?,
    val rare: Boolean,
    val history: HistorySeed,
)

@Immutable
data class RateChartUi(
    val months: List<YearMonth>,
    val rates: List<Double>,
    val rateTexts: List<String>,
    val baseline: Double,
    val baselineText: String,
    val latest: String,
)

@Immutable
data class HeatRowUi(val tag: Tag, val counts: List<Int>)

@Immutable
data class HeatmapUi(val months: List<YearMonth>, val rows: List<HeatRowUi>)

@Immutable
data class LaneSpanUi(val start: Float, val end: Float)

@Immutable
data class ReturnLaneUi(
    val tag: Tag,
    val spans: List<LaneSpanUi>,
    val marks: List<Float>,
    val returns: Int,
    val lastReturn: LocalDate?,
    val lastGap: Long?,
)

@Immutable
data class ReturnsUi(val lanes: List<ReturnLaneUi>, val first: LocalDate, val last: LocalDate)

sealed interface UnusualSummary {
    data object NotEnoughData : UnusualSummary

    data object Quiet : UnusualSummary

    data class ThisMonth(val count: Int) : UnusualSummary

    data class Failed(val code: ErrorCode) : UnusualSummary
}

sealed interface UnusualDialog {
    data object CustomRange : UnusualDialog
}

@Immutable
data class UnusualState(
    val load: LoadState = LoadState.Loading,
    val tab: UnusualTab = UnusualTab.Expenses,
    val period: InsightsPeriod = InsightsPeriod(InsightsRange.All),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val empty: Boolean = false,
    val expenses: List<UnusualRowUi> = emptyList(),
    val flagged: Int = 0,
    val rates: RateChartUi? = null,
    val heatmap: HeatmapUi? = null,
    val spikes: List<SpikeRowUi> = emptyList(),
    val spikeCount: Int = 0,
    val returns: ReturnsUi? = null,
    val dialog: UnusualDialog? = null,
    val ratePoint: Int? = null,
)

@Stable
class UnusualActions(
    val onBack: () -> Unit = {},
    val onTab: (UnusualTab) -> Unit = {},
    val onRange: (InsightsRange) -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
    val onOpenDay: (HistorySeed) -> Unit = {},
    val onRatePoint: (Int?) -> Unit = {},
    val onRetry: () -> Unit = {},
)
