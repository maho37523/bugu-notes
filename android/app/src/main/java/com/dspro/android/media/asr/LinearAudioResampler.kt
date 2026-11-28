package com.dspro.android.media.asr

internal const val ASR_SAMPLE_RATE = 16_000

/** Phase uses an exact integer numerator in units of 1/16000 of an input frame. */
internal class LinearAudioResampler(private val inputRate: Int, private val channels: Int) {
    init {
        require(inputRate > 0 && channels > 0)
    }

    private var inputFrames = 0L
    private var nextOutput = 0L
    private var previous = 0f

    fun process(interleaved: FloatArray, sampleCount: Int = interleaved.size): FloatArray {
        require(sampleCount in 0..interleaved.size && sampleCount % channels == 0)
        val frames = sampleCount / channels
        if (frames == 0) return FloatArray(0)
        val last = (inputFrames + frames - 1) * ASR_SAMPLE_RATE
        val count = if (last >= nextOutput) ((last - nextOutput) / inputRate + 1).toInt() else 0
        val output = FloatArray(count)
        var out = 0
        for (offset in 0 until sampleCount step channels) {
            var sum = 0.0
            for (channel in 0 until channels) {
                val sample = interleaved[offset + channel]
                sum += if (sample.isFinite()) sample.coerceIn(-1f, 1f) else 0f
            }
            val current = (sum / channels).toFloat()
            val position = inputFrames * ASR_SAMPLE_RATE
            while (nextOutput <= position) {
                val fraction = 1f - (position - nextOutput).toFloat() / ASR_SAMPLE_RATE
                output[out++] = previous + (current - previous) * fraction
                nextOutput += inputRate
            }
            previous = current
            inputFrames++
        }
        return output
    }

    fun finish(): FloatArray {
        val end = inputFrames * ASR_SAMPLE_RATE
        val count = if (nextOutput < end) ((end - nextOutput - 1) / inputRate + 1).toInt() else 0
        nextOutput += count.toLong() * inputRate
        return FloatArray(count) { previous }
    }
}
