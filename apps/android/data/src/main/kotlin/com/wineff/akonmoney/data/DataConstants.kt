package com.wineff.akonmoney.data

object DataConstants {
    const val DATABASE_FILE_NAME = "akon-money.db"
    const val SPENT_AT_PATTERN = "yyyy-MM-dd'T'HH:mm:ssXXX"
    const val ISO_DATE_LENGTH = 10
    const val FALLBACK_EXPONENT = 2
    const val SECONDS_PER_MINUTE = 60
    const val TEMP_FILE_PREFIX = "akon-money-"
    const val TEMP_DB_SUFFIX = ".db"
    const val TEMP_CSV_SUFFIX = ".csv"
    const val OUTPUT_MODE_TRUNCATE = "wt"
    val SQLITE_SIDE_FILE_SUFFIXES: List<String> = listOf("-wal", "-shm", "-journal")
}

object RateConstants {
    const val FRANKFURTER_BASE_URL = "https://api.frankfurter.dev/v1"
    const val CONNECT_TIMEOUT_MILLIS = 10_000
    const val READ_TIMEOUT_MILLIS = 10_000
    const val HTTP_OK = 200
    const val ACCEPT_HEADER = "Accept"
    const val JSON_MEDIA_TYPE = "application/json"
    const val FIELD_DATE = "date"
    const val FIELD_RATES = "rates"
    const val LOG_SERVICE = "rates"
    const val FETCH_FAILED_EVENT = "rate_fetch_failed"
    const val FROM_FIELD = "from"
    const val TO_FIELD = "to"
    const val CAUSE_FIELD = "cause"
    const val NO_CAUSE = "none"
}

internal object DataMessages {
    const val STORED_VALUE_MALFORMED = "stored value is malformed: "
    const val STORE_DATE_MALFORMED = "store returned a malformed date"
    const val STORE_MONTH_MALFORMED = "store returned a malformed month"
    const val RATE_ORIGIN_UNKNOWN = "store returned an unknown rate origin"
}

internal object DataLogEvents {
    const val STORE_SERVICE = "store"
    const val STORED_VALUE_MALFORMED = "stored_value_malformed"
    const val KEY_FIELD = "key"
}

object DebugLogConstants {
    const val LOG_FILE_NAME = "debug.log"
    const val FLAG_FILE_NAME = "debug-log.enabled"
    const val MAX_LOG_BYTES = 1_048_576L
    const val TRIM_TO_BYTES = 524_288L
}
