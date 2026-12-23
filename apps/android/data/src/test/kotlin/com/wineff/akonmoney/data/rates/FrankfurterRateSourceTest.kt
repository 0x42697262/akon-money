package com.wineff.akonmoney.data.rates

import com.wineff.akonmoney.data.RateConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val FRIDAY: LocalDate = LocalDate.parse("2026-11-13")
private val SUNDAY: LocalDate = LocalDate.parse("2026-11-15")
private const val HTTP_NOT_FOUND = 404
private const val BASE_URL = "https://rates.test/v2"
private const val OK_BODY = """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":63.813}"""
private const val NOT_FOUND_BODY = """{"status":404,"message":"not found"}"""
private const val INVALID_CURRENCY_BODY = """{"status":422,"message":"invalid currency: ABC"}"""

private class ScriptedTransport(private vararg val answers: () -> HttpResponse) : HttpTransport {
    val urls = mutableListOf<String>()
    val headers = mutableListOf<Map<String, String>>()
    val limits = mutableListOf<Int>()

    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpResponse {
        urls += url
        this.headers += headers
        limits += maxBytes
        return answers[minOf(urls.size, answers.size) - 1]()
    }
}

private fun ok(body: String = OK_BODY): () -> HttpResponse = { HttpResponse(RateConstants.HTTP_OK, body) }

private fun status(code: Int, body: String = ""): () -> HttpResponse = { HttpResponse(code, body) }

private fun timeout(): () -> HttpResponse = { throw SocketTimeoutException("read timed out") }

class FrankfurterRateSourceTest {
    private fun TestScope.source(transport: HttpTransport) =
        FrankfurterRateSource(transport, StandardTestDispatcher(testScheduler), BASE_URL)

    @Test
    fun `a good answer is one capped json request for the ecb rate of the pair and day`() = runTest {
        val transport = ScriptedTransport(ok())

        assertEquals(FetchedRate("63.813", FRIDAY), source(transport).fetch("USD", "PHP", FRIDAY))

        assertEquals(listOf("$BASE_URL/providers/ecb/rate/USD/PHP?date=2026-11-13"), transport.urls)
        assertEquals(listOf(mapOf("Accept" to "application/json")), transport.headers)
        assertEquals(listOf(RateConstants.MAX_BODY_BYTES), transport.limits)
    }

    @Test
    fun `a day without a fix answers the nearest earlier published day`() = runTest {
        val transport = ScriptedTransport(ok())

        assertEquals(FetchedRate("63.813", FRIDAY), source(transport).fetch("USD", "PHP", SUNDAY))

        assertEquals(listOf("$BASE_URL/providers/ecb/rate/USD/PHP?date=2026-11-15"), transport.urls)
    }

    @Test
    fun `a server error is retried once after a capped backoff`() = runTest {
        val transport = ScriptedTransport(status(503), ok())

        assertEquals(FetchedRate("63.813", FRIDAY), source(transport).fetch("USD", "PHP", FRIDAY))

        assertEquals(2, transport.urls.size)
        assertEquals(RateConstants.BACKOFF_BASE_MILLIS, currentTime)
    }

    @Test
    fun `throttling and timeouts are retried and give up after two attempts`() = runTest {
        val throttled = ScriptedTransport(status(429), ok())
        assertEquals(FetchedRate("63.813", FRIDAY), source(throttled).fetch("USD", "PHP", FRIDAY))
        assertEquals(2, throttled.urls.size)

        val timingOut = ScriptedTransport(timeout())
        val error = assertFailsWith<DomainError.Network> { source(timingOut).fetch("USD", "PHP", FRIDAY) }
        assertEquals(RateConstants.MAX_ATTEMPTS, timingOut.urls.size)
        assertEquals(SocketTimeoutException::class, error.cause?.let { it::class })
    }

    @Test
    fun `client errors, non-json and oversized answers fail at once`() = runTest {
        val answers =
            listOf(
                status(400),
                status(404, NOT_FOUND_BODY),
                status(422, INVALID_CURRENCY_BODY),
                ok("<html>captive portal</html>"),
                ok(NOT_FOUND_BODY),
                ok(OK_BODY + " ".repeat(RateConstants.MAX_BODY_BYTES)),
            )
        answers.forEach { answer ->
            val transport = ScriptedTransport(answer)
            assertFailsWith<DomainError.Network> { source(transport).fetch("USD", "PHP", FRIDAY) }
            assertEquals(1, transport.urls.size)
        }
    }

    @Test
    fun `answers with a wrong base or quote, a bad date or a bad rate are rejected`() = runTest {
        val bodies =
            listOf(
                """{"date":"2026-11-13","base":"EUR","quote":"PHP","rate":63.813}""",
                """{"date":"2026-11-13","quote":"PHP","rate":63.813}""",
                """{"date":"2026-11-13","base":"USD","quote":"JPY","rate":63.813}""",
                """{"date":"2026-11-13","base":"USD","rate":63.813}""",
                """{"date":"2026-11-13","base":"USD","quote":63.813,"rate":63.813}""",
                """{"date":"13/11/2026","base":"USD","quote":"PHP","rate":63.813}""",
                """{"base":"USD","quote":"PHP","rate":63.813}""",
                """{"date":"2026-11-13","base":"USD","quote":"PHP"}""",
                """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":"63.813"}""",
                """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":-1}""",
                """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":0}""",
                """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":null}""",
                """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":[63.813]}""",
                """{"amount":1.0,"base":"USD","date":"2026-11-13","rates":{"PHP":63.813}}""",
                """[{"date":"2026-11-13","base":"USD","quote":"PHP","rate":63.813}]""",
                """{"status":404,"message":"not found"}""",
            )
        bodies.forEach { body ->
            assertFailsWith<DomainError.Network>(body) { FrankfurterParser.parse(body, "USD", "PHP") }
        }
    }

