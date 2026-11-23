package com.dspro.android.domain.media

data class SlicedMediaPayload(
    val subtitleWalls: List<String>,
    val panoramas: List<String>,
    val durationSec: Int,
    val coverFramePath: String? = null,
)

data class MediaSource(val url: String, val headers: Map<String, String> = emptyMap())
