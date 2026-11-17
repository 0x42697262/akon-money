package com.wineff.akonmoney.ui.core.components.chart

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

object ChartConstants {
    const val MONTH_LABEL_LENGTH = 3
    const val MONTH_LABEL_DP = 26f
    const val DAY_LABEL_DP = 16f
    const val DAY_LABEL_STEP = 7
    const val MONTH_LABEL_STRIDE = 2
}

enum class ChartLabelStyle { Months, Days, Weekdays }

object ChartLabels {
    fun visible(count: Int, selected: Int?, style: ChartLabelStyle, widthDp: Float): Set<Int> {
        if (count <= 0) return emptySet()
        val slot = widthDp / count
        val labelDp = if (style == ChartLabelStyle.Days) ChartConstants.DAY_LABEL_DP else ChartConstants.MONTH_LABEL_DP
        val base = baseLabels(count, style, slot >= labelDp)
        val pick = selected?.takeIf { it in 0 until count && it !in base }
        return if (pick == null) base else base.filter { abs(it - pick) * slot >= labelDp }.toSet() + pick
    }

    private fun baseLabels(count: Int, style: ChartLabelStyle, roomy: Boolean): Set<Int> = when (style) {
        ChartLabelStyle.Weekdays -> (0 until count).toSet()

        ChartLabelStyle.Days -> (0 until count step ChartConstants.DAY_LABEL_STEP).toSet()

        ChartLabelStyle.Months ->
            if (roomy) {
                (0 until count).toSet()
            } else {
                (count - 1 downTo 0 step ChartConstants.MONTH_LABEL_STRIDE).toSet()
            }
    }
}

fun monthAxisLabel(month: YearMonth, locale: Locale): String =
    month.month.getDisplayName(TextStyle.SHORT, locale).take(ChartConstants.MONTH_LABEL_LENGTH)

fun weekdayAxisLabel(day: DayOfWeek, locale: Locale): String = day.getDisplayName(TextStyle.SHORT, locale)

fun dayAxisLabel(date: LocalDate): String = date.dayOfMonth.toString()
