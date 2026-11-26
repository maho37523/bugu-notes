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

/** Disposable-emulator behavior regressions; synthetic data only. */
internal object RuntimeBehaviorChecks {
    private const val MARKER = "RTPhase02-ascii-中文"
    private const val PACKAGE = "com.dspro.android"

    fun run(runner: Instrumentation): String = runBlocking {
        runner.waitForIdleSync()
        val context = runner.targetContext
        val notes = (context.applicationContext as DsApplication).container.notesRepository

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

        fun node(label: String, stage: String = label) =
            checkNotNull(find {
                val text = it.text?.toString().orEmpty()
                val desc = it.contentDescription?.toString().orEmpty()
                text == label || desc == label || label in text || label in desc
            }) { "Missing UI node: $stage" }

        suspend fun await(label: String, timeoutMs: Long = 20_000) {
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

        fun tap(label: String) = tap(node(label))

        fun setText(target: AccessibilityNodeInfo, value: String) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            check(target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "ACTION_SET_TEXT failed" }
        }

        fun launchCold() {
            runner.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            runner.waitForIdleSync()
        }

        launchCold()
        await("搜索当前工作区")

        tap("新建")
        val confirm = find { it.text?.toString() == "新建笔记" || it.contentDescription?.toString() == "确认新建" }
        confirm?.let { tap(it) }
        await("无标题笔记")
        await("返回目录")

        val body = checkNotNull(find { it.contentDescription?.toString() == "笔记正文" }) { "Editor body semantics missing" }
        tap(body)
        setText(body, MARKER)
        runner.waitForIdleSync()
        delay(400)
        tap("返回目录")
        await("搜索当前工作区")

        tap("搜索当前工作区")
        val search = checkNotNull(find { it.className?.toString()?.contains("EditText") == true }) { "Search field missing" }
        setText(search, "RTPhase02")
        await(MARKER)
        tap(MARKER)
        await("笔记正文")
        check(find { it.text?.toString()?.contains("RTPhase02") == true || it.contentDescription?.toString()?.contains("RTPhase02") == true } != null) {
            "Reopened note did not show marker in accessibility tree"
        }
        check(notes.notes.first().any { MARKER in it.content }) { "Repository content missing marker" }

        shell("am force-stop $PACKAGE")
        launchCold()
        tap("搜索当前工作区")
        val searchAgain = checkNotNull(find { it.className?.toString()?.contains("EditText") == true })
        setText(searchAgain, "RTPhase02")
        await(MARKER)
        tap(MARKER)
        await("笔记正文")
        check(notes.notes.first().any { MARKER in it.content }) { "Marker lost after cold restart" }

        tap("返回目录")
        await("搜索当前工作区")
        tap("对话")
        await("对话")
        tap("笔记")
        await("搜索当前工作区")

        "cold start, note create/save/reopen, restart persistence, filter navigation"
    }
}