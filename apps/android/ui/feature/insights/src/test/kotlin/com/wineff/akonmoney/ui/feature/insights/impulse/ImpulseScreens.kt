package com.wineff.akonmoney.ui.feature.insights.impulse

import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import java.time.LocalDate
import java.time.YearMonth

val IMPULSE_PESO = CurrencyFormat("₱", 2)

fun impulseState(
    report: ImpulseReport = SAMPLE_IMPULSE,
    custom: Boolean = false,
    range: InsightsRange = InsightsRange.All,
    month: YearMonth? = null,
    cell: Int? = null,
    from: LocalDate? = null,
): ImpulseState {
    val months = monthBarsUi(report, IMPULSE_PESO)
    val heat = heatUi(report, IMPULSE_PESO)
    return ImpulseState(
        load = LoadState.Content,
        period = InsightsPeriod(range),
        empty = impulseEmpty(report),
        headline = headlineUi(
            report,
            IMPULSE_TODAY,
            IMPULSE_PESO,
            custom,
            DateRange(
                from,
                from?.let {
                    IMPULSE_TODAY
                },
            ),
        ),
        topTags = topTagsUi(report, ImpulseTags(IMPULSE_TAGS), IMPULSE_PESO),
        moreTags = (report.topTags.size - ImpulseConstants.TOP_TAGS).coerceAtLeast(0),
        months = months,
        monthsCapped = report.months.size > months.size,
        selectedMonth = month?.let { chosen -> months.firstOrNull { it.month == chosen } },
        weekdays = weekdaysUi(report, IMPULSE_PESO),
        heat = heat,
        dayParts = dayPartsUi(report.rules),
        selectedCell = cell?.let(heat::getOrNull),
        untimed = report.untimedCount,
        groups = tagGroups(IMPULSE_TAGS.filterNot { it.isTransfer }, listOf("Food", "Leisure")),
    )
}

fun impulseAdjust(
    custom: Boolean = false,
    text: String = "150",
    error: ErrorCode? = null,
    tags: List<Long> = DEFAULT_TAG_IDS,
): AdjustUi {
    val chosen = ImpulseTags(IMPULSE_TAGS).known(tags)
    val ready = error == null && chosen.isNotEmpty()
    return AdjustUi(
        custom = custom,
        text = text,
        shown = if (custom) text else "150",
        invalid = error != null,
        error = error,
        canSave = ready,
        auto = "₱150",
        count = if (ready) 20 else null,
        rate = if (ready) "41%" else null,
        month = if (ready) YearMonth.of(2026, 11) else null,
        tags = chosen,
        noTags = chosen.isEmpty(),
        symbol = "₱",
        percentile = "35%",
        step = "₱50",
        floor = "₱50",
        cap = "₱1,000",
        zero = "₱0",
    )
}
