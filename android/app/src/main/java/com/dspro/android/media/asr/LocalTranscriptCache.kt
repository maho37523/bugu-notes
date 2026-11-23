package com.dspro.android.media.asr

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale

internal class LocalTranscriptCache(private val directory: File) {
    @Synchronized
    fun get(fingerprint: String): String? {
        val file = entry(fingerprint)
        if (!file.isFile || file.length() !in 1..MAX_BYTES) return null
        return try {
            JSONObject(file.readText()).getString("transcript").takeIf(String::isNotBlank)?.also {
                file.setLastModified(System.currentTimeMillis())
            }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            file.delete()
            null
        }
    }

    @Synchronized
    fun put(fingerprint: String, transcript: String, captureId: String? = null): Boolean {
        if (transcript.isBlank() || transcript.length > MAX_BYTES) return false
        val json = JSONObject().put("transcript", transcript).toString().toByteArray()
        if (json.size > MAX_BYTES || !directory.isDirectory && !directory.mkdirs()) return false
        val saved = write(entry(fingerprint), json) &&
            (captureId == null || write(reference(captureId), fingerprint.toByteArray()))
        prune()
        return saved
    }

    @Synchronized
    fun rememberCapture(fingerprint: String, captureId: String) {
        if (entry(fingerprint).isFile) write(reference(captureId), fingerprint.toByteArray())
        prune()
    }

    @Synchronized
    fun getForCapture(captureId: String): String? {
        val reference = reference(captureId)
        if (reference.length() != 64L) return null
        return try {
            val fingerprint = reference.readText().takeIf(KEY::matches) ?: return null
            get(fingerprint)?.also { reference.setLastModified(System.currentTimeMillis()) }
        } catch (_: IOException) {
            null
        }
    }

    private fun entry(fingerprint: String): File {
        require(KEY.matches(fingerprint))
        return directory.resolve("$fingerprint.json")
    }

    private fun reference(captureId: String) = directory.resolve("${sha256(captureId)}.ref")

    private fun write(target: File, data: ByteArray): Boolean {
        val staged = directory.resolve("${target.name}.part")
        return try {
            staged.writeBytes(data)
            staged.renameTo(target)
        } catch (_: IOException) {
            false
        } finally {
            staged.delete()
        }
    }

    private fun prune() {
        val all = directory.listFiles().orEmpty()
        var size = 0L
        all.filter { it.extension == "json" }.sortedByDescending { it.lastModified() }.forEachIndexed { index, file ->
            size += file.length()
            if (index >= MAX_ENTRIES || size > MAX_BYTES) file.delete()
        }
        all.filter { it.extension == "ref" }.sortedByDescending { it.lastModified() }.drop(MAX_ENTRIES)
            .forEach { it.delete() }
    }

    companion object {
        private val KEY = Regex("[0-9a-f]{64}")
        private const val MAX_ENTRIES = 50
        private const val MAX_BYTES = 50_000_000L
    }
}

internal object TranscriptFingerprint {
    private const val HASH_BYTES = 64 * 1024

    fun local(file: File): String = RandomAccessFile(file, "r").use {
        local(it.channel, 0, it.length(), file.lastModified())
    }

    fun local(channel: FileChannel, offset: Long, size: Long, lastModified: Long): String {
        require(offset >= 0 && size > 0)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("asr-v1:file:$size:$lastModified:".toByteArray())
        val count = minOf(size, HASH_BYTES.toLong()).toInt()
        val buffer = ByteBuffer.allocate(count)
        fun hash(position: Long) {
            buffer.clear()
            var cursor = position
            while (buffer.hasRemaining()) {
                val read = channel.read(buffer, cursor)
                if (read <= 0) throw IOException("媒体文件读取不完整")
                cursor += read
            }
            digest.update(buffer.array())
        }
        hash(offset)
        hash(offset + size - count)
        return digest.digest().hex()
    }

    fun remote(url: String): String {
        val uri = URI(url).normalize()
        val scheme = requireNotNull(uri.scheme).lowercase(Locale.ROOT)
        require(scheme == "http" || scheme == "https")
        val host = requireNotNull(uri.host).lowercase(Locale.ROOT)
        val port = uri.port.takeUnless { it < 0 || scheme == "https" && it == 443 || scheme == "http" && it == 80 }
        val path = uri.rawPath.ifEmpty { "/" }
        return sha256("asr-v1:url:$scheme://$host${port?.let { ":$it" }.orEmpty()}$path${uri.rawQuery?.let { "?$it" }.orEmpty()}")
    }
}

private fun sha256(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).hex()
