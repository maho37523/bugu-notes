package com.dspro.android.media.asr

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder

internal sealed interface AudioDecodeResult {
    data object NoAudioTrack : AudioDecodeResult
    data class Decoded(val durationMs: Long) : AudioDecodeResult
}

internal fun interface AudioDecoder {
    suspend fun decode(source: String, onPcmChunk: suspend (FloatArray, Long, Long) -> Unit): AudioDecodeResult
}

internal class StreamingAudioDecoder(private val context: Context) : AudioDecoder {
    override suspend fun decode(source: String, onPcmChunk: suspend (FloatArray, Long, Long) -> Unit): AudioDecodeResult =
        withContext(Dispatchers.IO) {
            val extractor = MediaExtractor()
            try {
                val uri = Uri.parse(source)
                if (uri.scheme == "file") extractor.setDataSource(requireNotNull(uri.path))
                else extractor.setDataSource(context, uri, null)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return@withContext AudioDecodeResult.NoAudioTrack
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                val durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0) / 1000
                } else 0
                val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
                try {
                    codec.configure(format, null, null, 0)
                    codec.start()
                    try {
                        decodeTrack(extractor, codec, durationMs, onPcmChunk)
                    } finally {
                        runCatching { codec.stop() }
                    }
                } finally {
                    codec.release()
                }
            } finally {
                extractor.release()
            }
        }

    private suspend fun decodeTrack(
        extractor: MediaExtractor,
        codec: MediaCodec,
        totalDurationMs: Long,
        onPcmChunk: suspend (FloatArray, Long, Long) -> Unit,
    ): AudioDecodeResult.Decoded {
        val info = MediaCodec.BufferInfo()
        val pcm = FloatArray(8192)
        var resampler: LinearAudioResampler? = null
        var channels = 0
        var sampleRate = 0
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var emitted = 0L
        var inputEnded = false
        var outputEnded = false
        var lastOutput = SystemClock.elapsedRealtime()
        val context = currentCoroutineContext()

        suspend fun emit(samples: FloatArray) {
            if (samples.isEmpty()) return
            emitted += samples.size
            onPcmChunk(samples, emitted * 1000 / ASR_SAMPLE_RATE, totalDurationMs)
        }

        while (!outputEnded) {
            context.ensureActive()
            check(SystemClock.elapsedRealtime() - lastOutput < 15_000) { "音轨解码无响应" }
            if (!inputEnded) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val input = checkNotNull(codec.getInputBuffer(index))
                    val size = extractor.readSampleData(input, 0)
                    inputEnded = size < 0
                    codec.queueInputBuffer(index, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                        if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!inputEnded) extractor.advance()
                }
            }

            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val actual = codec.outputFormat
                val actualChannels = actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val actualRate = actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                check(actualChannels in 1..pcm.size && actualRate >= 1000) { "不支持的音轨采样格式" }
                encoding = if (actual.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    actual.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else AudioFormat.ENCODING_PCM_16BIT
                check(encoding == AudioFormat.ENCODING_PCM_16BIT || encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                    "不支持的音轨 PCM 格式"
                }
                if (sampleRate != actualRate || channels != actualChannels) {
                    resampler?.let { emit(it.finish()) }
                    sampleRate = actualRate
                    channels = actualChannels
                    resampler = LinearAudioResampler(sampleRate, channels)
                }
                lastOutput = SystemClock.elapsedRealtime()
            } else if (index >= 0) {
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val converter = checkNotNull(resampler) { "未取得音轨输出格式" }
                        val buffer = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.nativeOrder())
                        buffer.limit(info.offset + info.size)
                        buffer.position(info.offset)
                        val sampleBytes = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                        val frameBytes = sampleBytes * channels
                        check(info.size % frameBytes == 0) { "PCM 帧不完整" }
                        while (buffer.hasRemaining()) {
                            context.ensureActive()
                            val frames = minOf(buffer.remaining() / frameBytes, pcm.size / channels)
                            val samples = frames * channels
                            for (i in 0 until samples) {
                                pcm[i] = if (sampleBytes == 4) buffer.float else buffer.short / 32768f
                            }
                            emit(converter.process(pcm, samples))
                        }
                    }
                    outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                } finally {
                    codec.releaseOutputBuffer(index, false)
                }
                lastOutput = SystemClock.elapsedRealtime()
            }
        }
        resampler?.let { emit(it.finish()) }
        return AudioDecodeResult.Decoded(maxOf(totalDurationMs, emitted * 1000 / ASR_SAMPLE_RATE))
    }
}
