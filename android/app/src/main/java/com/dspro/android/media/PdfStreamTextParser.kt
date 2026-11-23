package com.dspro.android.media

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Pure-JVM PDF text extraction for chat attachments (no Android / third-party PDF libs). */
data class PdfTextExtraction(
    val text: String,
    val readable: Boolean,
    val degraded: Boolean,
    val reason: String? = null,
)

internal object PdfStreamTextParser {
    const val MAX_SOURCE_BYTES = 25 * 1024 * 1024
    const val MAX_INFLATE_OUTPUT_BYTES = 4 * 1024 * 1024
    const val MAX_PAGE_SCAN = 64
    private const val PDF_MAGIC = "%PDF"

    fun extract(bytes: ByteArray, maxChars: Int = 12_000): PdfTextExtraction {
        if (bytes.size > MAX_SOURCE_BYTES) {
            return PdfTextExtraction("", readable = false, degraded = true, reason = "file_too_large")
        }
        if (!bytes.startsWithPdf()) {
            return PdfTextExtraction("", readable = false, degraded = true, reason = "not_pdf")
        }
        val streams = collectDecodedStreams(bytes)
        val fromStreams = extractFromDecodedStreams(streams, maxChars)
        if (fromStreams.isNotBlank()) {
            val readable = readability(fromStreams)
            return if (readable >= 0.35) {
                PdfTextExtraction(fromStreams.take(maxChars), readable = true, degraded = false)
            } else {
                PdfTextExtraction(
                    fromStreams.take(maxChars),
                    readable = false,
                    degraded = true,
                    reason = "low_readability",
                )
            }
        }
        val raw = extractLiteralText(bytes, maxChars)
        val readable = readability(raw)
        return when {
            raw.isBlank() -> PdfTextExtraction("", readable = false, degraded = true, reason = "no_text")
            readable < 0.35 -> PdfTextExtraction(raw.take(maxChars), readable = false, degraded = true, reason = "low_readability")
            else -> PdfTextExtraction(raw.take(maxChars), readable = true, degraded = false)
        }
    }

    private fun ByteArray.startsWithPdf(): Boolean {
        val head = decodeIso(this, 0, minOf(size, 1024))
        return head.contains(PDF_MAGIC)
    }

    private fun collectDecodedStreams(bytes: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var searchFrom = 0
        while (searchFrom < bytes.size) {
            val streamIdx = indexOf(bytes, "stream".toByteArray(), searchFrom)
            if (streamIdx < 0) break
            var dataStart = streamIdx + "stream".length
            while (dataStart < bytes.size && bytes[dataStart].toInt().let { it == '\r'.code || it == '\n'.code || it == ' '.code }) {
                dataStart++
            }
            if (dataStart >= bytes.size) break
            val endIdx = indexOf(bytes, "endstream".toByteArray(), dataStart)
            if (endIdx < 0) break
            var dataEnd = endIdx
            while (dataEnd > dataStart && bytes[dataEnd - 1].toInt().let { it == '\r'.code || it == '\n'.code || it == ' '.code }) {
                dataEnd--
            }
            val headerStart = (streamIdx - 512).coerceAtLeast(0)
            val header = decodeIso(bytes, headerStart, streamIdx - headerStart)
            val raw = bytes.copyOfRange(dataStart, dataEnd)
            val decoded = if (header.contains("/FlateDecode")) {
                inflateSafe(raw) ?: raw
            } else {
                raw
            }
            if (decoded.isNotEmpty()) result.add(decoded)
            searchFrom = endIdx + "endstream".length
            if (result.size >= MAX_PAGE_SCAN * 4) break
        }
        return result
    }

    private fun extractFromDecodedStreams(streams: List<ByteArray>, maxChars: Int): String {
        val out = StringBuilder()
        for (chunk in streams) {
            out.append(extractContentOps(decodeIso(chunk)))
            if (out.length >= maxChars) break
        }
        return normalizeWhitespace(out.toString().take(maxChars))
    }

    private fun extractLiteralText(bytes: ByteArray, maxChars: Int): String {
        val text = decodeIso(bytes)
        val btPattern = Regex("""BT\s([\s\S]*?)ET""", RegexOption.MULTILINE)
        val out = StringBuilder()
        for (match in btPattern.findAll(text)) {
            out.append(extractContentOps(match.groupValues[1]))
            if (out.length >= maxChars) break
        }
        return normalizeWhitespace(out.toString().take(maxChars))
    }

