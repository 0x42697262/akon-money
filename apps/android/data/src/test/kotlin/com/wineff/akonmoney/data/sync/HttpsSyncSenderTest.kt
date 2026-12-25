package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.ffi.HttpFailure
import com.wineff.akonmoney.ffi.HttpHeaderRecord
import com.wineff.akonmoney.ffi.HttpRequestRecord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val CAP = 16uL
private const val OK = 200
private const val BAD_REQUEST = 400
private const val TIMEOUT = 1_234

private class FakeConnection(url: URL, private val status: Int, private val body: ByteArray) : HttpURLConnection(url) {
    val sent = ByteArrayOutputStream()
    val headers = mutableMapOf<String, String>()
    var connectedTo: URL? = null

    override fun connect() {
        connectedTo = url
    }

    override fun disconnect() = Unit

    override fun usingProxy(): Boolean = false

    override fun getResponseCode(): Int = status

    override fun getInputStream(): InputStream = ByteArrayInputStream(body)

    override fun getErrorStream(): InputStream = ByteArrayInputStream(body)

    override fun getOutputStream(): OutputStream = sent

    override fun setRequestProperty(key: String, value: String) {
        headers[key] = value
    }

    override fun getHeaderFields(): Map<String?, List<String>> = mapOf(
        null to listOf("HTTP/1.1"),
        "retry-after" to listOf("3"),
    )
}

private fun request(path: String = "/v1/head", body: ByteArray = ByteArray(0)) = HttpRequestRecord(
    method = "POST",
    path = path,
    headers = listOf(HttpHeaderRecord("content-type", "application/json")),
    body = body,
    maxResponseBytes = CAP,
)

class HttpsSyncSenderTest {
    @Test
    fun `a request goes to the configured https server with its headers, body and timeouts`() {
        var opened: FakeConnection? = null
        val sender = HttpsSyncSender("https://sync.example.org", TIMEOUT, TIMEOUT) { url ->
            FakeConnection(url, OK, "{}".toByteArray()).also { opened = it }
        }
        val response = sender.send(request(body = "{\"a\":1}".toByteArray()))
        val connection = checkNotNull(opened)
        assertEquals("https://sync.example.org/v1/head", connection.url.toString())
        assertEquals("application/json", connection.headers["content-type"])
        assertEquals("{\"a\":1}", connection.sent.toString(Charsets.UTF_8))
        assertEquals(TIMEOUT, connection.connectTimeout)
        assertEquals(TIMEOUT, connection.readTimeout)
        assertEquals(OK.toUShort(), response.status)
        assertContentEquals("{}".toByteArray(), response.body)
        assertTrue(response.headers.any { it.name == "retry-after" && it.value == "3" })
    }

    @Test
    fun `an error answer keeps its status and body so Rust can read the wire error`() {
        val sender = HttpsSyncSender("https://sync.example.org", TIMEOUT, TIMEOUT) { url ->
            FakeConnection(url, BAD_REQUEST, "{\"code\":\"x\"}".toByteArray())
        }
        val response = sender.send(request())
        assertEquals(BAD_REQUEST.toUShort(), response.status)
        assertEquals("{\"code\":\"x\"}", response.body.toString(Charsets.UTF_8))
    }

    @Test
    fun `a body above the cap is refused instead of read whole`() {
        val sender = HttpsSyncSender("https://sync.example.org", TIMEOUT, TIMEOUT) { url ->
            FakeConnection(url, OK, ByteArray(CAP.toInt() + 1))
        }
        assertFailsWith<HttpFailure.TooLarge> { sender.send(request()) }
    }

    @Test
    fun `a server that is not https is never contacted and a path that leaves the server is refused`() {
        var contacted = false
        val plain = HttpsSyncSender("http://sync.example.org", TIMEOUT, TIMEOUT) { url ->
            contacted = true
            FakeConnection(url, OK, ByteArray(0))
        }
        assertFailsWith<HttpFailure.Unreachable> { plain.send(request()) }
        val tls = HttpsSyncSender("https://sync.example.org", TIMEOUT, TIMEOUT) { url ->
            contacted = true
            FakeConnection(url, OK, ByteArray(0))
        }
        assertFailsWith<HttpFailure.Unreachable> { tls.send(request(path = "//evil.example.org/v1/head")) }
        assertEquals(false, contacted)
    }

    @Test
    fun `a connection failure is unreachable`() {
        val sender = HttpsSyncSender("https://sync.example.org", TIMEOUT, TIMEOUT) { throw java.io.IOException("down") }
        assertFailsWith<HttpFailure.Unreachable> { sender.send(request()) }
    }
}

class HttpsSyncSenderHardeningTest {
    @Test
    fun `the connection follows no redirect and uses no cache`() {
        var opened: FakeConnection? = null
        val sender = HttpsSyncSender("https://sync.example.org", TIMEOUT, TIMEOUT) { url ->
            FakeConnection(url, OK, ByteArray(0)).also { opened = it }
        }
        sender.send(request())
        val connection = checkNotNull(opened)
        assertEquals(false, connection.instanceFollowRedirects)
        assertEquals(false, connection.useCaches)
    }
}
