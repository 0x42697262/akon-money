package com.wineff.akonmoney.domain

object DomainConstants {
    const val DEFAULT_PAGE_SIZE = 50
    const val MAX_PAGE_SIZE = 200
    const val DEFAULT_MOST_USED_TAGS = 8
    const val DEFAULT_MAIN_CURRENCY = "PHP"
    val DEFAULT_ADD_SHEET_CURRENCIES: List<String> = listOf("USD")
    const val DEFAULT_UNUSUAL_DAY_FACTOR = 3.0
    const val DEFAULT_UNUSUAL_DAYS_PER_MONTH = 2
    const val MEDIAN_HALF = 2
    const val MAX_NOTE_LENGTH = 64
}
