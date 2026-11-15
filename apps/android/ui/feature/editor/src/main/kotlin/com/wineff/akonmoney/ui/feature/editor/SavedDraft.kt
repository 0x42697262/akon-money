package com.wineff.akonmoney.ui.feature.editor

import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalTime

data class SavedDraft(
    val expression: String,
    val currencyCode: String,
    val date: LocalDate,
    val time: LocalTime,
    val tagIds: ArrayList<Long>,
    val note: String,
    val rate: String?,
    val rateSource: RateOrigin?,
    val rateDate: LocalDate?,
) : Serializable {
    fun toDraft(currencies: List<Currency>, fallback: Currency): Draft {
        val source = rateSource
        val day = rateDate
        return Draft(
            expression = expression,
            currency = currencies.firstOrNull { it.code == currencyCode } ?: fallback,
            date = date,
            time = time,
            tagIds = tagIds.toList(),
            note = note,
            manualRate = if (rate != null && source != null && day != null) ExchangeRate(rate, source, day) else null,
        )
    }

    companion object {
        private const val serialVersionUID: Long = 1L

        fun of(draft: Draft): SavedDraft = SavedDraft(
            expression = draft.expression,
            currencyCode = draft.currency.code,
            date = draft.date,
            time = draft.time,
            tagIds = ArrayList(draft.tagIds),
            note = draft.note,
            rate = draft.manualRate?.rate,
            rateSource = draft.manualRate?.source,
            rateDate = draft.manualRate?.date,
        )
    }
}

enum class SavedDialog(val dialog: EditorDialog) {
    CurrencyPicker(EditorDialog.CurrencyPicker),
    TagPicker(EditorDialog.TagPicker),
    DatePicker(EditorDialog.DatePicker),
    TimePicker(EditorDialog.TimePicker),
    Discard(EditorDialog.Discard),
    ;

    companion object {
        fun of(dialog: EditorDialog?): SavedDialog? = entries.firstOrNull { it.dialog == dialog }
    }
}
