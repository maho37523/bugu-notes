package com.dspro.android.media

import com.dspro.android.network.LinkMetaExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

internal class HttpRedirectClient(
    private val checkHost: (URL) -> Unit = LinkMetaExtractor::requirePublicHost,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    data class Response<T>(val uri: URI, val status: Int, val body: T?)

    suspend fun read(
        uri: URI,
        headers: Map<String, String>,
        allowed: (URI) -> Boolean,
        maxBytes: Int,
        stopAt: (URI) -> Boolean = { false },
        cookieAllowed: (URI) -> Boolean = { it.host.equals(uri.host, ignoreCase = true) },
        cookiesForHop: ((URI) -> String?)? = null,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): Response<String> = get(
        uri, headers, allowed, stopAt, cookieAllowed, cookiesForHop, connectTimeoutMs, readTimeoutMs,
    ) { connection, _, status ->
        if (status in 200..299 && maxBytes > 0) {
            connection.inputStream.use { it.readDistillBytes(maxBytes).toString(Charsets.UTF_8) }
        } else null
    }

    suspend fun post(
        uri: URI,
        headers: Map<String, String>,
        body: String,
        allowed: (URI) -> Boolean,
        maxBytes: Int,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): Response<String> = request(uri, headers, allowed, connectTimeoutMs, readTimeoutMs, "POST", body) { connection, _, status ->
        if (status in 200..299 && maxBytes > 0) {
            connection.inputStream.use { it.readDistillBytes(maxBytes).toString(Charsets.UTF_8) }
        } else if (status !in 200..299) {
            connection.errorStream?.use { it.readDistillBytes(maxBytes.coerceAtMost(256 * 1024)).toString(Charsets.UTF_8) }
        } else null
    }

    @OptIn(InternalCoroutinesApi::class)
    suspend fun <T> get(
        initial: URI,
        headers: Map<String, String>,
        allowed: (URI) -> Boolean,
        stopAt: (URI) -> Boolean = { false },
        cookieAllowed: (URI) -> Boolean = { it.host.equals(initial.host, ignoreCase = true) },
        cookiesForHop: ((URI) -> String?)? = null,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        consume: suspend (HttpURLConnection, URI, Int) -> T?,
    ): Response<T> = withContext(Dispatchers.IO) {
        var uri = initial
        val coroutine = currentCoroutineContext()
        repeat(MAX_REDIRECTS + 1) { hop ->
            coroutine.ensureActive()
            if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank() ||
                uri.userInfo != null || uri.toASCIIString().length > 4096 || !allowed(uri)) {
                throw IOException("跳转目标不属于允许的站点")
            }
            if (hop > 0 && stopAt(uri)) return@withContext Response(uri, 0, null)
            val url = uri.toURL()
            checkHost(url)
            val connection = open(url)
            val cancel = coroutine.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
                if (cause is CancellationException) connection.disconnect()
            }
            try {
                coroutine.ensureActive()
                connection.apply {
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    useCaches = false
                    headers.forEach { (name, value) ->
                        if (!name.equals("Cookie", true) || url.protocol == "https" && cookieAllowed(uri)) {
                            setRequestProperty(name, value)
                        }
                    }
                    if (url.protocol == "https" && cookieAllowed(uri)) {
                        cookiesForHop?.invoke(uri)?.takeIf(String::isNotBlank)?.let { setRequestProperty("Cookie", it) }
                    }
                }
                val status = connection.responseCode
                if (status !in REDIRECTS) return@withContext Response(uri, status, consume(connection, uri, status))
                if (hop == MAX_REDIRECTS) throw IOException("HTTP 跳转超过 $MAX_REDIRECTS 次")
                val location = connection.getHeaderField("Location")?.trim()?.takeIf(String::isNotEmpty)
                    ?: throw IOException("HTTP $status 缺少跳转地址")
                uri = URL(url, location).toURI()
            } catch (error: Exception) {
                coroutine.ensureActive()
                throw error
            } finally {
                cancel.dispose()
                connection.disconnect()
            }
        }
        error("HTTP 跳转未结束")
    }

    @OptIn(InternalCoroutinesApi::class)
    suspend fun request(
        uri: URI,
        headers: Map<String, String>,
        allowed: (URI) -> Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        method: String,
        body: String? = null,
        consume: suspend (HttpURLConnection, URI, Int) -> String?,
    ): Response<String> = withContext(Dispatchers.IO) {
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank() ||
            uri.userInfo != null || uri.toASCIIString().length > 4096 || !allowed(uri)) {
            throw IOException("请求目标不属于允许的站点")
        }
        val coroutine = currentCoroutineContext()
        val url = uri.toURL()
        checkHost(url)
        val connection = open(url)
        val cancel = coroutine.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause is CancellationException) connection.disconnect()
        }
        try {
            coroutine.ensureActive()
            val payload = body?.toByteArray(Charsets.UTF_8)
            connection.apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
                if (payload != null) {
                    doOutput = true
                    setFixedLengthStreamingMode(payload.size)
                }
            }
            if (payload != null) {
                connection.outputStream.use { it.write(payload) }
            }
            val status = connection.responseCode
            Response(uri, status, consume(connection, uri, status))
        } catch (error: Exception) {
            coroutine.ensureActive()
            throw error
        } finally {
            cancel.dispose()
            connection.disconnect()
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 120_000
        private const val MAX_REDIRECTS = 8
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

internal suspend fun InputStream.readDistillBytes(limit: Int): ByteArray {
    val coroutine = currentCoroutineContext()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        coroutine.ensureActive()
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        if (count > limit - output.size()) throw IOException("HTTP 响应超过大小上限")
        output.write(buffer, 0, count)
    }
}
