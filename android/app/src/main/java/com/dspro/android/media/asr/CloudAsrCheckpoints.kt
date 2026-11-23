package com.dspro.android.media.asr

import com.dspro.android.ai.contentDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal class CloudAsrCheckpoints(root: File, config: CloudAsrConfig, key: String, strategy: String) {
    private val directory = root.resolve(contentDigest("cloud-asr-v2:$strategy:${config.endpoint()}:${config.model}:$key"))

    init {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        root.listFiles().orEmpty().filter { it != directory && it.lastModified() < cutoff }.forEach(File::deleteRecursively)
    }

    fun read(index: Int, digest: String): List<TranscriptSegment>? = runCatching {
        val file = directory.resolve("$index.json")
        if (!file.isFile || file.length() !in 1..8_388_608L) return null
        val json = JSONObject(file.readText())
        if (json.getString("wav") != digest) return null
        val segments = json.getJSONArray("segments")
        directory.setLastModified(System.currentTimeMillis())
        List(segments.length()) { position ->
            val segment = segments.getJSONObject(position)
            val start = (segment.opt("start") as? Number)?.toLong() ?: return null
            val end = (segment.opt("end") as? Number)?.toLong() ?: return null
            TranscriptSegment(start, end, segment.getString("text"), segment.opt("speaker") as? String)
        }
    }.getOrNull()

    fun write(index: Int, digest: String, segments: List<TranscriptSegment>) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return
        val staged = directory.resolve("$index.part")
        try {
            val rows = JSONArray()
            segments.forEach { segment ->
                rows.put(JSONObject().put("start", segment.startMs).put("end", segment.endMs)
                    .put("text", segment.text).put("speaker", segment.speaker))
            }
            staged.writeText(JSONObject().put("wav", digest).put("segments", rows).toString())
            staged.renameTo(directory.resolve("$index.json"))
            directory.setLastModified(System.currentTimeMillis())
        } catch (_: java.io.IOException) {
            // A disk failure can prevent resuming this chunk, but its live transcript is still usable.
        } finally {
            staged.delete()
        }
    }

    fun clear() {
        directory.deleteRecursively()
    }

    companion object {
        suspend fun digest(file: File, offsetMs: Long): String {
            val context = currentCoroutineContext()
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(offsetMs.toString().toByteArray())
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
