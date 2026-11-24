package com.dspro.android.network

import com.dspro.android.distill.GeneratedNoteText

internal enum class ShortVideoPlatform { DOUYIN, XIAOHONGSHU, OTHER }

internal object ShortVideoLinkParser {
    private val target = Regex(
        """https?://(?:v\.douyin\.com/\S+|(?:www\.)?(?:douyin|iesdouyin|xiaohongshu)\.com/\S+|xhslink\.(?:com|cn)/\S+)""",
        RegexOption.IGNORE_CASE,
    )
    private val shareTokens = Regex(
        """(?m)^[\s\d]*(?:复制|打开|长按)[^\n]*$|(?m)^[\s\d]*(?:复制|打开|长按)[^\n]{0,24}(?:抖音|小红书|抖[音頻]|红书)[^\n]*$""",
        RegexOption.IGNORE_CASE,
    )
    private val hashtagBlob = Regex("""(?:#[^\s#]{1,48}\s*){4,}""")
    private val residualUrl = Regex(
        """(?i)https?://(?:v\.douyin\.com|xhslink\.(?:com|cn)|(?:www\.)?(?:douyin|iesdouyin|xiaohongshu)\.com)[^\s\u3000]+""",
    )
    private val inlineShareNoise = Regex("""^[\d.\s]*(?:复制|打开|长按).*?(?:https?://\S+\s*)?""", RegexOption.IGNORE_CASE)
    private val trailingShareWords = Regex("""(?:复制|打开|长按|此链接|口令|查看)""", RegexOption.IGNORE_CASE)

    private val douyinHost = Regex("""(?i)(?:^|\.)?(?:v\.douyin|douyin|iesdouyin)\.com(?:/|$)""")
    private val xhsHost = Regex("""(?i)(?:^|\.)?(?:xhslink\.(?:com|cn)|xiaohongshu\.com)(?:/|$)""")

    fun extractTargetUrl(text: String): String? = target.find(text)?.value
        ?.trimEnd('.', ',', ')', '）', ']', '}', '！', '!')

    fun extractAllUrls(text: String): List<String> = target.findAll(text).mapNotNull {
        it.value.trimEnd('.', ',', ')', '）', ']', '}', '！', '!')
    }.distinct().toList()

    fun platformOf(url: String): ShortVideoPlatform = webUri(url)?.host.orEmpty().let { host ->
        when {
            douyinHost.containsMatchIn(host) -> ShortVideoPlatform.DOUYIN
            xhsHost.containsMatchIn(host) -> ShortVideoPlatform.XIAOHONGSHU
            else -> ShortVideoPlatform.OTHER
        }
    }

    fun platformOfText(text: String): ShortVideoPlatform = extractTargetUrl(text)?.let(::platformOf) ?: ShortVideoPlatform.OTHER

    fun stripShareNoise(text: String): String = text.lineSequence()
        .filterNot { shareTokens.matches(it) || residualUrl.matches(it.trim()) }
        .joinToString("\n")
        .replace(hashtagBlob, "")
        .let(GeneratedNoteText::omitUrls)
        .trim()

    fun distillContextText(text: String): String = stripShareNoise(text).lineSequence()
        .map { trailingShareWords.replace(inlineShareNoise.replace(it, ""), "").trim() }
        .filter { line ->
            line.isNotBlank() && !StreamUrlClassifier.isSeoPlaceholder(line) && extractTargetUrl(line) == null
        }
        .joinToString("\n")
        .take(4_000)
}