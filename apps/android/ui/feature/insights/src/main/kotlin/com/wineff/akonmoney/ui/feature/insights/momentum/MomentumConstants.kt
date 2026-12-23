package com.wineff.akonmoney.ui.feature.insights.momentum

import com.wineff.akonmoney.domain.report.MomentumReport

object MomentumConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val RANGE_KEY = "momentum_range"
    const val FROM_KEY = "momentum_from"
    const val TO_KEY = "momentum_to"
    const val DIALOG_KEY = "momentum_dialog"
    const val EVENT_KEY = "momentum_event"
    const val DRAFT_KEY = "momentum_draft"
    const val PICKER_KEY = "momentum_picker"
    const val DEEP_LINK_KEY = "momentum_deep_link_opened"
    const val DAYS = MomentumReport.DAYS_PER_WINDOW
    const val ROW_RATIO_DECIMALS = 1
    const val EXACT_RATIO_DECIMALS = 2
    const val BIN_DECIMALS = 1
    const val PERCENT_DECIMALS = 0
    const val PERCENT = 100.0
    const val GAUGE_MIN = 0.4
    const val GAUGE_SPAN = 1.2
    const val CATEGORY_MAX_RATIO = 2.0
    const val NEUTRAL_RATIO = 1.0
    const val CENTER = 0.5f
    const val FALLBACK_TAG_ID = -1L
    const val AUTO_FLOOR_MAJOR = 2_000L
    const val AUTO_TOP_PERCENT = 10
    const val NAMED_LEFT_OUT = 2
}
