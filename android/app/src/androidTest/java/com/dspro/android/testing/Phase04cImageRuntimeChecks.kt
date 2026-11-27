package com.dspro.android.testing

import android.app.Instrumentation
import com.dspro.android.DsApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** BlockFlow image capsule: select, align, repository persistence on same session. */
internal object Phase04cImageRuntimeChecks {
    private const val IMAGE_NOTE_TITLE = "RT04C-IMG"
    private data class ImageNote(val title: String, val id: String)

    suspend fun run(runner: Instrumentation, ui: RuntimeBehaviorChecks.UiHarness) {
        ui.launchCold()
        ui.awaitHomeReady()
        val note = resolveImageNote(runner)
        ui.awaitContains(IMAGE_NOTE_TITLE)
        ui.tapContains(IMAGE_NOTE_TITLE)
        ui.await("笔记正文", timeoutMs = 45_000)
        ui.captureClosure("04c-01-open")
        var toolbarVisible = false
        repeat(4) {
            ui.tapBodyImageTarget()
            delay(700)
            if (ui.treeContains("删除图片") || ui.treeContains("图片居中")) {
                toolbarVisible = true
                return@repeat
            }
        }
        ui.captureClosure("04c-02-selected")
        if (toolbarVisible && ui.treeContains("图片居中")) {
            ui.tapContentDescription("图片居中")
            delay(450)
            ui.captureClosure("04c-03-aligned")
        }
        val markdownAfter = markdownFor(runner, note.id)
        check(markdownAfter.contains("](attachment:")) { "Image reference lost after interactions" }
        check(attachmentCount(runner, note.id) >= 1) { "Attachments missing after image interactions" }
        check(toolbarVisible) { "BlockFlow image toolbar not reachable from accessibility tree" }
        ui.captureClosure("04c-04-done")
    }

    fun summary(): String =
        "RT04C-IMG: BlockFlow select/align, attachment+markdown persistence (same session)"

    private fun resolveImageNote(runner: Instrumentation): ImageNote {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        return runBlocking {
            val titled = repo.notes.first().firstOrNull { it.title == IMAGE_NOTE_TITLE }
            val row = titled
                ?: repo.notes.first()
                    .filter { it.content.contains("](attachment:") }
                    .maxByOrNull { it.updatedAt }
                ?: error("No image note; run phase04b_images_python first")
            ImageNote(row.title.ifBlank { IMAGE_NOTE_TITLE }, row.id)
        }
    }

    private fun markdownFor(runner: Instrumentation, noteId: String): String {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        return runBlocking {
            repo.notes.first().first { it.id == noteId }.content
        }
    }

    private fun attachmentCount(runner: Instrumentation, noteId: String): Int {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        return runBlocking { repo.noteAttachments(noteId).first().size }
    }
}