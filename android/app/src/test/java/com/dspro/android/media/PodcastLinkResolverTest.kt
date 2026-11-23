package com.dspro.android.media

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

class PodcastLinkResolverTest {
    @Test fun xiaoyuzhouUsesNextDataAndFallsBackToOgAudio() {
        val page = URI("https://www.xiaoyuzhoufm.com/episode/fixture")
        val next = """
            <script type='application/json' id="__NEXT_DATA__">
            {"props":{"pageProps":{"episode":{"title":"正片","enclosure":{"url":"https://cdn.example.org/full.mp3"}}}}}
            </script>
            <meta property='og:audio' content='https://cdn.example.org/fallback.mp3'>
        """.trimIndent()
        val direct = PodcastLinkResolver.parseXiaoyuzhou(next, page) as PodcastLink.Audio
        assertEquals("正片", direct.title)
        assertEquals("/full.mp3", direct.url.path)
        val og = PodcastLinkResolver.parseXiaoyuzhou(
            """<meta content="https://cdn.example.org/audio.m4a?a=1&amp;b=2" property="og:audio">""", page) as PodcastLink.Audio
        assertEquals("a=1&b=2", og.url.query)
        assertEquals(PodcastLink.NeedsPage, PodcastLinkResolver.parseXiaoyuzhou("<title>风控</title>", page))
    }

    @Test fun appleLookupMatchesExactRssEpisodeAndUnspecifiedEpisodeUsesLatest() = runBlocking {
        val rss = """
           <rss version="2.0"><channel>
            <item><title>最新一集</title><guid>new-guid</guid><pubDate>Wed, 18 Nov 2026 11:00:00 GMT</pubDate><enclosure url="https://media.example.org/latest.mp3"/></item>
            <item><title>目标单集</title><guid>episode-guid</guid><pubDate>Tue, 17 Nov 2026 11:00:00 GMT</pubDate><enclosure url="https://media.example.org/exact.mp3"/></item>
           </channel></rss>
        """.trimIndent()
        val resolver = PodcastLinkResolver(HttpRedirectClient(checkHost = {}, open = { url ->
            val body = when {
                url.host == "rss.example.org" -> rss
                "id=123" in url.query.orEmpty() -> """{"results":[{"feedUrl":"https://rss.example.org/example.xml"}]}"""
                "id=456" in url.query.orEmpty() -> """{"results":[{"trackId":456,"episodeGuid":"episode-guid","trackName":"目标单集"}]}"""
                else -> error(url.toString())
            }
            Response(url, body)
        }), readRss = ::parseFixtureXml)
        val page = "https://podcasts.apple.com/us/podcast/example/id123"
        val episode = resolver.resolve("$page?i=456") as PodcastLink.Audio
        assertEquals("目标单集", episode.title)
        assertEquals("/exact.mp3", episode.url.path)
        assertEquals("/latest.mp3", (resolver.resolve(page) as PodcastLink.Audio).url.path)
        assertNull(PodcastLinkResolver.selectAppleEpisode(parseFixtureXml(rss), "789", "{}"))
    }

    @Test fun directAudioMimeAndDrmAreGatedBeforeDownloading() = runBlocking {
        var network = 0
        val resolver = PodcastLinkResolver(HttpRedirectClient(checkHost = {}, open = {
            network++
            Response(it, "", content = "audio/flac")
        }))
        assertTrue(resolver.resolve("https://cdn.example.org/media.mp3?x=1") is PodcastLink.Audio)
        for (url in listOf("https://cdn.example.org/episode.xm", "https://cdn.example.org/episode.qmc",
            "https://cdn.example.org/preview.mp3", "https://cdn.example.org/episode.m4p")) {
            assertEquals(PodcastLink.Restricted, resolver.resolve(url))
        }
        assertEquals(0, network)
        assertTrue(resolver.resolve("https://cdn.example.org/no-extension") is PodcastLink.Audio)
        assertEquals(1, network)
        val paid = """<script id="__NEXT_DATA__">{"props":{"pageProps":{"episode":{"isPaid":true,"media":{"source":{"url":"https://cdn.example.org/opaque.mp3"}}}}}}</script>"""
        assertEquals(PodcastLink.Restricted, PodcastLinkResolver.parseXiaoyuzhou(paid, URI("https://www.xiaoyuzhoufm.com/episode/fixture")))
    }

    private fun parseFixtureXml(xml: String): List<RssEpisode> {
        val events = mutableListOf<PodcastXmlEvent>()
        val handler = object : DefaultHandler() {
            private var depth = 0
            private val text = StringBuilder()
            override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
                text.clear()
                events.add(PodcastXmlEvent(localName, ++depth, true, enclosure = attrs.getValue("url").orEmpty()))
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { text.append(ch, start, length) }
            override fun endElement(uri: String, localName: String, qName: String) {
                events.add(PodcastXmlEvent(localName, depth--, false, text.toString().trim()))
                text.clear()
            }
        }
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            .newSAXParser().parse(InputSource(StringReader(xml)), handler)
        return podcastEpisodes(events.asSequence())
    }

    private class Response(url: URL, private val body: String, private val content: String = "application/xml") : HttpURLConnection(url) {
        override fun getContentType() = content
        override fun getResponseCode() = 200
        override fun getInputStream() = body.byteInputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }
}
