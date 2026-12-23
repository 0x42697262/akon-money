package com.wineff.akonmoney.data.rates

import com.wineff.akonmoney.data.RateConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.RateOrigin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.math.BigDecimal
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeParseException

data class FetchedRate(val rate: String, val publishedOn: LocalDate)

fun interface RateSource {
    suspend fun fetch(base: String, symbol: String, date: LocalDate): FetchedRate
}

internal object RateRules {
    fun originOf(requested: LocalDate, published: LocalDate, today: LocalDate): RateOrigin = when {
        !published.isBefore(requested) -> RateOrigin.Ecb
        requested.isBefore(today) -> RateOrigin.Ecb
        else -> RateOrigin.EcbProvisional
    }
}

private fun invalidAnswer(detail: String) = DomainError.Network(detail, code = ErrorCode.RateAnswerInvalid)

internal object FrankfurterParser {
    fun parse(body: String, base: String, symbol: String): FetchedRate {
        val root =
            objectOrNull(body)
                ?.takeIf { it.text(RateConstants.FIELD_BASE).equals(base, ignoreCase = true) }
                ?.takeIf { it.text(RateConstants.FIELD_QUOTE).equals(symbol, ignoreCase = true) }
        val date = root?.text(RateConstants.FIELD_DATE)?.let(::dateOrNull)
        val rate = root?.get(RateConstants.FIELD_RATE)?.let(::rateOrNull)
        if (date == null || rate == null) throw invalidAnswer(RateConstants.ANSWER_MALFORMED)
        return FetchedRate(rate, date)
    }

    private fun objectOrNull(body: String): JsonObject? = try {
        Json.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

    private fun JsonObject.text(field: String): String? =
        (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun dateOrNull(text: String): LocalDate? = try {
        LocalDate.parse(text)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun rateOrNull(element: JsonElement): String? {
        val number = (element as? JsonPrimitive)?.takeIf { !it.isString }?.content ?: return null
        return decimalOrNull(number)?.takeIf { it.fitsStore() }?.takeIf { it.signum() == 1 }?.toPlainString()
    }

    private fun BigDecimal.fitsStore(): Boolean {
        val fractionDigits = scale().toLong().coerceAtLeast(0)
        val integerDigits = (precision().toLong() - scale()).coerceAtLeast(0)
        return fractionDigits <= RateConstants.MAX_RATE_FRACTION_DIGITS &&
            integerDigits + fractionDigits <= RateConstants.MAX_RATE_DIGITS
    }

    private fun decimalOrNull(text: String): BigDecimal? = try {
        BigDecimal(text)
    } catch (_: NumberFormatException) {
        null
    }
}

class FrankfurterRateSource(
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = RateConstants.FRANKFURTER_BASE_URL,
) : RateSource {
    override suspend fun fetch(base: String, symbol: String, date: LocalDate): FetchedRate = withContext(dispatcher) {
        val path = "${RateConstants.ECB_RATE_PATH}/${encode(base)}/${encode(symbol)}"
        val url = "$baseUrl/$path?${RateConstants.QUERY_DATE}=$date"
        FrankfurterParser.parse(bodyOf(url), base, symbol)
    }

    private suspend fun bodyOf(url: String): String {
        var attempts = 1
        var outcome = tryOnce(url)
        while (outcome is Attempt.Failed && outcome.error.transient && attempts < RateConstants.MAX_ATTEMPTS) {
            delay(backoffMillis(attempts))
            attempts += 1
            outcome = tryOnce(url)
        }
        return when (outcome) {
            is Attempt.Answered -> outcome.body
            is Attempt.Failed -> throw outcome.error
        }
    }

    private fun tryOnce(url: String): Attempt {
        val response =
            try {
                transport.get(url, JSON_HEADERS, RateConstants.MAX_BODY_BYTES)
            } catch (error: IOException) {
                return Attempt.Failed(DomainError.Network(RateConstants.SERVICE_UNREACHABLE, error, transient = true))
            }
        val oversized = response.body.toByteArray().size > RateConstants.MAX_BODY_BYTES
        return when {
            oversized -> Attempt.Failed(invalidAnswer(RateConstants.ANSWER_TOO_LARGE))

            response.status == RateConstants.HTTP_OK -> Attempt.Answered(response.body)

            else -> Attempt.Failed(
                DomainError.Network(
                    RateConstants.ANSWER_STATUS + response.status,
                    transient = response.status.isTransient(),
                    code = ErrorCode.RateServiceRefused(response.status),
                ),
            )
        }
    }

    private fun Int.isTransient(): Boolean =
        this == RateConstants.HTTP_TOO_MANY_REQUESTS || this >= RateConstants.HTTP_SERVER_ERROR

    private fun backoffMillis(attempt: Int): Long =
        minOf(RateConstants.BACKOFF_BASE_MILLIS shl (attempt - 1), RateConstants.BACKOFF_CAP_MILLIS)

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private sealed interface Attempt {
        data class Answered(val body: String) : Attempt

        data class Failed(val error: DomainError.Network) : Attempt
    }

    private companion object {
        val JSON_HEADERS = mapOf(RateConstants.ACCEPT_HEADER to RateConstants.JSON_MEDIA_TYPE)
    }
}
