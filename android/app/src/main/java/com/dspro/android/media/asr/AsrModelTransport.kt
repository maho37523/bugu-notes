package com.dspro.android.media.asr

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

internal data class AsrHttpResponse(val status: Int, val length: Long? = null, val range: String? = null)

internal interface AsrModelTransport {
    suspend fun <T> get(source: String, offset: Long, consume: suspend (AsrHttpResponse, InputStream) -> T): T
}

internal class UrlConnectionAsrModelTransport(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : AsrModelTransport {
    override suspend fun <T> get(
        source: String, offset: Long, consume: suspend (AsrHttpResponse, InputStream) -> T,
    ): T {
        var url = URL(source)
        repeat(8) {
            currentCoroutineContext().ensureActive()
            if (url.protocol != "https") throw IOException("模型下载要求 HTTPS")
            val connection = open(url)
            val redirect = coroutineScope {
                val parent = currentCoroutineContext()
                val cancellation = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!parent.isActive) connection.disconnect()
                    }
                }
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 12_000
                    connection.readTimeout = 12_000
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                    val status = connection.responseCode
                    if (status in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location") ?: throw IOException("模型下载重定向缺少地址")
                        Redirect(URL(url, location))
                    } else {
                        val content = if (status == 200 || status == 206) connection.inputStream
                            else ByteArray(0).inputStream()
                        val response = AsrHttpResponse(status, connection.contentLengthLong.takeIf { it >= 0 },
                            connection.getHeaderField("Content-Range"))
                        Complete(content.use { consume(response, it) })
                    }
                } finally {
                    cancellation.cancel()
                    connection.disconnect()
                }
            }
            when (redirect) {
                is Redirect -> url = redirect.url
                is Complete -> return redirect.result
            }
        }
        throw IOException("模型下载重定向次数过多")
    }

    private sealed interface Exchange<out T>
    private data class Redirect(val url: URL) : Exchange<Nothing>
    private data class Complete<T>(val result: T) : Exchange<T>
}
