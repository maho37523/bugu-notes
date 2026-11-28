package com.dspro.android.data.notes

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "note_transcripts",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("noteId")],
)
data class NoteTranscriptEntity(
    @PrimaryKey val noteId: String,
    val rawText: String,
    val segmentsJson: String?,
    val sourceType: String,
    val modelName: String?,
    val durationMs: Long,
    val charCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

data class NoteTranscriptMeta(
    val noteId: String,
    val sourceType: String,
    val modelName: String?,
    val durationMs: Long,
    val charCount: Int,
    val updatedAt: Long,
)

internal data class TranscriptCapture(
    val noteId: String,
    val rawText: String,
    val sourceType: String,
    val modelName: String? = null,
    val durationMs: Long = 0L,
)