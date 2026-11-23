package com.dspro.android.media.asr

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val SILERO_WINDOW = 512
internal const val MAX_SPEECH_SAMPLES = 25 * ASR_SAMPLE_RATE

internal class TimestampedVadChunker(
    private val backend: NativeAsrBackend,
    private val onSegment: (TranscriptSegment) -> Unit,
) {
    private val window = FloatArray(SILERO_WINDOW)
    private var windowFill = 0
    private val speech = FloatArray(MAX_SPEECH_SAMPLES)
    private var speechSize = 0
    private var lastSpeechEnd = 0
    private var sampleOffset = 0L
    private var startSample = 0L
    private var started = false
    private var continuing = false

    suspend fun accept(samples: FloatArray) {
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(samples.size - offset, SILERO_WINDOW - windowFill)
            samples.copyInto(window, windowFill, offset, offset + count)
            windowFill += count
            offset += count
            if (windowFill == SILERO_WINDOW) {
                processWindow(windowFill)
                windowFill = 0
            }
        }
    }

    suspend fun finish() {
        if (windowFill > 0) {
            window.fill(0f, windowFill)
            processWindow(windowFill)
            windowFill = 0
        }
        emit(lastSpeechEnd)
    }

    private suspend fun processWindow(count: Int) {
        currentCoroutineContext().ensureActive()
        val isSpeech = backend.detectSpeechSegments(window) >= if (started) 0.35f else 0.5f
        if (isSpeech && !started) {
            started = true
            startSample = sampleOffset
        }
        if (started) {
            val first = minOf(count, speech.size - speechSize)
            window.copyInto(speech, speechSize, 0, first)
            speechSize += first
            if (isSpeech) lastSpeechEnd = speechSize
            if (speechSize == speech.size) {
                // Force a bounded chunk even when Silero never observes a pause.
                emit(lastSpeechEnd)
                continuing = isSpeech
                started = isSpeech
                startSample = sampleOffset + first
                if (started && count > first) {
                    window.copyInto(speech, 0, first, count)
                    speechSize = count - first
                    lastSpeechEnd = speechSize
                }
            } else if (speechSize - lastSpeechEnd >= SILENCE_SAMPLES) {
                emit(lastSpeechEnd)
            }
        }
        sampleOffset += count
    }

    private suspend fun emit(count: Int) {
        if (count >= MIN_SPEECH_SAMPLES || continuing && count > 0) {
            val context = currentCoroutineContext()
            context.ensureActive()
            val text = SenseVoiceTextCleaner.clean(backend.transcribeChunk(speech.copyOf(count)))
            context.ensureActive()
            if (text.isNotEmpty()) {
                onSegment(TranscriptSegment(startSample * 1000 / ASR_SAMPLE_RATE,
                    (startSample + count) * 1000 / ASR_SAMPLE_RATE, text))
            }
        }
        speechSize = 0
        lastSpeechEnd = 0
        started = false
        continuing = false
    }

    companion object {
        private const val MIN_SPEECH_SAMPLES = ASR_SAMPLE_RATE / 5
        private const val SILENCE_SAMPLES = ASR_SAMPLE_RATE * 2 / 5
    }
}
