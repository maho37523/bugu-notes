package com.dspro.android.media.asr

import java.io.File

internal interface NativeAsrBackend {
    fun initialize(modelDir: File, threads: Int)

    /** Returns the speech probability for one consecutive Silero window. */
    fun detectSpeechSegments(window16k: FloatArray): Float

    fun transcribeChunk(samples16k: FloatArray): String
    fun release()
}
