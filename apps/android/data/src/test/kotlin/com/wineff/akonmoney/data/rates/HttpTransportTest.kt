package com.wineff.akonmoney.data.rates

import com.sun.net.httpserver.HttpServer
import com.wineff.akonmoney.data.RateConstants
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CAP = 64
private const val OVERSIZE = CAP + 100
private const val NOT_FOUND = 404

class HttpTransportTest {
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val seenAccept = CopyOnWriteArrayList<String?>()

    init {
        server.createContext("/big") { exchange ->
            seenAccept += exchange.requestHeaders.getFirst(RateConstants.ACCEPT_HEADER)
            val body = ByteArray(OVERSIZE) { 'a'.code.toByte() }
            exchange.sendResponseHeaders(RateConstants.HTTP_OK, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/missing") { exchange ->
            exchange.sendResponseHeaders(NOT_FOUND, -1)
            exchange.close()
        }
        server.start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    @Test
    fun `a stream is read up to the limit and a short stream is read whole`() {
        assertEquals(CAP, ByteArrayInputStream(ByteArray(OVERSIZE)).readAtMost(CAP).size)
        assertEquals(10, ByteArrayInputStream(ByteArray(10)).readAtMost(CAP).size)
        assertEquals(0, ByteArrayInputStream(ByteArray(0)).readAtMost(CAP).size)
    }

    @Test
    fun `the url connection transport sends its headers and reads at most one byte past the cap`() {
        val transport = UrlConnectionTransport()
        val headers = mapOf(RateConstants.ACCEPT_HEADER to RateConstants.JSON_MEDIA_TYPE)

        val response = transport.get(url("/big"), headers, CAP)

        assertEquals(RateConstants.HTTP_OK, response.status)
        assertEquals(CAP + 1, response.body.length)
        assertEquals(listOf<String?>(RateConstants.JSON_MEDIA_TYPE), seenAccept)
        assertEquals(HttpResponse(NOT_FOUND, ""), transport.get(url("/missing"), headers, CAP))
    }
}
