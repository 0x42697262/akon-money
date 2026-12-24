package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.state.LoadState
import java.io.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

enum class ImpulseEmpty { NoHistory, NoSpending }

@Immutable
data class HeadlineUi(
    val month: YearMonth,
    val soFar: Boolean,
    val rate: String,
    val total: String,
    val count: Int,
    val purchases: Int,
    val average: String,
    val trend: ImpulseTrend,
    val points: Int,
    val previousRate: String?,
    val mostly: List<String>,
    val threshold: String,
    val custom: Boolean,
    val tagCount: Int,
    val previousWhole: Boolean,
)

@Immutable
data class TopTagUi(val tag: Tag, val total: String, val count: Int, val fraction: Float)

@Immutable
data class MonthBarUi(
    val month: YearMonth,
    val fraction: Float,
    val rate: String,
    val small: Int,
    val purchases: Int,
    val total: String,
    val current: Boolean,
)

@Immutable
data class WeekdayUi(val day: DayOfWeek, val count: Int, val total: String, val fraction: Float)

@Immutable
data class HeatCellUi(
    val day: DayOfWeek,
    val part: ImpulseDayPart,
    val count: Int,
    val total: String,
    val alpha: Float,
)

@Immutable
data class DayPartUi(val part: ImpulseDayPart, val startHour: Int, val endHour: Int)

@Immutable
data class AdjustUi(
    val custom: Boolean,
    val text: String,
    val shown: String,
    val invalid: Boolean,
    val error: ErrorCode?,
    val canSave: Boolean,
    val auto: String?,
    val count: Int?,
    val rate: String?,
    val month: YearMonth?,
    val tags: List<Tag>,
    val noTags: Boolean,
    val symbol: String,
    val percentile: String,
    val step: String,
    val floor: String,
    val cap: String,
    val zero: String,
)

sealed interface ImpulseDialog {
    data object CustomRange : ImpulseDialog

    data object Adjust : ImpulseDialog

    data object Picker : ImpulseDialog
}

sealed interface ImpulseSummary {
    data object Loading : ImpulseSummary

    data object NoSpending : ImpulseSummary

    data class Ready(val rate: String, val month: YearMonth, val thisMonth: Boolean) : ImpulseSummary

    data class Failed(val code: ErrorCode) : ImpulseSummary
}

sealed interface ImpulseEvent {
    data class SaveFailed(val code: ErrorCode) : ImpulseEvent
}

data class SavedImpulseDraft(val custom: Boolean, val text: String, val tags: ArrayList<Long>) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

@Immutable
data class ImpulseState(
    val load: LoadState = LoadState.Loading,
    val period: InsightsPeriod = InsightsPeriod(InsightsRange.All),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val empty: ImpulseEmpty? = null,
    val headline: HeadlineUi? = null,
    val topTags: List<TopTagUi> = emptyList(),
    val moreTags: Int = 0,
    val months: List<MonthBarUi> = emptyList(),
    val monthsCapped: Boolean = false,
    val selectedMonth: MonthBarUi? = null,
    val weekdays: List<WeekdayUi> = emptyList(),
    val heat: List<HeatCellUi> = emptyList(),
    val dayParts: List<DayPartUi> = emptyList(),
    val selectedCell: HeatCellUi? = null,
    val untimed: Int = 0,
    val dialog: ImpulseDialog? = null,
    val adjust: AdjustUi? = null,
    val picker: TagPickerState? = null,
    val groups: List<TagGroup> = emptyList(),
)

@Stable
class ImpulseActions(
    val onBack: () -> Unit = {},
    val onRange: (InsightsRange) -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
    val onMonth: (YearMonth) -> Unit = {},
    val onCell: (DayOfWeek, ImpulseDayPart) -> Unit = { _, _ -> },
    val onAdjust: () -> Unit = {},
    val onCustom: (Boolean) -> Unit = {},
    val onAmount: (String) -> Unit = {},
    val onRemoveTag: (Long) -> Unit = {},
    val onAddTags: () -> Unit = {},
    val picker: TagPickerActions = TagPickerActions(),
    val onReset: () -> Unit = {},
    val onDone: () -> Unit = {},
    val onRetry: () -> Unit = {},
)
