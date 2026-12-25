package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.ffi.HttpFailure
import com.wineff.akonmoney.ffi.HttpHeaderRecord
import com.wineff.akonmoney.ffi.HttpRequestRecord
import com.wineff.akonmoney.ffi.HttpResponseRecord
import com.wineff.akonmoney.ffi.HttpSender
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class HttpsSyncSender(
    private val serverUrl: String,
    private val connectTimeoutMillis: Int = SyncConstants.CONNECT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = SyncConstants.READ_TIMEOUT_MILLIS,
    private val open: (URL) -> HttpURLConnection = { url -> url.openConnection() as HttpURLConnection },
) : HttpSender {
    override fun send(request: HttpRequestRecord): HttpResponseRecord {
        val url = target(request.path) ?: throw HttpFailure.Unreachable()
        val connection = try {
            open(url)
        } catch (failure: IOException) {
            throw HttpFailure.Unreachable().apply { initCause(failure) }
        }
        try {
            return exchange(connection, request)
        } catch (failure: IOException) {
            throw HttpFailure.Unreachable().apply { initCause(failure) }
        } finally {
            connection.disconnect()
        }
    }

    private fun target(path: String): URL? {
        val relative = path.startsWith(SyncConstants.PATH_PREFIX) &&
            !path.startsWith(SyncConstants.NETWORK_PATH_PREFIX)
        val base = runCatching { URI(serverUrl) }.getOrNull()
        val url = runCatching { URI(serverUrl + path).toURL() }.getOrNull()
        val safe = relative && base != null && base.scheme == SyncConstants.HTTPS_SCHEME && url != null &&
            url.protocol == SyncConstants.HTTPS_SCHEME && url.host == base.host
        return url.takeIf { safe }
    }

    private fun exchange(connection: HttpURLConnection, request: HttpRequestRecord): HttpResponseRecord {
        connection.connectTimeout = connectTimeoutMillis
        connection.readTimeout = readTimeoutMillis
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.requestMethod = request.method
        request.headers.forEach { header -> connection.setRequestProperty(header.name, header.value) }
        if (request.body.isNotEmpty()) {
            connection.doOutput = true
            connection.outputStream.use { it.write(request.body) }
        }
        val status = connection.responseCode
        val stream = if (status in HTTP_SUCCESS) connection.inputStream else connection.errorStream
        val body = stream?.use { it.readCapped(request.maxResponseBytes) } ?: ByteArray(0)
        val headers = connection.headerFields.orEmpty()
            .filterKeys { it != null }
            .flatMap { (name, values) -> values.map { value -> HttpHeaderRecord(checkNotNull(name), value) } }
        return HttpResponseRecord(status.toUShort(), headers, body)
    }

    private fun InputStream.readCapped(cap: ULong): ByteArray {
        val limit = cap.coerceAtMost(Int.MAX_VALUE.toULong()).toLong()
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(SyncConstants.READ_BUFFER_BYTES)
        var read = read(buffer)
        while (read >= 0) {
            if (output.size().toLong() + read > limit) throw HttpFailure.TooLarge()
            output.write(buffer, 0, read)
            read = read(buffer)
        }
        return output.toByteArray()
    }

    private companion object {
        val HTTP_SUCCESS = 200..299
    }
}
