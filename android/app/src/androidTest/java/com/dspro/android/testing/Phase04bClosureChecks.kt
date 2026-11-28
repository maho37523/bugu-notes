package com.dspro.android.testing

import android.app.Instrumentation
import com.dspro.android.DsApplication
import com.dspro.android.ui.notes.EditorBodyKind
import com.dspro.android.ui.notes.EditorBodyRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Host routing, persistence, and compose-entry smoke; image UI lives in android_runtime phase04b_images_python. */
internal object Phase04bClosureChecks {
    private const val HOST_SWITCH_NOTE = "RT04B-SWITCH"
    private const val HOST_TABLE_NOTE = "RT04B-TABLE"
    private val HOST_TABLE_BODY = """
        | RT04B-表-A | RT04B-表-B |
        | --- | --- |
        | α | β |
    """.trimIndent()
    private val HOST_IMAGE_BODY = "![横图](attachment:00000000-0000-4000-8000-00000000a001)\n\n前文"

    suspend fun run(runner: Instrumentation, ui: RuntimeBehaviorChecks.UiHarness) {
        ui.launchCold()
        ui.awaitHomeReady()
        seedHostNotes(runner)
        delay(400)
        ui.captureClosure("hosts-00-home")
        assertRouteMatrix()
        verifyComposeEntrySmoke(runner, ui)
        verifyHostSwitchPersistence(runner, ui)
    }

    fun summary(): String =
        "EditorBodyRoute matrix, compose create/edit smoke, table-on-image persistence"

    private fun assertRouteMatrix() {
        check(EditorBodyRoute.resolve("# 标题\n\n正文").kind == EditorBodyKind.ComposeMarkdown)
        check(EditorBodyRoute.resolve(HOST_TABLE_BODY).kind == EditorBodyKind.LiveNative)
        check(EditorBodyRoute.resolve(HOST_IMAGE_BODY).kind == EditorBodyKind.BlockFlow)
        val mixed = HOST_IMAGE_BODY + "\n\n" + HOST_TABLE_BODY
        check(EditorBodyRoute.resolve(mixed).kind == EditorBodyKind.LiveNative)
    }

    private suspend fun verifyComposeEntrySmoke(runner: Instrumentation, ui: RuntimeBehaviorChecks.UiHarness) {
        ui.createNoteFromHome()
        ui.tapBodyToEdit(runner)
        ui.awaitContains("写下你的想法")
        ui.captureClosure("hosts-compose-edit")
        ui.tap("返回目录")
        ui.awaitHomeReady()
    }

    private suspend fun verifyHostSwitchPersistence(runner: Instrumentation, ui: RuntimeBehaviorChecks.UiHarness) {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        val noteId = runBlocking {
            repo.notes.first().first { it.title == HOST_SWITCH_NOTE }.id
        }
        val withTable = HOST_IMAGE_BODY + "\n\n| RT04B-切 | Y |\n| --- | --- |\n| 1 | 2 |"
        runBlocking {
            val row = repo.notes.first().first { it.id == noteId }
            repo.updateNote(noteId, row.title, withTable, row.folderId, row.pinned)
        }
        val stored = runBlocking { repo.notes.first().first { it.id == noteId }.content }
        check(stored.contains("| RT04B-切 |") && stored.contains("](attachment:")) { "Host switch dropped content" }
        check(EditorBodyRoute.resolve(stored).kind == EditorBodyKind.LiveNative)
        ui.captureClosure("host-switch-saved")
    }

    private fun seedHostNotes(runner: Instrumentation) {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        runBlocking {
            if (repo.notes.first().none { it.title == HOST_TABLE_NOTE }) {
                repo.createNote(title = HOST_TABLE_NOTE, content = HOST_TABLE_BODY)
            }
            if (repo.notes.first().none { it.title == HOST_SWITCH_NOTE }) {
                repo.createNote(title = HOST_SWITCH_NOTE, content = HOST_IMAGE_BODY)
            }
        }
    }
}