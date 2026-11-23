package com.dspro.android.media.asr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TimestampedVadChunkerTest {
    @Test fun pausesProducePreciseSampleBasedBoundaries() = runBlocking {
        val backend = FixtureBackend()
        val segments = mutableListOf<TranscriptSegment>()
        val chunker = TimestampedVadChunker(backend, segments::add)
        val pcm = FloatArray(60 * SILERO_WINDOW) { sample ->
            if (sample / SILERO_WINDOW in 4..13 || sample / SILERO_WINDOW in 31..45) 0.5f else 0f
        }
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(offset + 713, pcm.size)
            chunker.accept(pcm.copyOfRange(offset, end))
            offset = end
        }
        chunker.finish()
        assertEquals(listOf(TranscriptSegment(128, 448, "测试语音。"), TranscriptSegment(992, 1472, "测试语音。")), segments)
        assertEquals(listOf(10 * SILERO_WINDOW, 15 * SILERO_WINDOW), backend.chunks)
    }

    @Test fun continuous65SecondsAreSplitAt25SecondsWithoutDroppingSamples() = runBlocking {
        val backend = FixtureBackend()
        val segments = mutableListOf<TranscriptSegment>()
        val chunker = TimestampedVadChunker(backend, segments::add)
        repeat(65) { chunker.accept(FloatArray(ASR_SAMPLE_RATE) { 0.5f }) }
        chunker.finish()
        assertEquals(listOf(25, 25, 15).map { it * ASR_SAMPLE_RATE }, backend.chunks)
        assertEquals(listOf(0L to 25_000L, 25_000L to 50_000L, 50_000L to 65_000L),
            segments.map { it.startMs to it.endMs })
    }

    @Test fun silenceDoesNotCallRecognition() = runBlocking {
        val backend = FixtureBackend()
        val segments = mutableListOf<TranscriptSegment>()
        val chunker = TimestampedVadChunker(backend, segments::add)
        repeat(4) { chunker.accept(FloatArray(ASR_SAMPLE_RATE)) }
        chunker.finish()
        assertTrue(segments.isEmpty() && backend.chunks.isEmpty())
    }

    @Test fun cancellationWaitsForAndReleasesTheOnlySession() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val backend = FixtureBackend()
        val engine = LocalAsrEngine(backend, AudioDecoder { _, consume ->
            consume(FloatArray(SILERO_WINDOW), 32, 100)
            entered.complete(Unit)
            awaitCancellation()
        })
        val job = launch { engine.transcribe(File("."), "fixture") {} }
        entered.await()
        engine.releaseWhenIdle()
        assertEquals(0, backend.releases)
        job.cancelAndJoin()
        assertEquals(1, backend.releases)
        assertTrue(backend.threads in 2..4)
    }
}

internal class FixtureBackend(private val text: String = "测试语音。") : NativeAsrBackend {
    var threads = 0
    var releases = 0
    val chunks = mutableListOf<Int>()
    override fun initialize(modelDir: File, threads: Int) { this.threads = threads }
    override fun detectSpeechSegments(window16k: FloatArray): Float = if (window16k[0] > 0.2f) 0.9f else 0f
    override fun transcribeChunk(samples16k: FloatArray): String {
        chunks += samples16k.size
        return "<|zh|><|Speech|>$text"
    }
    override fun release() { releases++ }
}
