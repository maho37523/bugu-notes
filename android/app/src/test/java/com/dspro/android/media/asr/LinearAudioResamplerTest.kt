package com.dspro.android.media.asr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LinearAudioResamplerTest {
    @Test fun stereo44kAnd48kPreserveFrameCountFrequencyAndAmplitude() {
        for (rate in listOf(48_000, 44_100)) {
            val output = resample(rate, tone(rate))
            assertTrue(abs(output.size - 16_000) <= 1)
            val crossings = (1 until output.size).count { output[it - 1] <= 0f && output[it] > 0f }
            assertTrue("rate=$rate, crossings=$crossings", abs(crossings - 440) <= 1)
            assertEquals(0.6f, output.max(), 0.004f)
        }
    }

    @Test fun unevenBlocksMatchWholeInputExactlyIncludingUpsamplingAndTail() {
        for (rate in listOf(8_000, 22_050, 44_100, 48_000)) {
            val input = tone(rate).dropLast(26).toFloatArray()
            val whole = resample(rate, input)
            val stream = LinearAudioResampler(rate, 2)
            val sizes = listOf(1, 247, 31, 4093, 5, 197)
            val output = mutableListOf<Float>()
            var offset = 0
            var index = 0
            while (offset < input.size) {
                val end = minOf(input.size, offset + 2 * sizes[index++ % sizes.size])
                output.addAll(stream.process(input.copyOfRange(offset, end)).toList())
                offset = end
            }
            output.addAll(stream.finish().toList())
            assertArrayEquals("rate=$rate", whole, output.toFloatArray(), 0f)
        }
    }

    @Test fun downmixesAllChannels() {
        val stream = LinearAudioResampler(16_000, 3)
        assertArrayEquals(floatArrayOf(0f, 0.5f),
            stream.process(floatArrayOf(-1f, 1f, 0f, 0.5f, 1f, 0f)), 0f)
    }

    private fun resample(rate: Int, input: FloatArray): FloatArray {
        val stream = LinearAudioResampler(rate, 2)
        return stream.process(input) + stream.finish()
    }

    private fun tone(rate: Int) = FloatArray(rate * 2) {
        val value = sin(2 * PI * 440 * (it / 2) / rate).toFloat()
        if (it % 2 == 0) value else value * 0.2f
    }
}
