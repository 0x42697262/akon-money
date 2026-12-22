package com.wineff.akonmoney.ui.feature.tags

object TagsConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val SEARCH_STATE_KEY = "tags_search"
    const val DIALOG_STATE_KEY = "tags_dialog"
    const val DEFAULT_CATEGORY = "Custom"
    const val DEFAULT_COLOR = "#2B6FF0"
    const val CATEGORY_KEY_PREFIX = "category:"
    const val TAG_KEY_PREFIX = "tag:"
    const val HEX_PREFIX = "#"
    const val HEX_DIGITS = 6
    const val HEX_RADIX = 16
    val PALETTE: List<String> =
        listOf(
            "#FF9500",
            "#30B0C7",
            "#AF52DE",
            "#34C759",
            "#FF3B30",
            "#5856D6",
            "#A2845E",
            "#FF2D55",
            "#8E8E93",
            "#2B6FF0",
        )
}
