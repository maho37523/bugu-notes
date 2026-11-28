package com.dspro.android.media.asr

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

internal class SherpaOnnxAsrBackend : NativeAsrBackend {
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null

    override fun initialize(modelDir: File, threads: Int) {
        check(recognizer == null && vad == null)
        vad = Vad(assetManager = null, config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelDir.resolve("silero_vad.onnx").absolutePath,
                windowSize = SILERO_WINDOW,
            ),
            sampleRate = ASR_SAMPLE_RATE,
            numThreads = threads,
        ))
        recognizer = OfflineRecognizer(assetManager = null, config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = ASR_SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = modelDir.resolve("model.int8.onnx").absolutePath,
                    language = "auto",
                    useInverseTextNormalization = true,
                ),
                tokens = modelDir.resolve("tokens.txt").absolutePath,
                numThreads = threads,
            ),
        ))
    }

    override fun detectSpeechSegments(window16k: FloatArray): Float = checkNotNull(vad).compute(window16k)

    override fun transcribeChunk(samples16k: FloatArray): String {
        val active = checkNotNull(recognizer)
        val stream = active.createStream()
        return try {
            stream.acceptWaveform(samples16k, ASR_SAMPLE_RATE)
            active.decode(stream)
            active.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    override fun release() {
        val activeRecognizer = recognizer
        val activeVad = vad
        recognizer = null
        vad = null
        try {
            activeRecognizer?.release()
        } finally {
            activeVad?.release()
        }
    }
}
