package com.wineff.akonmoney.ui.feature.insights

import java.time.YearMonth

internal fun monthRuns(months: List<YearMonth>): List<List<YearMonth>> {
    val runs = mutableListOf<MutableList<YearMonth>>()
    months.sorted().forEach { month ->
        val last = runs.lastOrNull()
        if (last != null && last.last().plusMonths(1) == month) last += month else runs += mutableListOf(month)
    }
    return runs
}
