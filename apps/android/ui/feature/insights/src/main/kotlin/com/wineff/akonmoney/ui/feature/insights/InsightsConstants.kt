package com.wineff.akonmoney.ui.feature.insights

object InsightsConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val TAB_STATE_KEY = "insights_tab"
    const val TAG_STATE_KEY = "drill_tag"
    const val MONTH_STATE_KEY = "insights_selected_month"
    const val WEEKDAY_STATE_KEY = "insights_selected_weekday"
    const val DAY_STATE_KEY = "insights_selected_day"
    const val DRILL_MONTH_STATE_KEY = "drill_selected_month"
    const val PERCENT = 100.0
    const val FLAT_CHANGE_PCT = 1.0
    const val MONTHS_SHOWN = 12L
    const val TOP_ROWS = 5
    const val DATE_PATTERN = "MMM d"
    const val DATE_YEAR_PATTERN = "MMM d, yyyy"
    const val MONTH_PATTERN = "MMMM"
    const val MONTH_YEAR_PATTERN = "MMMM yyyy"
    const val MONTH_SHORT_YEAR_PATTERN = "MMM yyyy"
    const val TIME_PATTERN = "HH:mm"
    const val UNCATEGORIZED = "Uncategorized"
    const val WEEKDAY_TEXT_LENGTH = 3

    val TIER_MAXIMA: List<Pair<String, Long?>> =
        listOf(
            "Micro" to 20L,
            "Small" to 100L,
            "Medium" to 500L,
            "Large" to 1_000L,
            "Major" to 5_000L,
            "Massive" to null,
        )
}
