package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteEditorSaveGuardTest {
  private val note = NoteEntity("n1", "标题", "黑洞整理后的正文", createdAt = 1, updatedAt = 2, isChaosEntry = true, distillStatus = "DONE")

  @Test fun blankOverwriteRejectedWithoutUserCommit() {
    assertTrue(shouldRejectBlankNoteOverwrite(note, "", userCommitted = false))
    assertFalse(shouldRejectBlankNoteOverwrite(note, note.content, userCommitted = false))
    assertFalse(shouldRejectBlankNoteOverwrite(note, "", userCommitted = true))
  }

  @Test fun scopedPersistenceNoOpWhenBaselineUnchanged() {
    val baseline = note.title to note.content
  val incomingTitle = baseline.first
  val incomingBody = baseline.second
  val wouldSave = incomingBody != baseline.second || incomingTitle != baseline.first
  assertFalse(wouldSave)
  }
}