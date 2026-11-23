package com.dspro.android.media.asr

import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.media.DistillTrace

internal class UnifiedTranscriptRouter(
    private val local: LocalMediaTranscriptProvider,
    private val cache: LocalTranscriptCache? = null,
    private val fingerprint: (String) -> String? = { null },
    private val loadConfig: () -> CloudAsrConfig = { CloudAsrConfig() },
    private val cloud: suspend (CloudAsrConfig, String, String?, (CloudAsrProgress) -> Unit) -> LocalTranscriptResult =
        { _, _, _, _ -> LocalTranscriptResult.Unavailable },
    private val clearCloudCheckpoints: suspend (CloudAsrConfig, String) -> Unit = { _, _ -> },
) {
    fun usesCloud() = loadConfig().useCloud

    fun cachedRemote(address: String, captureId: String): String? = cache?.getForCapture(cacheReference(address, captureId))

    fun cachedMedia(fingerprint: String, address: String, captureId: String): String? = cache?.get(fingerprint)?.also {
        cache.rememberCapture(fingerprint, cacheReference(address, captureId))
    }

    suspend fun transcribe(
        source: String?, captureId: String? = null, remoteAddress: String? = null, remoteKey: String? = null,
        progress: (DistillProgress) -> Unit,
    ): LocalTranscriptResult {
        val config = loadConfig()
        DistillTrace.i("asr_route", mapOf("useCloud" to config.useCloud, "hasSource" to (source != null)))
        val key = remoteKey ?: source?.let(fingerprint)
        val reference = if (remoteAddress != null && captureId != null) cacheReference(remoteAddress, captureId) else captureId
        (key?.let { cache?.get(it) } ?: reference?.let { cache?.getForCapture(it) }?.takeIf { source == null })
            ?.let { cached ->
                if (key != null && reference != null) cache?.rememberCapture(key, reference)
                return LocalTranscriptResult.Ready(cached)
            }
        // A capture reference stays stable when a refreshed media URL has a different signature.
        // Each reused chunk is verified against the actual decoded WAV.
        val resumeKey = reference ?: key
        var fallback = false
        var cloudFailure: LocalTranscriptResult? = null
        var localResult: LocalTranscriptResult? = null
        if (config.useCloud && source != null) {
            progress(DistillProgress(DistillStage.TRANSCRIBING_CLOUD))
            val result = cloud(config, source, resumeKey) { update ->
                progress(
                    DistillProgress(
                        stage = DistillStage.TRANSCRIBING_CLOUD,
                        processedMs = update.processedMs,
                        totalMs = update.totalMs,
                        parallelism = update.parallelism,
                        estimatedTotal = update.estimatedTotal,
                        completedChunks = update.completedChunks,
                        totalChunks = update.totalChunks,
                        cloudPhase = update.phase,
                        cloudDetail = update.detail,
                    ),
                )
            }
            when (result) {
                is LocalTranscriptResult.Error, LocalTranscriptResult.Unavailable -> {
                    if (!config.fallback) return result
                    cloudFailure = result
                    fallback = true
                    progress(
                        DistillProgress(
                            stage = DistillStage.TRANSCRIBING_LOCAL,
                            fallback = true,
                            cloudDetail = "云端转写失败，已切换本地转写…",
                        ),
                    )
                }
                else -> localResult = result
            }
        }
        val result = localResult ?: local.fetch(source, reference.takeIf { remoteAddress == null }) { fraction ->
            progress(
                DistillProgress(
                    stage = DistillStage.TRANSCRIBING_LOCAL,
                    localPercent = fraction?.let { (it * 100).toInt() },
                    fallback = fallback,
                ),
            )
        }
        if (result is LocalTranscriptResult.Ready && key != null && (remoteKey != null || source?.let(fingerprint) == key)) {
            if (cache?.put(key, result.text, reference) == true && config.useCloud && resumeKey != null) {
                clearCloudCheckpoints(config, resumeKey)
            }
        }
        return if (cloudFailure != null && result in listOf(LocalTranscriptResult.ModelNotInstalled, LocalTranscriptResult.Unavailable)) {
            val reason = (cloudFailure as? LocalTranscriptResult.Error)?.message ?: "云端转写暂不可用"
            LocalTranscriptResult.Error("$reason。离线模型不可用")
        } else result
    }

    private fun cacheReference(address: String, id: String) = "${TranscriptFingerprint.remote(address)}:$id"
}
