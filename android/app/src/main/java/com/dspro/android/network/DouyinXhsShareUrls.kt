package com.dspro.android.network

internal object DouyinXhsShareUrls {
    fun extractTargetUrl(text: String): String? = ShortVideoLinkParser.extractTargetUrl(text)
    fun stripShareNoise(text: String): String = ShortVideoLinkParser.stripShareNoise(text)
    fun distillContextText(text: String): String = ShortVideoLinkParser.distillContextText(text)
}