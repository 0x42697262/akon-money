package com.wineff.akonmoney.ui.feature.editor

object EditorConstants {
    const val STOP_TIMEOUT_MILLIS = 5_000L
    const val NOTE_MAX_LENGTH = 64
    const val EXPRESSION_MAX_LENGTH = 40
    const val RECENT_LOOKBACK = 100
    const val REPEAT_CHOICES = 5
    const val DRAFT_STATE_KEY = "draft"
    const val DIALOG_STATE_KEY = "dialog"
    const val TAGS_TOUCHED_STATE_KEY = "tags_touched"
    const val PICKER_STATE_KEY = "tag_picker"
    const val SUGGEST_DEBOUNCE_MILLIS = 400L
    const val SUGGESTION_LIMIT = 3
    const val DOUBLE_ZERO = "00"
    const val DECIMAL_POINT = '.'
    const val OPEN_PAREN = '('
    const val CLOSE_PAREN = ')'
    const val PLUS = '+'
    const val MINUS = '\u2212'
    const val TIMES = '\u00D7'
    const val DIVIDE = '\u00F7'
    val OPERATORS: Set<Char> = setOf(PLUS, MINUS, TIMES, DIVIDE)
}
