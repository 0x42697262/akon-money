package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.TrafficLight
import com.wineff.akonmoney.ui.core.state.LoadState
import java.time.YearMonth

enum class ProjectionTab { Projection, YearEnd }

data class NextMonthUi(
    val month: YearMonth,
    val low: String,
    val high: String,
    val central: String,
    val direction: String,
)

@Immutable
data class FanUi(
    val months: List<YearMonth>,
    val actual: List<Double?>,
    val projection: List<Double?>,
    val low: List<Double?>,
    val high: List<Double?>,
    val nextCentral: String?,
)

@Immutable
data class CategoryProjectionUi(
    val name: String,
    val color: String,
    val recent: List<Float>,
    val projected: String,
    val newPeak: Boolean,
)

data class AccuracyBarUi(val month: YearMonth, val projected: Double, val actual: Double)

@Immutable
data class ProjectionUi(
    val next: NextMonthUi?,
    val fan: FanUi,
    val categories: List<CategoryProjectionUi>,
    val accuracy: List<AccuracyBarUi>,
    val recordedCount: Int,
)

@Immutable
data class PaceUi(
    val year: Int,
    val days: List<Int>,
    val current: List<Double?>,
    val prior: List<Double?>,
    val projection: List<Double?>,
)

data class YearCategoryUi(
    val name: String,
    val color: String,
    val projected: String,
    val prior: String,
    val projectedFraction: Float,
    val priorFraction: Float,
)

data class RemainingUi(val month: YearMonth, val spent: Double?, val projected: Double?)

@Immutable
data class YearEndUi(
    val year: Int,
    val projectedAnnual: String,
    val ytd: String,
    val spentPercent: String,
    val asOfDay: Int,
    val daysInYear: Int,
    val traffic: TrafficLight,
    val priorYear: String?,
    val pace: PaceUi,
    val categories: List<YearCategoryUi>,
    val remaining: List<RemainingUi>,
)

sealed interface ProjectionSummary {
    data object Empty : ProjectionSummary

    data class Ready(val low: String, val high: String, val year: Int?, val annual: String?) : ProjectionSummary

    data class Failed(val code: ErrorCode) : ProjectionSummary
}

@Immutable
data class ProjectionState(
    val load: LoadState = LoadState.Loading,
    val tab: ProjectionTab = ProjectionTab.Projection,
    val method: ProjectionMethod = ProjectionMethod.Weighted,
    val empty: Boolean = false,
    val projection: ProjectionUi? = null,
    val yearEnd: YearEndUi? = null,
)

@Stable
class ProjectionActions(
    val onBack: () -> Unit = {},
    val onTab: (ProjectionTab) -> Unit = {},
    val onMethod: (ProjectionMethod) -> Unit = {},
    val onRecord: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

sealed interface ProjectionEvent {
    data class SaveFailed(val code: ErrorCode) : ProjectionEvent
}