    internal fun extractContentOps(content: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < content.length) {
            when {
                content.startsWith("Tj", i) -> {
                    val literal = precedingPdfString(content, i)
                    if (literal != null) out.append(unescapePdfString(literal))
                    i += 2
                }
                content.startsWith("TJ", i) -> {
                    val array = precedingPdfArray(content, i)
                    if (array != null) {
                        for (part in array) {
                            if (part.startsWith('(') || part.startsWith('<')) out.append(unescapePdfString(part))
                        }
                    }
                    i += 2
                }
                content.startsWith("'", i) -> {
                    val literal = precedingPdfString(content, i)
                    if (literal != null) out.append(unescapePdfString(literal))
                    out.append('\n')
                    i += 1
                }
                content.startsWith("\"", i) -> {
                    val literal = precedingPdfString(content, i)
                    if (literal != null) out.append(unescapePdfString(literal))
                    out.append('\n')
                    i += 1
                }
                (content[i] == '(' || content[i] == '<') && isStandaloneStringOp(content, i) -> {
                    val end = pdfStringEnd(content, i) ?: break
                    out.append(unescapePdfString(content.substring(i, end)))
                    i = end
                }
                else -> i++
            }
        }
        return out.toString()
    }

    private fun isStandaloneStringOp(content: String, at: Int): Boolean {
        var j = at - 1
        while (j >= 0 && content[j].isWhitespace()) j--
        return j < 0 || content[j] !in "0123456789.-"
    }

    private fun precedingPdfString(content: String, opAt: Int): String? {
        var j = opAt - 1
        while (j >= 0 && content[j].isWhitespace()) j--
        if (j < 0) return null
        val end = j + 1
        if (content[j] == ')') {
            var depth = 0
            while (j >= 0) {
                when (content[j]) {
                    ')' -> depth++
                    '(' -> {
                        depth--
                        if (depth == 0) return content.substring(j, end)
                    }
                }
                j--
            }
            return null
        }
        if (content[j] == '>') {
            val start = content.lastIndexOf('<', j)
            return if (start >= 0) content.substring(start, end) else null
        }
        return null
    }

    private fun precedingPdfArray(content: String, opAt: Int): List<String>? {
        var j = opAt - 1
        while (j >= 0 && content[j].isWhitespace()) j--
        if (j < 0 || content[j] != ']') return null
        var depth = 0
        while (j >= 0) {
            when (content[j]) {
                ']' -> depth++
                '[' -> {
                    depth--
                    if (depth == 0) return splitPdfArray(content.substring(j, opAt).trim())
                }
            }
            j--
        }
        return null
    }

    private fun splitPdfArray(source: String): List<String> {
        val inner = source.trim().removePrefix("[").removeSuffix("]").trim()
        if (inner.isEmpty()) return emptyList()
        val parts = mutableListOf<String>()
        var i = 0
        while (i < inner.length) {
            while (i < inner.length && inner[i].isWhitespace()) i++
            if (i >= inner.length) break
            if (inner[i] == '(') {
                val end = pdfStringEnd(inner, i) ?: break
                parts.add(inner.substring(i, end))
                i = end
            } else if (inner[i] == '<') {
                val end = inner.indexOf('>', i)
                if (end < 0) break
                parts.add(inner.substring(i, end + 1))
                i = end + 1
            } else {
                val space = inner.indexOfAny(charArrayOf(' ', '\t', '\r', '\n'), i)
                val end = if (space < 0) inner.length else space
                parts.add(inner.substring(i, end))
                i = end
            }
        }
        return parts
    }

    private fun pdfStringEnd(content: String, start: Int): Int? {
        return if (content[start] == '(') {
            var i = start + 1
            var depth = 1
            while (i < content.length) {
                when (content[i]) {
                    '\\' -> i += 2
                    '(' -> {
                        depth++
                        i++
                    }
                    ')' -> {
                        depth--
                        i++
                        if (depth == 0) return i
                    }
                    else -> i++
                }
            }
            null
        } else if (content[start] == '<' && content.getOrNull(start + 1) != '<') {
            val close = content.indexOf('>', start + 1)
            if (close < 0) null else close + 1
        } else {
            null
        }
    }

    internal fun unescapePdfString(literal: String): String {
        return when {
            literal.startsWith('<') && !literal.startsWith("<<") -> decodeHexString(literal)
            literal.startsWith('(') -> decodeParenString(literal.drop(1).dropLast(1))
            else -> literal
        }
    }

    private fun decodeParenString(source: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < source.length) {
            if (source[i] == '\\' && i + 1 < source.length) {
                when (source[i + 1]) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000c')
                    '(', ')', '\\' -> out.append(source[i + 1])
                    in '0'..'7' -> {
                        val oct = source.substring(i + 1, minOf(i + 4, source.length)).takeWhile { it in '0'..'7' }
                        out.append(oct.toIntOrNull(8)?.toChar() ?: source[i + 1])
                        i += oct.length
                    }
                    else -> out.append(source[i + 1])
                }
                i += 2
            } else {
                out.append(source[i])
                i++
            }
        }
        return out.toString()
    }

    private fun decodeHexString(literal: String): String {
        val hex = literal.trim().removePrefix("<").removeSuffix(">").replace("\\s".toRegex(), "")
        if (hex.length < 2) return ""
        val out = StringBuilder()
        var i = 0
        while (i < hex.length) {
            val pair = hex.substring(i, minOf(i + 2, hex.length)).padEnd(2, '0')
            out.append(pair.toInt(16).toChar())
            i += 2
        }
        return out.toString()
    }

    internal fun readability(text: String): Double {
        if (text.isBlank()) return 0.0
        var good = 0
        var total = 0
        text.forEach { ch ->
            if (ch.isWhitespace()) return@forEach
            total++
            if (ch in '\u4e00'..'\u9fff' || ch in ' '..'\u007e') good++
        }
        return if (total == 0) 0.0 else good.toDouble() / total
    }

    private fun normalizeWhitespace(text: String): String =
        text.replace("\u0000", "").replace(Regex("""[ \t\x0B\f\r]+"""), " ").replace(Regex("""\n{3,}"""), "\n\n").trim()

    private fun inflateSafe(compressed: ByteArray): ByteArray? {
        if (compressed.isEmpty()) return ByteArray(0)
        val inflater = Inflater(true)
        return try {
            inflater.setInput(compressed)
            val buffer = ByteArray(8192)
            val output = ByteArrayOutputStream(minOf(compressed.size * 4, 65536))
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0 && inflater.needsInput()) break
                if (output.size() + count > MAX_INFLATE_OUTPUT_BYTES) return null
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } catch (_: DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty() || from >= haystack.size) return -1
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun decodeIso(bytes: ByteArray): String =
        String(bytes, Charsets.ISO_8859_1)

    private fun decodeIso(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length.coerceAtLeast(0).coerceAtMost(bytes.size - offset), Charsets.ISO_8859_1)
}