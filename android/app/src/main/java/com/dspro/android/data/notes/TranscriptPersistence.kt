package com.dspro.android.data.notes

internal object TranscriptPersistence {
    fun toEntity(capture: TranscriptCapture, existing: NoteTranscriptEntity? = null): NoteTranscriptEntity {
        val parsed = TranscriptCodec.parseTimestampedLines(capture.rawText)
        val sanitized = if (parsed.first.isNotEmpty()) parsed.second else TranscriptCodec.sanitizeTranscriptText(capture.rawText)
        val segmentsJson = parsed.first.takeIf { it.isNotEmpty() }?.let { TranscriptCodec.encodeSegments(it) }
        val now = System.currentTimeMillis()
        return NoteTranscriptEntity(
            noteId = capture.noteId,
            rawText = sanitized,
            segmentsJson = segmentsJson,
            sourceType = capture.sourceType,
            modelName = capture.modelName,
            durationMs = capture.durationMs,
            charCount = sanitized.codePointCount(0, sanitized.length),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
    }
}