package com.wineff.akonmoney.data.rates

import com.wineff.akonmoney.data.RateConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.RateOrigin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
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

internal object FrankfurterParser {
    fun parse(body: String, symbol: String): FetchedRate = try {
        val root = Json.parseToJsonElement(body).jsonObject
        val date = (root[RateConstants.FIELD_DATE] as? JsonPrimitive)?.content
        val rate = (root[RateConstants.FIELD_RATES]?.jsonObject?.get(symbol) as? JsonPrimitive)?.content
        if (date == null || rate == null) throw DomainError.Network("rate for $symbol missing")
        FetchedRate(rate, LocalDate.parse(date))
    } catch (error: IllegalArgumentException) {
        throw DomainError.Network(error.message ?: symbol, error)
    } catch (error: DateTimeParseException) {
        throw DomainError.Network(error.message ?: symbol, error)
    }
}

class FrankfurterRateSource(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = RateConstants.FRANKFURTER_BASE_URL,
) : RateSource {
    override suspend fun fetch(base: String, symbol: String, date: LocalDate): FetchedRate = withContext(dispatcher) {
        val url = URL("$baseUrl/$date?base=${encode(base)}&symbols=${encode(symbol)}")
        try {
            FrankfurterParser.parse(get(url), symbol)
        } catch (error: IOException) {
            throw DomainError.Network(error.message ?: url.toString(), error)
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun get(url: URL): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = RateConstants.CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = RateConstants.READ_TIMEOUT_MILLIS
            connection.setRequestProperty(RateConstants.ACCEPT_HEADER, RateConstants.JSON_MEDIA_TYPE)
            val code = connection.responseCode
            if (code != RateConstants.HTTP_OK) throw IOException("HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
