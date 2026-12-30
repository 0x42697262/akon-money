package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import java.time.LocalDate
import java.time.LocalTime

@Immutable
data class Draft(
    val expression: String,
    val currency: Currency,
    val date: LocalDate,
    val time: LocalTime,
    val tagIds: List<Long> = emptyList(),
    val note: String = "",
    val manualRate: ExchangeRate? = null,
) {
    fun toSeed(): ExpenseSeed = ExpenseSeed(
        expression = expression,
        currencyCode = currency.code,
        date = date,
        time = time,
        tagIds = tagIds,
        note = note,
    )
}

sealed interface AmountPreview {
    data object Empty : AmountPreview

    data class Value(val minor: Long, val display: String) : AmountPreview

    data class Invalid(val code: ErrorCode) : AmountPreview
}

sealed interface RateState {
    data object Same : RateState

    data object Loading : RateState

    data class Resolved(val rate: ExchangeRate) : RateState

    data class Missing(val lastKnown: ExchangeRate?) : RateState
}

@Immutable
data class Conversion(
    val mainAmount: String?,
    val rateText: String?,
    val missing: Boolean,
    val pending: Boolean = false,
    val invalid: Boolean = false,
)

enum class DateChoice { Today, Yesterday, Other }

enum class RatePromptReason { NoOnlineRate, Unavailable, Override }

internal fun promptReasonFor(currency: Currency): RatePromptReason =
    if (currency.onlineRates) RatePromptReason.Unavailable else RatePromptReason.NoOnlineRate

@Immutable
data class RepeatItem(
    val note: String,
    val amountMinor: Long,
    val currency: Currency,
    val amountText: String,
    val tags: List<Tag>,
    val label: RepeatChipLabel,
)

sealed interface EditorDialog {
    data object CurrencyPicker : EditorDialog

    data object TagPicker : EditorDialog

    data object DatePicker : EditorDialog

    data object TimePicker : EditorDialog

    data class ManualRate(
        val currency: Currency,
        val main: Currency,
        val date: LocalDate,
        val initial: String,
        val lastKnown: ExchangeRate?,
        val amountMinor: Long?,
        val reason: RatePromptReason,
    ) : EditorDialog

    data object Discard : EditorDialog
}

sealed interface EditorEvent {
    data class Saved(val expense: Expense) : EditorEvent

    data class OpenForm(val seed: ExpenseSeed) : EditorEvent

    data class Duplicate(val seed: ExpenseSeed) : EditorEvent

    data class Deleted(val expense: Expense) : EditorEvent

    data class DraftReturned(val result: DraftResult) : EditorEvent

    data object Close : EditorEvent

    data class Error(val code: ErrorCode) : EditorEvent
}
