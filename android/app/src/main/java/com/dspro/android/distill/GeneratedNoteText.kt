package com.dspro.android.distill

internal object GeneratedNoteText {
    private val urlPattern = Regex("""https?://[^\s\u3000\u4e00-\u9fa5<>"'【】《》，。！？、；]+""", RegexOption.IGNORE_CASE)
    fun firstUrl(text: String): String? = urlPattern.find(text)?.value
        ?.trimEnd('.', ',', ')', '）', ']', '}', '!', '?', ';', ':', '：', '”', '’')

    private val url = Regex("""(?i)https?://[^\s\u3000\u4e00-\u9fa5<>"'）】》。，！？、；\])]+""")
    private val linkedUrl = Regex("""\[([^\[\]]*)\]\(\s*<?https?://[^)]+\)""", RegexOption.IGNORE_CASE)
    private val technicalLine = Regex(
        """^(?:[\s>#*\-•\[【（(]*)?(?:提取来源|提纯来源|原始链接|原文链接|来源|URL|技术状态|技术说明|提纯状态|处理状态|抽帧状态|抓流状态|字幕识别状态|降级原因)(?:[\s*\]】）)]*)(?:[:：].*|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val technicalBadge = Regex(
        """[\[【（(][^\]\n】）)]{0,48}(?:提取来源|提纯来源|来源(?:平台)?\s*[:：]|硬字幕\s*ROI|软字幕直取|双轨视觉|纯画面复述|WebView|降级|(?:L1|L2|L3)\b|📹|🎧)[^\]\n】）)]{0,48}[\]】）)]""",
        RegexOption.IGNORE_CASE,
    )
    private val trailingStatus = Regex(
        """(?:[（(]?\s*(?:提取来源|提纯来源|原始链接|原文链接|技术状态|技术说明|提纯状态|处理状态|抽帧状态|抓流状态|字幕识别状态|降级原因)\s*[:：].*|\s*(?:画面提纯|音画提纯|字幕提取|无字幕降级|已降级为纯画面|仅画面复述))[）)]?\s*$""",
    )
    private val diagnostic = Regex(
        """^(?:[\s>#*\-•]*)(?:L[123](?:\b|(?=[\u4e00-\u9fa5]))|WebView\b|(?:由于|因为)?(?:未检测到|未获取到|未找到|无|没有|未能读取)(?:可读)?(?:软字幕|硬字幕|字幕|音轨)|(?:抓流|抽帧|切片|流解析)(?:成功|失败|异常)|(?:已)?降级(?:为|至)?).*""",
        RegexOption.IGNORE_CASE,
    )
    private val segmentHeading = Regex(
        """^(?:[\s>#*\-•\[【]*)(?:(?:第?\s*[0-9一二三四五六七八九十]+\s*段)|(?:分段(?:\s*[0-9一二三四五六七八九十]+|总结|提炼)))[\s*\]】]*(?:[:：.、—-]\s*|$)"""
    )
    private val sourceBadge = Regex("""[\[【（(]\s*(?:B站|Bilibili|YouTube|小红书|抖音|本地视频)\s*[\]】）)]""", RegexOption.IGNORE_CASE)
    private val badge = Regex("""(?:📹|🎧)\uFE0F?""")
    private val emptyMarkup = Regex("""(?:<>|\[\s*\]|【\s*】|\(\s*\)|（\s*）|\*\*\s*\*\*)""")

    fun omitUrls(value: String) = value.replace(linkedUrl, "$1").replace(url, "")

    private val internalEnvelope = Regex(
        """(?is)<(harness_call|reference|软字幕|转写稿|字幕提炼|说话人名单)\b[^>]*>.*?(?:</\1\s*>|$)""",
    )
    private val internalTag = Regex("""(?i)</?(?:harness_call|reference|软字幕|转写稿|字幕提炼|说话人名单)[^>\n]*>?""")
    private val emptySourceLine = Regex("""^[\s>#+*\-•:：|｜]*$""")

    private val modelTag = Regex("""<\|[^<>]*?\|>""")
    private val mechanicalSpeaker = Regex(
        """(?i)[\[【]\s*(?:speaker[ _-]*(?:\d+|[a-z])|(?:片段\d+·)?说话人\s*\d+)\s*[\]】]""",
    )
    private val timestamp = Regex("""\[\d{1,}:(?:\d{2}:)?\d{2}(?:[.,]\d{1,3})?]""")
    private val localUri = Regex("""(?i)(?:file|content)://[^\s<>"'，。！？]+""")
    private val privatePath = Regex("""(?i)(?:/data/(?:user|data)/|/storage/(?:emulated|self)/|/sdcard/)[^\s<>"'，。！？]+""")
    private val processingLine = Regex(
        """^[\s>#*\-•]*(?:本地转写|音频转写|离线转写|ASR|转写状态|转写进度)(?:中|已完成|完成|失败|[:：]).*""",
        RegexOption.IGNORE_CASE,
    )

    fun cleanGeneratedBody(value: String): String = value
        .replace(modelTag, "").replace(mechanicalSpeaker, "").replace(localUri, "").replace(privatePath, "")
        .replace(internalEnvelope, "").replace(internalTag, "").replace(timestamp, "").lineSequence()
        .filterNot { technicalLine.matches(it) || diagnostic.matches(it) || processingLine.matches(it) }
        .map { line ->
            val cleaned = omitUrls(line).replace(segmentHeading, "").replace(technicalBadge, "").replace(sourceBadge, "")
                .replace(badge, "").replace(trailingStatus, "")
            if (cleaned != line && emptySourceLine.matches(cleaned)) "" else cleaned
        }
        .joinToString("\n").trim()

    fun cleanDraft(value: String): String = cleanGeneratedBody(value).replace(timestamp, "").lineSequence()
        .map { it.replace(technicalBadge, "").replace(sourceBadge, "").replace(badge, "").trim() }
        .filterNot { technicalLine.matches(it) || diagnostic.matches(it) }
        .map { line ->
            omitUrls(line).replace(segmentHeading, "").substringBefore("提取来源").replace(trailingStatus, "")
                .replace(emptyMarkup, "").trim().trimEnd(' ', ':', '：', '|', '｜', '—', '-', '>', '·')
                .trimStart(':', '：', '|', '｜', '·').trim()
        }
        .filter { it.any(Char::isLetterOrDigit) }.joinToString("\n")
}
