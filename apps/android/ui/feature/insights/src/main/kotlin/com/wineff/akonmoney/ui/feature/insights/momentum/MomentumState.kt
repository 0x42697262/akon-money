package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.state.LoadState
import java.io.Serializable
import java.time.LocalDate

enum class MomentumEmpty { NoSpending, NoBigPurchases }

enum class ChangeDirection { More, Less, Same }

enum class RatioTone { Warm, Cool, Neutral }

@Immutable
data class VerdictUi(
    val verdict: MomentumVerdict,
    val ratio: String,
    val mark: Float,
    val counted: Int,
    val needed: Int,
    val normalWeek: String,
    val change: String,
    val direction: ChangeDirection,
    val stillCounting: Int,
    val threshold: String,
    val custom: Boolean,
    val leftOut: List<String>,
    val quieterAt: String,
    val busierAt: String,
    val lowMark: Float,
    val highMark: Float,
    val windowDays: Int,
)

@Immutable
data class DayBarUi(
    val date: LocalDate,
    val strip: Float,
    val chart: Float,
    val future: Boolean,
    val otherBig: Boolean,
)

@Immutable
data class OtherBuyUi(val id: Long, val date: LocalDate, val amount: String, val tag: Tag)

@Immutable
data class PurchaseUi(
    val id: Long,
    val tag: Tag,
    val date: LocalDate,
    val amount: String,
    val tagNames: List<String>,
    val ratio: String,
    val ratioExact: String,
    val tone: RatioTone,
    val stillCounting: Boolean,
    val daysElapsed: Int,
    val before: List<DayBarUi>,
    val after: List<DayBarUi>,
    val stripNormal: Float?,
    val chartNormal: Float,
    val beforeTotal: String,
    val afterTotal: String,
    val normalWeek: String,
    val normalDay: String,
    val others: List<OtherBuyUi>,
    val othersTotal: String,
    val windowDays: Int,
)

@Immutable
data class BinUi(val min: String?, val max: String?, val count: Int, val fraction: Float, val cool: Boolean)

@Immutable
data class CategoryUi(
    val tag: Tag,
    val count: Int,
    val ratio: String,
    val start: Float,
    val width: Float,
    val warm: Boolean,
)

@Immutable
data class AdjustUi(
    val custom: Boolean,
    val text: String,
    val invalid: Boolean,
    val canSave: Boolean,
    val auto: String?,
    val count: Int?,
    val excluded: List<Tag>,
    val symbol: String,
    val floor: String,
    val zero: String,
    val topPercent: String,
    val error: ErrorCode? = null,
    val shown: String = "",
)

sealed interface MomentumDialog {
    data object CustomRange : MomentumDialog

    data class Event(val purchase: PurchaseUi) : MomentumDialog

    data object Adjust : MomentumDialog

    data object Picker : MomentumDialog
}

sealed interface MomentumSummary {
    data object Loading : MomentumSummary

    data object NoSpending : MomentumSummary

    data object NoBigPurchases : MomentumSummary

    data class NeedsMore(val needed: Int, val counted: Int) : MomentumSummary

    data class Ready(val ratio: String) : MomentumSummary

    data class Failed(val code: ErrorCode) : MomentumSummary
}

sealed interface MomentumEvent {
    data class SaveFailed(val code: ErrorCode) : MomentumEvent

    data class OpenExpense(val expenseId: Long) : MomentumEvent
}

data class SavedMomentumDraft(val custom: Boolean, val text: String, val excluded: ArrayList<Long>) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

@Immutable
data class MomentumState(
    val load: LoadState = LoadState.Loading,
    val period: InsightsPeriod = InsightsPeriod(InsightsRange.All),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val today: LocalDate? = null,
    val empty: MomentumEmpty? = null,
    val threshold: String = "",
    val custom: Boolean = false,
    val verdict: VerdictUi? = null,
    val purchases: List<PurchaseUi> = emptyList(),
    val bins: List<BinUi> = emptyList(),
    val categories: List<CategoryUi> = emptyList(),
    val dialog: MomentumDialog? = null,
    val adjust: AdjustUi? = null,
    val picker: TagPickerState? = null,
    val groups: List<TagGroup> = emptyList(),
    val windowDays: Int = 0,
)

@Stable
class MomentumActions(
    val onBack: () -> Unit = {},
    val onRange: (InsightsRange) -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
    val onOpenEvent: (Long) -> Unit = {},
    val onOpenExpense: (Long) -> Unit = {},
    val onAdjust: () -> Unit = {},
    val onCustom: (Boolean) -> Unit = {},
    val onAmount: (String) -> Unit = {},
    val onRemoveExcluded: (Long) -> Unit = {},
    val onAddTags: () -> Unit = {},
    val picker: TagPickerActions = TagPickerActions(),
    val onReset: () -> Unit = {},
    val onDone: () -> Unit = {},
    val onRetry: () -> Unit = {},
)
