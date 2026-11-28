package com.dspro.android.network

import com.dspro.android.media.HttpRedirectClient
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

internal object LinkMetaExtractor {
    private const val MAX_HTML_BYTES = 48 * 1024
    private val titlePattern = Regex("""<title\b[^>]*>(.*?)</title\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val metaPattern = Regex("""<meta\b(?:"[^"]*"|'[^']*'|[^'"<>]++)*+>""", RegexOption.IGNORE_CASE)
    private val attributePattern = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
    private val charsetPattern = Regex("""charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)
    private val entities = mapOf("amp" to "&", "quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">", "nbsp" to " ")
    private val entityPattern = Regex("""&(#x[0-9a-f]+|#[0-9]+|[a-z]+);""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")

    fun firstUrl(text: String): String? = com.dspro.android.distill.GeneratedNoteText.firstUrl(text)

    suspend fun extract(
        url: String,
        checkHost: (URL) -> Unit = ::requirePublicHost,
        openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): String = withContext(Dispatchers.IO) {
        var host = ""
        try {
            val start = URI(url)
            host = start.host
            val headers = mapOf("User-Agent" to MOBILE_UA, "Accept" to "text/html,application/xhtml+xml",
                "Accept-Language" to "zh-CN,zh;q=0.9", "Accept-Encoding" to "gzip")
            val result = HttpRedirectClient(checkHost, openConnection).get(start, headers, {
                host = it.host
                true
            }) { connection, _, code ->
                val contentType = connection.contentType.orEmpty()
                val mime = contentType.substringBefore(';').trim().lowercase()
                if (code !in 200..299 || mime !in setOf("text/html", "application/xhtml+xml")) null
                else {
                    val (title, description) = parse(readHtml(connection, contentType))
                    listOf(title.ifBlank { host }, description).filter(String::isNotBlank).joinToString("\n")
                }
            }
            result.body ?: host
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            coroutineContext.ensureActive()
            host
        }
    }

    internal fun requirePublicHost(url: URL) {
        require(url.port == -1 || url.port in setOf(80, 443))
        val addresses = InetAddress.getAllByName(url.host)
        require(addresses.isNotEmpty() && addresses.none {
            it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isSiteLocalAddress ||
                it.isMulticastAddress || (it.address.size == 16 && it.address[0].toInt() and 0xfe == 0xfc)
        })
    }

    private suspend fun readHtml(connection: HttpURLConnection, contentType: String): String {
        val bytes = ByteArray(MAX_HTML_BYTES)
        val charset = charsetPattern.find(contentType)?.groupValues?.get(1)?.let {
            runCatching { charset(it) }.getOrNull()
        } ?: Charsets.UTF_8
        return connection.inputStream.use { input ->
            val stream = if (connection.contentEncoding.orEmpty().contains("gzip", ignoreCase = true))
                GZIPInputStream(input) else input
            stream.use {
                var size = 0
                while (size < bytes.size) {
                    coroutineContext.ensureActive()
                    val read = it.read(bytes, size, bytes.size - size)
                    if (read < 0) break
                    size += read
                }
                String(bytes, 0, size, charset)
            }
        }
    }

    internal fun parse(html: String): Pair<String, String> {
        val meta = mutableMapOf<String, String>()
        for (match in metaPattern.findAll(html)) {
            val attrs = attributePattern.findAll(match.value).associate { attr ->
                attr.groupValues[1].lowercase() to attr.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
            }
            val key = (attrs["property"] ?: attrs["name"])?.trim()?.lowercase()
            if (key in setOf("og:title", "og:description", "description") && key != null && key !in meta) {
                val value = clean(attrs["content"].orEmpty(), if (key == "og:title") 160 else 400)
                if (value.isNotBlank()) meta[key] = value
            }
        }
        val title = meta["og:title"] ?: clean(titlePattern.find(html)?.groupValues?.get(1).orEmpty(), 160)
        return title to (meta["og:description"] ?: meta["description"].orEmpty())
    }

    private fun clean(value: String, limit: Int): String = decodeEntities(value).replace(whitespace, " ").trim().take(limit)

    internal fun decodeEntities(value: String): String = entityPattern.replace(value) { match ->
        val entity = match.groupValues[1].lowercase()
        val codePoint = when {
            entity.startsWith("#x") -> entity.drop(2).toIntOrNull(16)
            entity.startsWith("#") -> entity.drop(1).toIntOrNull()
            else -> null
        }
        entities[entity] ?: codePoint?.takeIf {
            Character.isValidCodePoint(it) && it !in 0xD800..0xDFFF
        }?.let { String(Character.toChars(it)) } ?: match.value
    }
}
