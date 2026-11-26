package com.dspro.android.testing

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.dspro.android.DsApplication
import com.dspro.android.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Disposable-emulator behavior regressions via real UI entry points.
 * Input uses Accessibility ACTION_SET_TEXT on the editor semantics node (not hardware/IME).
 * Process kill/restart is asserted in [verifyAfterProcessRestart]; orchestration stays outside instrumentation.
 */
internal object RuntimeBehaviorChecks {
    const val MARKER = "RTPhase02-ascii-中文 body"
    private const val SEARCH_PREFIX = "RTPhase02"
    private const val PACKAGE = "com.dspro.android"

    fun run(runner: Instrumentation, phase: String): String = runBlocking {
        when (phase.ifBlank { "lifecycle_create" }) {
            "lifecycle_restart" -> verifyAfterProcessRestart(runner)
            else -> createSaveReopenAndNavigate(runner)
        }
    }

    private suspend fun createSaveReopenAndNavigate(runner: Instrumentation): String {
        withUi(runner) {
            launchCold()
            await("搜索当前工作区")
            createNoteFromHome()
            enterMarker(runner)
            tap("返回目录")
            await("搜索当前工作区")
            delay(900)
            reopenSavedNote()
            assertMarkerVisible()
            assertMarkerPersisted(runner)
            tap("返回目录")
            await("搜索当前工作区")
            tap("对话")
            await("对话")
            tap("笔记")
            await("搜索当前工作区")
        }
        return "note create, Accessibility SET_TEXT/clipboard body input, save via back, reopen, filter navigation"
    }

    private suspend fun verifyAfterProcessRestart(runner: Instrumentation): String {
        withUi(runner) {
            launchCold()
            await("搜索当前工作区")
            reopenSavedNote()
            assertMarkerVisible()
            assertMarkerPersisted(runner)
            tap("返回目录")
            await("搜索当前工作区")
        }
        return "process restart persistence via UI and repository read"
    }

    private class Ui(private val runner: Instrumentation) {
        fun shell(command: String) = runner.uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes().toString(Charsets.UTF_8)
        }

        fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            val root = runner.uiAutomation.rootInActiveWindow ?: return null
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val node = stack.removeFirst()
                if (node.isVisibleToUser && node.packageName?.toString() == PACKAGE && matches(node)) return node
                for (index in 0 until node.childCount) node.getChild(index)?.let(stack::addLast)
            }
            return null
        }

        fun nodeExact(label: String, stage: String = label) =
            checkNotNull(find {
                val text = it.text?.toString().orEmpty()
                val desc = it.contentDescription?.toString().orEmpty()
                text == label || desc == label
            }) { "Missing UI node: $stage" }

        fun nodeContains(label: String, stage: String = label) =
            checkNotNull(find {
                val text = it.text?.toString().orEmpty()
                val desc = it.contentDescription?.toString().orEmpty()
                label in text || label in desc || text == label || desc == label
            }) { "Missing UI node: $stage" }

        suspend fun await(label: String, timeoutMs: Long = 25_000) {
            val ok = withTimeoutOrNull(timeoutMs) {
                while (find {
                    val text = it.text?.toString().orEmpty()
                    val desc = it.contentDescription?.toString().orEmpty()
                    label in text || label in desc || text == label || desc == label
                } == null) delay(120)
                true
            }
            check(ok == true) { "Timed out waiting for: $label" }
        }

        fun tap(target: AccessibilityNodeInfo) {
            val rect = Rect().also(target::getBoundsInScreen)
            check(!rect.isEmpty) { "Refuse off-screen tap: ${target.text ?: target.contentDescription}" }
            shell("input tap ${rect.centerX()} ${rect.centerY()}")
        }

        fun tap(label: String) = tap(nodeExact(label))

        fun tapExact(label: String) = tap(nodeExact(label))

        fun tapContains(label: String) = tap(nodeContains(label))

        fun setText(target: AccessibilityNodeInfo, value: String) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            check(target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "ACTION_SET_TEXT failed" }
        }

        fun launchCold() {
            val context = runner.targetContext
            runner.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            runner.waitForIdleSync()
        }

        fun findEditableNoteField(): AccessibilityNodeInfo? {
            find { it.contentDescription?.toString() == "笔记正文" }?.let { semantic ->
                if (semantic.isEditable) return semantic
            }
            val edits = mutableListOf<AccessibilityNodeInfo>()
            fun walk(node: AccessibilityNodeInfo) {
                if (node.isVisibleToUser && node.packageName?.toString() == PACKAGE &&
                    node.className?.toString() == "android.widget.EditText" && node.isEditable
                ) {
                    edits.add(node)
                }
                for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
            }
            val root = runner.uiAutomation.rootInActiveWindow ?: return null
            walk(root)
            return edits.maxByOrNull {
                val rect = Rect().also(it::getBoundsInScreen)
                rect.width() * rect.height()
            }
        }

        fun editorShowsMarker(): Boolean {
            fun hasMarker(node: AccessibilityNodeInfo): Boolean {
                val text = node.text?.toString().orEmpty()
                val desc = node.contentDescription?.toString().orEmpty()
                return MARKER in text || MARKER in desc
            }
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            runner.uiAutomation.rootInActiveWindow?.let(stack::addLast)
            while (stack.isNotEmpty()) {
                val node = stack.removeFirst()
                if (node.isVisibleToUser && node.packageName?.toString() == PACKAGE && hasMarker(node)) return true
                for (index in 0 until node.childCount) node.getChild(index)?.let(stack::addLast)
            }
            return false
        }
    }

    private suspend fun withUi(runner: Instrumentation, block: suspend Ui.() -> Unit) {
        Ui(runner).block()
    }

    private suspend fun Ui.createNoteFromHome() {
        tapExact("新建")
        delay(200)
        find {
            val text = it.text?.toString().orEmpty()
            text in setOf("确认新建", "确认在根目录新建", "保留草稿并新建")
        }?.let { tap(it) }
        await("笔记正文")
    }

    private suspend fun Ui.enterMarker(runner: Instrumentation) {
        val body = checkNotNull(find { it.contentDescription?.toString() == "笔记正文" }) { "Editor body semantics missing" }
        tap(body)
        delay(350)
        runner.waitForIdleSync()
        val editableReady = withTimeoutOrNull(8_000) {
            while (findEditableNoteField() == null) delay(120)
            true
        }
        check(editableReady == true) { "Editable note field missing" }
        val field = checkNotNull(findEditableNoteField()) { "MarkdownInput target missing" }
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        delay(120)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, MARKER)
        }
        check(
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ||
                pasteMarkerFromClipboard(),
        ) { "Neither ACTION_SET_TEXT nor clipboard paste applied marker" }
        runner.waitForIdleSync()
        delay(400)
        val committed = withTimeoutOrNull(6_000) {
            while (!editorShowsMarker()) delay(120)
            true
        }
        check(committed == true) { "Editor text does not contain marker after input" }
        delay(600)
    }

    private suspend fun Ui.pasteMarkerFromClipboard(): Boolean {
        val escaped = MARKER.replace("'", "'\\''")
        shell("cmd clipboard set-text '$escaped'")
        delay(150)
        shell("input keyevent 279")
        delay(300)
        return editorShowsMarker()
    }

    private suspend fun Ui.reopenSavedNote() {
        val surfaced = withTimeoutOrNull(10_000) {
            while (find {
                    val text = it.text?.toString().orEmpty()
                    val desc = it.contentDescription?.toString().orEmpty()
                    MARKER in text || MARKER in desc || SEARCH_PREFIX in text
                } == null) delay(150)
            true
        }
        check(surfaced == true) { "Saved note did not appear on library" }
        val hit = checkNotNull(find {
            val text = it.text?.toString().orEmpty()
            val desc = it.contentDescription?.toString().orEmpty()
            MARKER in text || MARKER in desc || SEARCH_PREFIX in text
        }) { "Saved note row missing" }
        tap(hit)
        await("笔记正文")
    }

    private fun Ui.assertMarkerVisible() {
        check(find {
            val text = it.text?.toString().orEmpty()
            val desc = it.contentDescription?.toString().orEmpty()
            MARKER in text || MARKER in desc
        } != null) { "Reopened note did not show marker in accessibility tree" }
    }

    private fun assertMarkerPersisted(runner: Instrumentation) {
        val notes = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        val stored = runBlocking { notes.notes.first().firstOrNull { MARKER in it.content }?.content.orEmpty() }
        check(MARKER in stored) { "Persisted DB content missing marker (got: ${stored.take(80)})" }
    }
}