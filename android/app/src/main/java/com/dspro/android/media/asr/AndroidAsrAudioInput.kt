package com.dspro.android.media.asr

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

internal class AndroidAsrAudioInput(private val context: Context) {
    fun describe(source: String): AsrAudioInput? = runCatching {
        val uri = Uri.parse(source)
        val resolver = context.contentResolver
        val file = uri.path?.takeIf { uri.scheme == "file" }?.let(::File)
        val name = if (file != null) file.name else {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }.orEmpty()
        }
        val extension = name.substringAfterLast('.', "").lowercase().takeIf { it in setOf("wav", "mp3", "m4a") }
            ?: detectExtension(uri, file)
            ?: return null
        val bytes = file?.length() ?: resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: return null
        if (bytes !in 1..12_000_000L) return null
        val duration = MediaMetadataRetriever().let { reader ->
            try {
                if (file == null) reader.setDataSource(context, uri) else reader.setDataSource(file.absolutePath)
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            } finally {
                reader.release()
            }
        }
        AsrAudioInput(extension, bytes, duration, open = {
            file?.inputStream() ?: checkNotNull(resolver.openInputStream(uri)) { "无法打开原始音频" }
        })
    }.getOrNull()

    private fun detectExtension(uri: Uri, file: File?): String? {
        val input = file?.inputStream() ?: context.contentResolver.openInputStream(uri) ?: return null
        val header = ByteArray(12)
        val count = input.buffered().use { stream ->
            var filled = 0
            while (filled < header.size) {
                val read = stream.read(header, filled, header.size - filled)
                if (read < 0) break
                filled += read
            }
            filled
        }
        return when {
            count >= 12 && String(header, 0, 4) == "RIFF" && String(header, 8, 4) == "WAVE" -> "wav"
            count >= 3 && String(header, 0, 3) == "ID3" -> "mp3"
            count >= 2 && header[0] == 0xff.toByte() && (header[1].toInt() and 0xe6) in setOf(0xe2, 0xe4, 0xe6) -> "mp3"
            else -> null
        }
    }
}

internal fun isEncryptedAudio(file: File): Boolean {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        if (extractor.drmInitData != null) return true
        val audio = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return false
        extractor.selectTrack(audio)
        val flags = extractor.sampleFlags
        flags >= 0 && flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0
    } catch (_: Exception) {
        false
    } finally {
        extractor.release()
    }
}
