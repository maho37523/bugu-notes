package com.dspro.android.media.asr

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object WavHeaderWriter {
    const val SIZE = 44

    fun header(samples: Long): ByteArray {
        require(samples in 0..(0xffff_ffffL - 36) / 2)
        val data = (samples * 2).toInt()
        return ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(data + 36)
            .put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(ASR_SAMPLE_RATE).putInt(ASR_SAMPLE_RATE * 2)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(data).array()
    }

    fun silenceProbe(): ByteArray = header(ASR_SAMPLE_RATE / 2L).copyOf(SIZE + ASR_SAMPLE_RATE)
}
