package com.dspro.android.media

import android.media.MediaDataSource
import com.dspro.android.network.LinkMetaExtractor
import com.dspro.android.network.webUri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

internal class RemoteRangeMediaDataSource(
    url: String,
    private val headers: Map<String, String>,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : MediaDataSource() {
    private val uri: URI = requireNotNull(webUri(url))
    private val sizeResolved = AtomicLong(Long.MIN_VALUE)
    private val networkBytes = AtomicLong(0)

    fun bytesRead(): Long = networkBytes.get()

    override fun getSize(): Long {
        ensureSize()
        return sizeResolved.get()
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || size <= 0 || offset < 0 || offset + size > buffer.size) return 0
        val conn = openConnection(position, size)
        try {
            val code = conn.responseCode
            if (code !in ACCEPTED) throw IOException("HTTP $code")
            conn.inputStream.use { input ->
                var read = 0
                while (read < size) {
                    val count = input.read(buffer, offset + read, size - read)
                    if (count < 0) break
                    read += count
                }
                if (read > 0) networkBytes.addAndGet(read.toLong())
                return if (read == 0) -1 else read
            }
        } finally {
            conn.disconnect()
        }
    }

    override fun close() = Unit

    private fun ensureSize() {
        if (sizeResolved.get() != Long.MIN_VALUE) return
        val conn = openConnection(0, 0)
        try {
            when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_PARTIAL, HttpURLConnection.HTTP_OK -> {
                    val total = parseTotalBytes(conn)
                    sizeResolved.set(total ?: conn.contentLengthLong.takeIf { it > 0 } ?: -1L)
                }
                else -> throw IOException("HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(position: Long, length: Int): HttpURLConnection {
        LinkMetaExtractor.requirePublicHost(uri.toURL())
        val conn = open(uri.toURL())
        conn.instanceFollowRedirects = true
        conn.connectTimeout = HttpRedirectClient.CONNECT_TIMEOUT_MS
        conn.readTimeout = HttpRedirectClient.READ_TIMEOUT_MS
        conn.requestMethod = "GET"
        headers.forEach { conn.setRequestProperty(it.key, it.value) }
        conn.setRequestProperty("Accept-Encoding", "identity")
        if (length > 0) {
            conn.setRequestProperty("Range", "bytes=$position-${position + length - 1}")
        } else {
            conn.setRequestProperty("Range", "bytes=0-0")
        }
        conn.connect()
        return conn
    }

    private fun parseTotalBytes(conn: HttpURLConnection): Long? {
        val range = conn.getHeaderField("Content-Range").orEmpty()
        val slash = range.substringAfterLast('/').trim()
        if (slash == "*") return null
        return slash.toLongOrNull()?.takeIf { it > 0 }
    }

    private companion object {
        val ACCEPTED = setOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)
    }
}