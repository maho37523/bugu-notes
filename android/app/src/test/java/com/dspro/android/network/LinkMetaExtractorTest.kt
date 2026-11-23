package com.dspro.android.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

class LinkMetaExtractorTest {
    @Test fun extractsFirstUrlFromMixedShareText() {
        assertEquals("https://b23.tv/UBhsMkN",
            LinkMetaExtractor.firstUrl("【绝美现场】 https://b23.tv/UBhsMkN 必看"))
        assertEquals("https://b23.tv/UBhsMkN",
            LinkMetaExtractor.firstUrl("（https://b23.tv/UBhsMkN）必看 https://example.org/next"))
    }

    @Test fun prefersOpenGraphAndDecodesEntities() {
        val html = """
            <TITLE>回退标题</TITLE>
            <meta name=description content="回退简介">
            <meta content='&quot;现场&quot; &amp; 演出' PROPERTY="og:title">
            <meta property='og:description' content="&lt;限定&gt; &#39;回顾&#39;">
        """.trimIndent()
        assertEquals("\"现场\" & 演出" to "<限定> '回顾'", LinkMetaExtractor.parse(html))
        assertEquals("常规 & 网页" to "简介",
            LinkMetaExtractor.parse("<title>常规 &amp; 网页</title><meta content='简介' name=description>"))
    }

    @Test fun followsLocalRedirectsAndReadsLateTitleFromGzip() = runBlocking {
        val html = "<head><!--${" ".repeat(40 * 1024)}--><title>最终标题</title></head>"
        val gzip = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(html.toByteArray()) }
        }.toByteArray()
        ServerSocket(0, 3, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val worker = Executors.newSingleThreadExecutor()
            try {
                val requests = worker.submit<List<String>> {
                    listOf(
                        "302 Found\r\nLocation: /step" to ByteArray(0),
                        "308 Permanent Redirect\r\nLocation: /page" to ByteArray(0),
                        "200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Encoding: gzip" to gzip,
                    ).map { (headers, body) ->
                        server.accept().use { socket ->
                            socket.soTimeout = 3000
                            val input = socket.getInputStream().bufferedReader()
                            val request = input.readLine()
                            val headersReceived = generateSequence { input.readLine()?.takeIf(String::isNotEmpty) }.toList()
                            assertTrue(headersReceived.any { it.equals("Accept-Encoding: gzip", ignoreCase = true) })
                            assertTrue(headersReceived.any { it.equals("Accept-Language: zh-CN,zh;q=0.9", ignoreCase = true) })
                            assertTrue(headersReceived.any { it.startsWith("User-Agent: Mozilla/5.0 (Linux; Android 14)", ignoreCase = true) })
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 $headers\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                write(body)
                                flush()
                            }
                            request.split(' ')[1]
                        }
                    }
                }
                val result = LinkMetaExtractor.extract("http://127.0.0.1:${server.localPort}/short", checkHost = {
                    assertEquals("127.0.0.1", it.host)
                    assertEquals(server.localPort, it.port)
                })
                assertEquals(listOf("/short", "/step", "/page"), requests.get(5, TimeUnit.SECONDS))
                assertEquals("最终标题", result)
            } finally {
                worker.shutdownNow()
            }
        }
    }

    @Test fun checksEveryCrossProtocolHopAndStopsAfterEightRedirects() = runBlocking {
        val checked = mutableListOf<URL>()
        val opened = mutableListOf<URL>()
        val result = LinkMetaExtractor.extract("http://short.example/item", checkHost = { checked.add(it) }) { url ->
            opened.add(url)
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = 302
                override fun getHeaderField(name: String): String? = if (name == "Location") {
                    if (url.protocol == "http") "https://long.example/page" else "/page/${opened.size}"
                } else null
            }
        }
        assertEquals(opened, checked)
        assertEquals(9, opened.size)
        assertEquals("https://long.example/page", opened[1].toString())
        assertEquals("long.example", result)
    }
}
