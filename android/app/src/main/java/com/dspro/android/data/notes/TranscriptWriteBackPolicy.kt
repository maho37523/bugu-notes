package com.dspro.android.data.notes

enum class TranscriptWriteMode { Append, Replace }

object TranscriptWriteBackPolicy {
    private const val DIVIDER = "\n\n---\n\n"

    fun merge(existingBody: String, transcript: String, mode: TranscriptWriteMode): String? {
        val clean = TranscriptCodec.sanitizeTranscriptText(transcript)
        if (clean.isBlank()) return null
        return when (mode) {
            TranscriptWriteMode.Append -> if (existingBody.isBlank()) clean else existingBody.trimEnd() + DIVIDER + clean
            TranscriptWriteMode.Replace -> {
                if (existingBody.isBlank() && clean.isBlank()) return null
                clean
            }
        }
    }

    fun shouldBlockReplace(existingBody: String, transcript: String): Boolean =
        existingBody.isBlank() && TranscriptCodec.sanitizeTranscriptText(transcript).isBlank()
}