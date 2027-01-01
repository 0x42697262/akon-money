package com.wineff.akonmoney.data

object DataConstants {
    const val DATABASE_FILE_NAME = "akon-money.db"
    const val SPENT_AT_PATTERN = "yyyy-MM-dd'T'HH:mm:ssXXX"
    const val FALLBACK_EXPONENT = 2
    const val TEMP_FILE_PREFIX = "akon-money-"
    const val TEMP_DB_SUFFIX = ".db"
    const val TEMP_CSV_SUFFIX = ".csv"
    const val OUTPUT_MODE_TRUNCATE = "wt"
    const val CSV_SHARE_DIR = "csv-share"
    const val CSV_SHARE_AUTHORITY = ".csv-share"
    val SQLITE_SIDE_FILE_SUFFIXES: List<String> = listOf("-wal", "-shm", "-journal")
}

object RateConstants {
    const val FRANKFURTER_BASE_URL = "https://api.frankfurter.dev/v2"
    const val CONNECT_TIMEOUT_MILLIS = 10_000
    const val READ_TIMEOUT_MILLIS = 10_000
    const val HTTP_OK = 200
    const val HTTP_TOO_MANY_REQUESTS = 429
    const val HTTP_SERVER_ERROR = 500
    const val ACCEPT_HEADER = "Accept"
    const val JSON_MEDIA_TYPE = "application/json"
    const val ECB_RATE_PATH = "providers/ecb/rate"
    const val QUERY_DATE = "date"
    const val FIELD_BASE = "base"
    const val FIELD_QUOTE = "quote"
    const val FIELD_DATE = "date"
    const val FIELD_RATE = "rate"
    const val MAX_BODY_BYTES = 8_192
    const val MAX_RATE_DIGITS = 38
    const val MAX_RATE_FRACTION_DIGITS = 38
    const val READ_BUFFER_BYTES = 1_024
    const val MAX_ATTEMPTS = 2
    const val BACKOFF_BASE_MILLIS = 500L
    const val BACKOFF_CAP_MILLIS = 2_000L
    const val SERVICE_UNREACHABLE = "rate service unreachable"
    const val ANSWER_STATUS = "rate service answered HTTP "
    const val ANSWER_TOO_LARGE = "rate service answer is too large"
    const val ANSWER_MALFORMED = "rate service answer has no valid rate"
    const val LOG_SERVICE = "rates"
    const val FETCH_FAILED_EVENT = "rate_fetch_failed"
    const val FROM_FIELD = "from"
    const val TO_FIELD = "to"
    const val CAUSE_FIELD = "cause"
    const val CODE_FIELD = "code"
    const val NO_CAUSE = "none"
}

internal object DataMessages {
    const val STORED_VALUE_MALFORMED = "stored value is malformed: "
    const val STORE_DATE_MALFORMED = "store returned a malformed date"
    const val STORE_MONTH_MALFORMED = "store returned a malformed month"
    const val RATE_ORIGIN_UNKNOWN = "store returned an unknown rate origin"
    const val STORE_FAILED = "store failed unexpectedly"
    const val SYNC_NOT_CONFIGURED = "sync is not configured in this build"
    const val SECRET_NOT_TEXT = "a secret holds a character that is not text"
    const val BACKUP_NOT_LISTED = "not one of the listed automatic backups"
}

internal object DataLogEvents {
    const val STORE_SERVICE = "store"
    const val STORED_VALUE_MALFORMED = "stored_value_malformed"
    const val STORED_VALUE_RESET = "stored_value_reset"
    const val KEY_FIELD = "key"
    const val RESTORE_DATES_REPAIRED = "restore_dates_repaired"
    const val COUNT_FIELD = "count"
}

object DebugLogConstants {
    const val LOG_FILE_NAME = "debug.log"
    const val FLAG_FILE_NAME = "debug-log.enabled"
    const val MAX_LOG_BYTES = 1_048_576L
    const val TRIM_TO_BYTES = 524_288L
    const val PROCESS_EXITS_CHECKPOINT = "process-exits-checked"
}
