package com.dspro.android.media

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfStreamTextParserTest {
    @Test fun extractsPlainStreamText() {
        val pdf = minimalPdf(
            """BT /F1 12 Tf 50 700 Td (Hello PDF) Tj ET""",
            flate = false,
        )
        val result = PdfStreamTextParser.extract(pdf)
        assertTrue(result.text.contains("Hello PDF"))
        assertTrue(result.readable)
        assertFalse(result.degraded)
    }

    @Test fun extractsFlateCompressedStreamText() {
        val body = """BT (Flate World) Tj ( more) Tj ET"""
        val pdf = minimalPdf(body, flate = true)
        val result = PdfStreamTextParser.extract(pdf)
        assertTrue(result.text.contains("Flate World"))
        assertTrue(result.text.contains("more"))
    }

    @Test fun rejectsNonPdfSafely() {
        val result = PdfStreamTextParser.extract("not a pdf".toByteArray())
        assertFalse(result.readable)
        assertTrue(result.degraded)
        assertTrue(result.text.isBlank())
    }

    @Test fun corruptFlateDoesNotThrow() {
        val corrupt = minimalPdf("broken", flate = true, corruptFlate = true)
        val result = PdfStreamTextParser.extract(corrupt)
        assertFalse(result.text.contains("broken"))
        assertTrue(result.degraded)
    }

    @Test fun oversizedInputIsRejected() {
        val huge = ByteArray(PdfStreamTextParser.MAX_SOURCE_BYTES + 1) { '%'.code.toByte() }
        val result = PdfStreamTextParser.extract(huge)
        assertTrue(result.degraded)
        assertTrue(result.reason == "file_too_large")
    }

    @Test fun lowReadabilityMarkedDegraded() {
        val pdf = minimalPdf("""BT <E000E001E002> Tj ET""", flate = false)
        val result = PdfStreamTextParser.extract(pdf)
        assertTrue(result.degraded || !result.readable)
    }

    private fun minimalPdf(streamBody: String, flate: Boolean, corruptFlate: Boolean = false): ByteArray {
        val streamBytes = if (flate) {
            if (corruptFlate) byteArrayOf(0x78, 0x01, 0x01, 0x02) else deflate(streamBody)
        } else {
            streamBody.toByteArray(Charsets.ISO_8859_1)
        }
        val filter = if (flate) "/Filter /FlateDecode" else ""
        val content = buildString {
            appendLine("%PDF-1.4")
            appendLine("1 0 obj<< /Type /Catalog /Pages 2 0 R >> endobj")
            appendLine("2 0 obj<< /Type /Pages /Kids [3 0 R] /Count 1 >> endobj")
            appendLine("3 0 obj<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Contents 4 0 R >> endobj")
            appendLine("4 0 obj<< /Length ${streamBytes.size} $filter >>")
            appendLine("stream")
            append(String(streamBytes, Charsets.ISO_8859_1))
            if (!streamBody.endsWith("\n")) appendLine()
            appendLine("endstream")
            appendLine("endobj")
            appendLine("xref")
            appendLine("0 5")
            appendLine("0000000000 65535 f ")
            appendLine("trailer<< /Root 1 0 R /Size 5 >>")
            appendLine("startxref")
            appendLine("9")
            appendLine("%%EOF")
        }
        return content.toByteArray(Charsets.ISO_8859_1)
    }

    private fun deflate(text: String): ByteArray {
        val input = text.toByteArray(Charsets.ISO_8859_1)
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buffer = ByteArray(512)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            if (count == 0) break
            out.write(buffer, 0, count)
        }
        deflater.end()
        return out.toByteArray()
    }
}