    @Test
    fun `a transport failure keeps its cause`() = runTest {
        val broken = ScriptedTransport({ throw IOException("connection reset") }, ok())

        assertEquals(FetchedRate("63.813", FRIDAY), source(broken).fetch("USD", "PHP", FRIDAY))
        assertEquals(2, broken.urls.size)
    }

    @Test
    fun `only transport failures and retried throttling or server errors are transient`() = runTest {
        val transient =
            listOf(
                ScriptedTransport(status(500)),
                ScriptedTransport(status(503)),
                ScriptedTransport(status(429)),
                ScriptedTransport(timeout()),
                ScriptedTransport({ throw IOException("connection reset") }),
            )
        val final =
            listOf(
                ScriptedTransport(status(404, NOT_FOUND_BODY)),
                ScriptedTransport(status(422, INVALID_CURRENCY_BODY)),
                ScriptedTransport(ok("<html>captive portal</html>")),
                ScriptedTransport(ok(OK_BODY + " ".repeat(RateConstants.MAX_BODY_BYTES))),
                ScriptedTransport(ok("""{"date":"2026-11-13","base":"USD","quote":"PHP"}""")),
            )

        transient.forEach { transport ->
            val error = assertFailsWith<DomainError.Network> { source(transport).fetch("USD", "PHP", FRIDAY) }
            assertTrue(error.transient, error.message)
        }
        final.forEach { transport ->
            val error = assertFailsWith<DomainError.Network> { source(transport).fetch("USD", "PHP", FRIDAY) }
            assertFalse(error.transient, error.message)
        }
    }

    @Test
    fun `integer, tiny and exponent rates reach the store as plain decimals`() {
        val integer = """{"date":"2026-11-13","base":"USD","quote":"JPY","rate":157}"""
        val tiny = """{"date":"2026-01-05","base":"IDR","quote":"EUR","rate":0.000051216}"""
        val exponent = """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":5.1E-5}"""
        val lowerExponent = """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":5.1e-05}"""

        assertEquals(FetchedRate("157", FRIDAY), FrankfurterParser.parse(integer, "USD", "JPY"))
        assertEquals(
            FetchedRate("0.000051216", LocalDate.parse("2026-01-05")),
            FrankfurterParser.parse(tiny, "IDR", "EUR"),
        )
        assertEquals(FetchedRate("0.000051", FRIDAY), FrankfurterParser.parse(exponent, "USD", "PHP"))
        assertEquals(FetchedRate("0.000051", FRIDAY), FrankfurterParser.parse(lowerExponent, "USD", "PHP"))
        assertEquals(FetchedRate("100", FRIDAY), FrankfurterParser.parse(phpRate("1E+2"), "USD", "PHP"))
        assertEquals(FetchedRate("58.120", FRIDAY), FrankfurterParser.parse(phpRate("58.120"), "USD", "PHP"))
    }

    @Test
    fun `a rate whose plain form is huge is a malformed answer, not a huge string`() = runTest {
        val transport = ScriptedTransport(ok(phpRate("1E+999999999")))

        val error = assertFailsWith<DomainError.Network> { source(transport).fetch("USD", "PHP", FRIDAY) }

        assertEquals(RateConstants.ANSWER_MALFORMED, error.message)
        assertFalse(error.transient)
        assertEquals(1, transport.urls.size)
    }

    @Test
    fun `only rates that fit the store's 38-digit decimals are accepted`() = runTest {
        val tooBig = listOf("1E-40", "1E-39", "1E+38", "1.${"0".repeat(40)}", "${"9".repeat(20)}.${"9".repeat(19)}")
        tooBig.forEach { literal ->
            val error =
                assertFailsWith<DomainError.Network>(literal) {
                    source(ScriptedTransport(ok(phpRate(literal)))).fetch("USD", "PHP", FRIDAY)
                }
            assertEquals(RateConstants.ANSWER_MALFORMED, error.message, literal)
            assertFalse(error.transient, literal)
        }
        val largest = listOf("1E-38", "1E+37", "${"9".repeat(19)}.${"9".repeat(19)}")
        val plain = listOf("0.${"0".repeat(37)}1", "1${"0".repeat(37)}", "${"9".repeat(19)}.${"9".repeat(19)}")
        assertEquals(plain, largest.map { FrankfurterParser.parse(phpRate(it), "USD", "PHP").rate })
    }

    @Test
    fun `each rate failure carries its code`() = runTest {
        suspend fun codeOf(answer: () -> HttpResponse): ErrorCode =
            assertFailsWith<DomainError.Network> { source(ScriptedTransport(answer)).fetch("USD", "PHP", FRIDAY) }.code

        assertEquals(ErrorCode.RateServiceRefused(HTTP_NOT_FOUND), codeOf(status(HTTP_NOT_FOUND, NOT_FOUND_BODY)))
        assertEquals(ErrorCode.RateServiceUnreachable, codeOf(timeout()))
        assertEquals(ErrorCode.RateAnswerInvalid, codeOf(ok("{}")))
        assertEquals(ErrorCode.RateAnswerInvalid, codeOf(ok(" ".repeat(RateConstants.MAX_BODY_BYTES + 1) + OK_BODY)))
    }
}

private fun phpRate(literal: String) = """{"date":"2026-11-13","base":"USD","quote":"PHP","rate":$literal}"""
