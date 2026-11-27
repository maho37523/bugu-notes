package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.SocialPlatform

internal object TranscriptMediaCandidates {
    private val lowBandwidthHint = Regex("""(?i)(lowbr|low_bit|ld[_-]?|540|576|480|360|32[04])""")
    private val midBandwidthHint = Regex("""(?i)(720|68[04]|58[04])""")
    private val highBandwidthHint = Regex("""(?i)(1080|1920|2160|uhd|4k|download_addr)""")

    fun rankVideoSources(platform: SocialPlatform?, sources: List<MediaSource>): List<MediaSource> {
        if (platform !in setOf(SocialPlatform.DOUYIN, SocialPlatform.XHS) || sources.size <= 1) return sources
        return sources.withIndex().sortedWith(compareBy<IndexedValue<MediaSource>> { (_, source) ->
            bandwidthRank(source.url)
        }.thenBy { it.index }).map { it.value }
    }

    private fun bandwidthRank(url: String): Int = when {
        lowBandwidthHint.containsMatchIn(url) -> 0
        midBandwidthHint.containsMatchIn(url) -> 1
        highBandwidthHint.containsMatchIn(url) -> 3
        else -> 2
    }
}