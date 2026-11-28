package com.dspro.android.testing

import android.app.Instrumentation
import android.graphics.BitmapFactory
import android.net.Uri
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.domain.media.SlicedMediaPayload
import com.dspro.android.media.AndroidNativeMediaSlicer
import com.dspro.android.media.HttpRedirectClient
import com.dspro.android.media.SpeakerAnchorFrameExtractor
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

internal object MediaSlicerChecks {
    fun run(test: Instrumentation): String = runBlocking {
        val context = test.targetContext
        val fixture = File(context.filesDir, "v080-fixtures/video.mp4")
        check(fixture.isFile && fixture.length() < AndroidNativeMediaSlicer.MAX_CACHE_BYTES)
        val large = File.createTempFile("local-media-fixture-", ".mp4", context.cacheDir)
        val localResult = try {
            fixture.copyTo(large, overwrite = true)
            placeMetadataBeyondRemoteLimit(large)
            val local = AndroidNativeMediaSlicer(context, HttpRedirectClient(checkHost = { error("本地 URI 不应联网") }))
                .sliceLocalUri(context, Uri.fromFile(large)).getOrThrow()
            checkJpegs(local)
        } finally {
            large.delete()
        }
        val anchors = SpeakerAnchorFrameExtractor(context).extract(Uri.fromFile(fixture).toString(), hourlyStamps = false)
        try {
            check(anchors.size == 2)
            val bitmap = checkNotNull(BitmapFactory.decodeFile(anchors.first().absolutePath))
            try {
                check(bitmap.width == 1280 && bitmap.height == 720)
                val whiteStamp = (20..112).sumOf { x ->
                    (16..50).count { y -> bitmap.getPixel(x, y) and 0x00ffffff > 0x00e8e8e8 }
                }
                check(whiteStamp > 30) { "Expected a readable white timestamp in the first frame" }
            } finally {
                bitmap.recycle()
            }
        } finally {
            anchors.forEach { it.delete() }
        }
        val url = "https://media.example.invalid/fixture.mp4"
        val headers = mapOf("Cookie" to "fixture=value", "Referer" to "https://media.example.invalid/", "User-Agent" to "fixture-UA")
        lateinit var remote: FixtureConnection
        val slicer = AndroidNativeMediaSlicer(context, HttpRedirectClient({}, { address ->
            FixtureConnection(address, fixture.inputStream().buffered()).also { remote = it }
        }))
        val cached = slicer.slice(MediaSource(url, headers)).getOrThrow()
        val remoteResult = checkJpegs(cached)
        check(localResult == remoteResult)
        check(remote.bytesRead == AndroidNativeMediaSlicer.MAX_CACHE_BYTES)
        check(remote.closed && remote.disconnected)
        check(headers.all { remote.getRequestProperty(it.key) == it.value })
        check(!remote.instanceFollowRedirects)
        val playHeaders = mapOf("Referer" to "https://www.bilibili.com/", "User-Agent" to "fixture-Desktop")
        val cdn = "https://fixture.bilivideo.com/file.mp4"
        val redirected = "https://backup.bilivideo.com/file.mp4"
        val bilibili = AndroidNativeMediaSlicer(context, HttpRedirectClient({}, { address ->
            if (address.toString() == cdn) object : HttpURLConnection(address) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = 302
                override fun getHeaderField(name: String): String? = if (name == "Location") redirected else null
            } else {
                check(address.toString() == redirected)
                FixtureConnection(address, fixture.inputStream(), pad = false).also { remote = it }
            }
        }))
        check(checkJpegs(bilibili.slice(MediaSource(cdn, playHeaders)).getOrThrow()) == localResult)
        check(remote.closed && remote.disconnected && remote.getRequestProperty("Cookie") == null)
        check(playHeaders.all { remote.getRequestProperty(it.key) == it.value })
        lateinit var invalid: FixtureConnection
        val broken = AndroidNativeMediaSlicer(context, HttpRedirectClient({}, { address ->
            FixtureConnection(address, "not a video".byteInputStream(), pad = false).also { invalid = it }
        }))
        check(broken.slice(MediaSource(url)).isFailure && invalid.closed && invalid.disconnected)
        check(context.cacheDir.listFiles().orEmpty().none {
            it.name.startsWith("distill-video-") || it.name.startsWith("distill-visual-") || it.name.startsWith("distill-cover-") || it.extension == "m4a"
        })
        "$localResult; remote prefix capped at ${AndroidNativeMediaSlicer.MAX_CACHE_BYTES} bytes; local URI with metadata past remote limit, timestamped 1280×720 speaker anchors, CDN redirects and cache cleanup verified"
    }

    private fun placeMetadataBeyondRemoteLimit(file: File) = RandomAccessFile(file, "rw").use { mp4 ->
        val originalEnd = mp4.length()
        var offset = 0L
        while (offset + 8 <= originalEnd) {
            mp4.seek(offset)
            val size = mp4.readInt()
            check(size >= 8 && offset + size <= originalEnd)
            if (mp4.readInt() == 0x6D6F6F76) { // moov, without changing media sample offsets
                mp4.seek(offset)
                val metadata = ByteArray(size).also(mp4::readFully)
                mp4.seek(offset + 4)
                mp4.writeBytes("free")
                mp4.seek(originalEnd)
                val padding = AndroidNativeMediaSlicer.MAX_CACHE_BYTES
                mp4.writeInt(padding)
                mp4.writeBytes("free")
                mp4.seek(originalEnd + padding)
                mp4.write(metadata)
                return@use
            }
            offset += size
        }
        error("Synthetic MP4 is missing its moov atom")
    }

    private fun checkJpegs(result: SlicedMediaPayload): String {
        val output = (result.subtitleWalls + result.panoramas).map(::File)
        val cover = File(requireNotNull(result.coverFramePath))
        try {
            check(cover !in output)
            val coverBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(cover.path, coverBounds)
            check(coverBounds.outWidth in 1..720 && coverBounds.outHeight > 0)
            check(coverBounds.outMimeType == "image/jpeg")
            check(result.durationSec > 0)
            check(result.subtitleWalls.size in 1..2 && result.panoramas.size in 1..2)
            for (image in output) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(image.path, bounds)
                check(bounds.outWidth == 1536 && bounds.outHeight > 0 && bounds.outMimeType == "image/jpeg")
            }
            return "dual-track JPEGs: ${result.subtitleWalls.size} subtitle walls, ${result.panoramas.size} panoramas"
        } finally {
            output.forEach { it.delete() }
            cover.delete()
        }
    }

    // Simulates an origin that ignores Range and keeps writing bytes after a fast-start MP4.
    private class FixtureConnection(url: URL, private val prefix: InputStream, private val pad: Boolean = true) : HttpURLConnection(url) {
        var bytesRead = 0
        var closed = false
        var disconnected = false
        override fun getResponseCode() = HTTP_OK
        override fun getContentType() = "video/mp4"
        override fun getInputStream() = object : InputStream() {
            override fun read(): Int = error("expected buffered reads")

            override fun read(bytes: ByteArray, start: Int, size: Int): Int {
                val count = prefix.read(bytes, start, size)
                if (count > 0) {
                    bytesRead += count
                    return count
                }
                if (!pad) return -1
                val padded = minOf(size, AndroidNativeMediaSlicer.MAX_CACHE_BYTES + 1 - bytesRead)
                if (padded == 0) return -1
                bytes.fill(0, start, start + padded)
                bytesRead += padded
                return padded
            }

            override fun close() {
                prefix.close()
                closed = true
            }
        }

        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() { disconnected = true }
    }
}
