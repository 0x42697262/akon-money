package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.state.LoadState
import java.time.LocalDate
import java.time.YearMonth

@Immutable
data class CompareRowUi(
    val tag: Tag,
    val total: String,
    val average: String,
    val count: Long,
    val share: String,
    val shareFraction: Float,
)

@Immutable
data class TrendSeriesUi(val tag: Tag, val values: List<Double>, val texts: List<String>)

@Immutable
data class CompareTrendUi(val months: List<YearMonth>, val series: List<TrendSeriesUi>, val axisUnit: Long)

sealed interface CompareDialog {
    data object Picker : CompareDialog

    data object CustomRange : CompareDialog
}

sealed interface CompareSummary {
    data object Empty : CompareSummary

    data class Ready(val names: List<String>) : CompareSummary

    data class Failed(val code: ErrorCode) : CompareSummary
}

@Immutable
data class CompareState(
    val load: LoadState = LoadState.Loading,
    val period: InsightsPeriod = CompareSelection.DEFAULT_PERIOD,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val selected: List<Tag> = emptyList(),
    val rows: List<CompareRowUi> = emptyList(),
    val trend: CompareTrendUi? = null,
    val groups: List<TagGroup> = emptyList(),
    val picker: TagPickerState? = null,
    val dialog: CompareDialog? = null,
    val trendPoint: Int? = null,
) {
    val empty: Boolean get() = selected.size < CompareConstants.MIN_TAGS
}

@Stable
class CompareActions(
    val onBack: () -> Unit = {},
    val onAddTags: () -> Unit = {},
    val onRemoveTag: (Long) -> Unit = {},
    val onRange: (InsightsRange) -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
    val picker: TagPickerActions = TagPickerActions(),
    val onTrendPoint: (Int?) -> Unit = {},
    val onRetry: () -> Unit = {},
)

sealed interface CompareEvent {
    data class SaveFailed(val code: ErrorCode) : CompareEvent
}
