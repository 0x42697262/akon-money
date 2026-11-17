package com.wineff.akonmoney.data.debuglog

import com.wineff.akonmoney.domain.repository.LogLevel
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal object DebugLogFormat {
    const val MAX_MESSAGE_CHARS = 2_048
    private const val MAX_SERVICE_CHARS = 24
    private const val MAX_TOKEN_CHARS = 48
    private const val MAX_VALUE_CHARS = 120
    private const val LEVEL_WIDTH = 5
    private const val SERVICE_WIDTH = 9
    private const val SEPARATOR = "  "
    private const val UNKNOWN_SERVICE = "unknown"
    private const val FALLBACK_EVENT = "frontend_event"
    private const val FALLBACK_FIELD = "field"
    private const val NULL_VALUE = "null"
    private const val INVALID_NUMBER = "invalid_number"
    private const val STAMP_PATTERN = "yyyy-MM-dd HH:mm:ss.SSS"
    private const val ASCII_LIMIT = 128
    private const val SERVICE_PUNCTUATION = "._:-"

    private val stampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern(STAMP_PATTERN)
    private val forbiddenField =
        Regex(
            "(^|_)(amount|content|description|filename|label|message|name|note|notes|path|query|search" +
                "|text|uri|value)(_|$)",
        )
    private val tokenJunk = Regex("[^a-z0-9_.:-]+")
    private val camelBoundary = Regex("([a-z0-9])([A-Z])")
    private val lineBreaks = Regex("[\\r\\n\\t]+")
    private val levels =
        mapOf(LogLevel.Debug to "DEBUG", LogLevel.Info to "INFO", LogLevel.Warn to "WARN", LogLevel.Error to "ERROR")

    fun stamp(time: LocalDateTime): String = time.format(stampFormat)

    fun line(time: LocalDateTime, level: LogLevel, service: String, message: String): String? {
        val text = sanitize(message)
        if (text.isEmpty()) return null
        return listOf(
            stamp(time),
            levels.getValue(level).padEnd(LEVEL_WIDTH),
            service(service).padEnd(SERVICE_WIDTH),
            text,
        )
            .joinToString(SEPARATOR)
    }

    fun event(event: String, fields: Map<String, Any?>): String {
        val parts = mutableListOf(token(event, FALLBACK_EVENT))
        fields.forEach { (rawKey, value) ->
            val key = token(rawKey.replace(camelBoundary, "$1_$2"), FALLBACK_FIELD)
            if (!forbiddenField.containsMatchIn(key)) parts += "$key=${fieldValue(value)}"
        }
        return parts.joinToString(" ")
    }

    private fun service(raw: String): String = raw
        .trim()
        .take(MAX_SERVICE_CHARS)
        .map { char -> if (char.isServiceChar()) char else '_' }
        .joinToString("")
        .lowercase()
        .ifEmpty { UNKNOWN_SERVICE }

    private fun Char.isServiceChar(): Boolean = (isLetterOrDigit() && code < ASCII_LIMIT) || this in SERVICE_PUNCTUATION

    private fun sanitize(message: String): String = message
        .trim()
        .take(MAX_MESSAGE_CHARS)
        .map { if (it.isISOControl()) ' ' else it }
        .joinToString("")

    private fun token(value: String, fallback: String): String =
        value.trim().lowercase().replace(tokenJunk, "_").take(MAX_TOKEN_CHARS).ifEmpty { fallback }

    private fun fieldValue(value: Any?): String = when (value) {
        null -> NULL_VALUE
        is Double -> if (value.isFinite()) value.toString() else INVALID_NUMBER
        is Float -> if (value.isFinite()) value.toString() else INVALID_NUMBER
        is Number, is Boolean -> value.toString()
        else -> JsonPrimitive(value.toString().replace(lineBreaks, " ").take(MAX_VALUE_CHARS)).toString()
    }
}
