package com.dspro.android.media.asr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

internal sealed interface LocalTranscriptResult {
    data class Ready(val text: String) : LocalTranscriptResult
    data class Error(val message: String) : LocalTranscriptResult
    data object ModelNotInstalled : LocalTranscriptResult
    data object NoAudioTrack : LocalTranscriptResult
    data object Empty : LocalTranscriptResult
    data object Unavailable : LocalTranscriptResult
}

internal class LocalAsrEngine(private val backend: NativeAsrBackend, private val decoder: AudioDecoder) {
    suspend fun transcribe(
        modelDir: File, source: String, onProgress: (Float?) -> Unit,
    ): LocalTranscriptResult = withContext(Dispatchers.IO) {
        sessionLock.withLock {
            val context = currentCoroutineContext()
            val segments = mutableListOf<TranscriptSegment>()
            val chunker = TimestampedVadChunker(backend, segments::add)
            var initialized = false
            try {
                onProgress(null)
                val decoded = decoder.decode(source) { samples, elapsedMs, totalMs ->
                    context.ensureActive()
                    if (!initialized) {
                        backend.initialize(modelDir, (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4))
                        initialized = true
                    }
                    chunker.accept(samples)
                    onProgress(if (totalMs > 0) (elapsedMs.toDouble() / totalMs).toFloat().coerceIn(0f, 1f) else null)
                }
                when (decoded) {
                    AudioDecodeResult.NoAudioTrack -> LocalTranscriptResult.NoAudioTrack
                    is AudioDecodeResult.Decoded -> {
                        chunker.finish()
                        onProgress(1f)
                        if (segments.isEmpty()) LocalTranscriptResult.Empty
                        else LocalTranscriptResult.Ready(SenseVoiceTextCleaner.format(segments, decoded.durationMs))
                    }
                }
            } finally {
                backend.release()
            }
        }
    }

    fun releaseWhenIdle() {
        if (!sessionLock.tryLock()) return
        try {
            backend.release()
        } finally {
            sessionLock.unlock()
        }
    }

    companion object {
        private val sessionLock = Mutex()
    }
}
