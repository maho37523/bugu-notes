package com.dspro.android.data.notes

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TranscriptDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: NoteTranscriptEntity)

    @Query(
        """
        SELECT noteId, sourceType, modelName, durationMs, charCount, updatedAt
        FROM note_transcripts WHERE noteId = :noteId
        """,
    )
    fun observeMeta(noteId: String): Flow<NoteTranscriptMeta?>

    @Query("SELECT * FROM note_transcripts WHERE noteId = :noteId")
    suspend fun getByNoteId(noteId: String): NoteTranscriptEntity?

    @Query(
        """
        UPDATE note_transcripts SET noteId = :newNoteId, updatedAt = :updatedAt
        WHERE noteId = :oldNoteId
        """,
    )
    suspend fun rebindNoteId(oldNoteId: String, newNoteId: String, updatedAt: Long)

    @Query("DELETE FROM note_transcripts WHERE noteId = :noteId")
    suspend fun deleteByNoteId(noteId: String)

    @Query("DELETE FROM note_transcripts WHERE noteId IN (:noteIds)")
    suspend fun deleteByNoteIds(noteIds: List<String>)
}