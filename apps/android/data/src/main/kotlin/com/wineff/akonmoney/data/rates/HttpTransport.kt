package com.wineff.akonmoney.data.rates

import com.wineff.akonmoney.data.RateConstants
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class HttpResponse(val status: Int, val body: String)

fun interface HttpTransport {
    fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpResponse
}

class UrlConnectionTransport(
    private val connectTimeoutMillis: Int = RateConstants.CONNECT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = RateConstants.READ_TIMEOUT_MILLIS,
) : HttpTransport {
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            headers.forEach(connection::setRequestProperty)
            val status = connection.responseCode
            if (status != RateConstants.HTTP_OK) return HttpResponse(status, "")
            val body = connection.inputStream.use { it.readAtMost(maxBytes + 1) }
            return HttpResponse(status, body.toString(Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(RateConstants.READ_BUFFER_BYTES)
        var read = 0
        while (read >= 0 && output.size() < limit) {
            read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
            if (read > 0) output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
