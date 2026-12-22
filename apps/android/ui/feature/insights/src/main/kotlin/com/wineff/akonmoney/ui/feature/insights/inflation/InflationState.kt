package com.wineff.akonmoney.ui.feature.insights.inflation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.ChartBar
import java.time.YearMonth

enum class IncomeChange { Raise, PayCut, Unchanged }

enum class SpendingTrend { Up, Down, Flat }

data class SpendingChange(val trend: SpendingTrend, val percent: String)

sealed interface InflationHeadline {
    data class ShareOfRaise(val percent: String, val extra: String, val raise: String) : InflationHeadline

    data class SpendingFell(val saved: String, val raise: String) : InflationHeadline

    data class IncomeDown(val percent: String, val spending: SpendingChange) : InflationHeadline

    data class IncomeFlat(val spending: SpendingChange) : InflationHeadline
}

@Immutable
data class InflationReportUi(
    val changeMonth: YearMonth,
    val change: IncomeChange,
    val headline: InflationHeadline,
    val tier: InflationTier,
    val ratio: String,
    val beforeAverage: String,
    val afterAverage: String,
    val bars: List<ChartBar>,
    val changeIndex: Int,
)

sealed interface InflationBody {
    data object Empty : InflationBody

    data class NotEnoughData(val changeMonth: YearMonth, val monthsMissing: Int) : InflationBody

    data class Report(val report: InflationReportUi) : InflationBody
}

sealed interface InflationSummary {
    data object NeedsIncome : InflationSummary

    data object NotEnoughData : InflationSummary

    data class Ready(val tier: InflationTier, val headline: InflationHeadline) : InflationSummary
}

data class IncomeStepUi(val month: YearMonth, val amount: String)

data class MigrationUi(val before: String, val now: String)

enum class StepError { InvalidAmount, MonthOrder }

sealed interface InflationSheet {
    data class Step(val editing: YearMonth?, val month: YearMonth, val amount: String, val error: StepError?) :
        InflationSheet

    data class Migrate(
        val before: String,
        val now: String,
        val beforeMonth: YearMonth,
        val nowMonth: YearMonth,
        val error: StepError?,
    ) : InflationSheet
}

@Immutable
data class InflationState(
    val load: LoadState = LoadState.Loading,
    val currencySymbol: String = "",
    val body: InflationBody = InflationBody.Empty,
    val steps: List<IncomeStepUi> = emptyList(),
    val migration: MigrationUi? = null,
    val sheet: InflationSheet? = null,
    val monthSelection: BarSelection = BarSelection(),
)

@Stable
class InflationActions(
    val onBack: () -> Unit = {},
    val onSelectMonths: (BarSelection) -> Unit = {},
    val onAddStep: () -> Unit = {},
    val onEditStep: (YearMonth) -> Unit = {},
    val onStepMonth: (YearMonth) -> Unit = {},
    val onStepAmount: (String) -> Unit = {},
    val onSaveStep: () -> Unit = {},
    val onDeleteStep: () -> Unit = {},
    val onDismissSheet: () -> Unit = {},
    val onOpenMigration: () -> Unit = {},
    val onMigrationBefore: (YearMonth) -> Unit = {},
    val onMigrationNow: (YearMonth) -> Unit = {},
    val onAcceptMigration: () -> Unit = {},
    val onDismissMigration: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

sealed interface InflationEvent {
    data class SaveFailed(val cause: DomainError) : InflationEvent
}
