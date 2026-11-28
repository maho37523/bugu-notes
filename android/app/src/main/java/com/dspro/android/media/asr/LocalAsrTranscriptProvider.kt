package com.dspro.android.media.asr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun interface LocalMediaTranscriptProvider {
    suspend fun fetch(source: String?, transientCaptureId: String?, onProgress: (Float?) -> Unit): LocalTranscriptResult
}

internal class LocalAsrTranscriptProvider(
    private val models: AsrModelManager,
    private val engine: LocalAsrEngine,
    private val cache: LocalTranscriptCache,
    private val fingerprint: (String) -> String?,
) : LocalMediaTranscriptProvider {
    override suspend fun fetch(
        source: String?, transientCaptureId: String?, onProgress: (Float?) -> Unit,
    ): LocalTranscriptResult = withContext(Dispatchers.IO) {
        val key = source?.let(fingerprint)
        val cached = key?.let(cache::get)
            ?: if (source == null) transientCaptureId?.let(cache::getForCapture) else null
        if (cached != null) {
            if (key != null && transientCaptureId != null) cache.rememberCapture(key, transientCaptureId)
            return@withContext LocalTranscriptResult.Ready(cached)
        }
        try {
            models.withInstalledModel { modelDir ->
                if (source == null) return@withInstalledModel LocalTranscriptResult.Unavailable
                engine.transcribe(modelDir, source, onProgress).also { result ->
                    if (result is LocalTranscriptResult.Ready && key != null && fingerprint(source) == key) {
                        cache.put(key, result.text, transientCaptureId)
                    }
                }
            } ?: LocalTranscriptResult.ModelNotInstalled
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            LocalTranscriptResult.Unavailable
        } catch (_: LinkageError) {
            LocalTranscriptResult.Unavailable
        }
    }
}
