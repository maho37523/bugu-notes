package com.dspro.android.testing

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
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

    private const val ARCHIVE_MARKER = "RT04A-归档"
    private const val TRASH_MARKER = "RT04A-回收"
    private const val SEARCH_MARKER = "RT04A-搜索"
    private const val FOLDER_MARKER = "RT04ADeep"
    private const val NOTE_MARKER = "RTPhase04a-note-body"
    private const val EDITOR_PLAIN = "RT04B-纯文"
    private const val EDITOR_MD_TITLE = "RT04B-表格编辑"
    private val EDITOR_MD_BODY = """
        # RT04B-标题

        **RT04B-强调** 与列表：

        - RT04B-项一
        - RT04B-项二

        | RT04B-列A | RT04B-列B |
        | --- | --- |
        | 1 | 2 |
    """.trimIndent()

    fun run(runner: Instrumentation, phase: String): String = runBlocking {
        when (phase.ifBlank { "lifecycle_create" }) {
            "lifecycle_restart" -> verifyAfterProcessRestart(runner)
            "phase04a_navigation" -> verifyPhase04aNavigation(runner)
            "phase04b_editor" -> verifyPhase04bEditor(runner)
            "phase04b_closure" -> verifyPhase04bClosure(runner)
            "phase04c_images" -> verifyPhase04cImages(runner)
            "chaos_progress" -> ChaosProgressChecks.run(runner)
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

    internal class Ui(internal val runner: Instrumentation) {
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

        fun tapNode(target: AccessibilityNodeInfo) {
            tap(target)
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

        fun captureClosure(tag: String) = capture04b(tag)
    }

    private suspend fun withUi(runner: Instrumentation, block: suspend Ui.() -> Unit) {
        Ui(runner).block()
    }

    private suspend fun verifyPhase04bClosure(runner: Instrumentation): String {
        val harness = UiHarness(Ui(runner))
        Phase04bClosureChecks.run(runner, harness)
        return Phase04bClosureChecks.summary()
    }

    private suspend fun verifyPhase04cImages(runner: Instrumentation): String {
        val harness = UiHarness(Ui(runner))
        Phase04cImageRuntimeChecks.run(runner, harness)
        return Phase04cImageRuntimeChecks.summary()
    }

    internal class UiHarness internal constructor(private val ui: Ui) {
        suspend fun launchCold() = ui.launchCold()
        suspend fun awaitHomeReady(timeoutMs: Long = 90_000) = ui.awaitHomeReady(timeoutMs)
        fun captureClosure(tag: String) = ui.captureClosure(tag)
        suspend fun openNote(title: String) = ui.openNoteByTitle(title)
        suspend fun await(label: String, timeoutMs: Long = 25_000) = ui.await(label, timeoutMs)
        suspend fun awaitContains(label: String, timeoutMs: Long = 25_000) = ui.awaitContains(label, timeoutMs)
        suspend fun tapBodyToEdit(runner: Instrumentation) = ui.tapBodyToEdit(runner)
        suspend fun waitForEditableField() = ui.waitForEditableField()
        suspend fun importPhotoFromDownloads(fileName: String) = ui.importPhotoFromDownloads(fileName)
        suspend fun tapImageArea() = ui.tapImageArea()
        suspend fun tapContentDescription(desc: String) = ui.tapNode(ui.findByContentDescription(desc))
        suspend fun tapNode(node: AccessibilityNodeInfo) = ui.tap(node)
        fun find(predicate: (AccessibilityNodeInfo) -> Boolean) = ui.find(predicate)
        fun treeContains(label: String): Boolean = ui.treeContains(label)
        fun shell(command: String) = ui.shell(command)
        suspend fun pressSystemBack() = ui.pressSystemBack()
        suspend fun pressBackUntilHome() = ui.pressBackUntilHome()
        suspend fun tap(label: String) = ui.tap(label)
        suspend fun tapContains(label: String) = ui.tapContains(label)
        suspend fun tapBodyImageTarget() = ui.tapBodyImageTarget()
        suspend fun createNoteFromHome() = ui.createNoteFromHome()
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

    private suspend fun verifyPhase04aNavigation(runner: Instrumentation): String {
        withUi(runner) {
            launchCold()
            delay(2_000)
            awaitHomeReady()
            seedPhase04aFixtures(runner)
            delay(800)
            capture("01-home")
            verifySidebarArchive()
            verifySidebarTrash()
            verifySidebarSettingsAndTheme()
            verifyChaosConnectionRoundTrip()
            verifyInspirationConnectionRoundTrip()
            verifySettingsConnectionRoundTrip()
            verifyFolderDrillAndBack(runner)
            verifySearchEditAndReturn()
            verifyNewNoteLifecycle()
        }
        return "phase04a sidebar archive/trash/settings/theme, connection round-trips, folder/search/note navigation"
    }

    private fun seedPhase04aFixtures(runner: Instrumentation) {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        runBlocking {
            val archived = repo.createNote(title = ARCHIVE_MARKER, content = "archive-fixture")
            repo.archive(archived.id)
            val trashed = repo.createNote(title = TRASH_MARKER, content = "trash-fixture")
            repo.moveNoteToTrash(trashed.id)
            repo.createNote(title = SEARCH_MARKER, content = "search-hit-04a")
        }
    }

    private suspend fun Ui.verifySidebarArchive() {
        openDrawer()
        tapSidebarArchive()
        delay(700)
        await("返回笔记主页")
        awaitContains(ARCHIVE_MARKER)
        capture("02-archive-list")
        tap("返回笔记主页")
        awaitHomeReady()
    }

    private suspend fun Ui.verifySidebarTrash() {
        openDrawer()
        tapSidebarTrashRow()
        delay(700)
        await("返回笔记主页")
        awaitContains(TRASH_MARKER)
        capture("03-trash-list")
        tap("返回笔记主页")
        awaitHomeReady()
    }

    private suspend fun Ui.verifySidebarSettingsAndTheme() {
        openDrawer()
        check(drawerOpen()) { "Drawer should open" }
        tap("切换主题")
        delay(400)
        check(drawerOpen()) { "Theme toggle must not close sidebar" }
        capture("04-theme-drawer-open")
        tap("全局设置")
        delay(700)
        await("AI 模型与连接")
        capture("05-settings")
        pressSystemBack()
        awaitHomeReady()
    }

    private suspend fun Ui.verifyChaosConnectionRoundTrip() {
        awaitHomeReady()
        tapBlackHoleWorkspace()
        delay(500)
        await("主脑连接设置")
        capture("06-chaos")
        tap("主脑连接设置")
        await("AI 模型与连接")
        pressSystemBack()
        delay(400)
        await("主脑连接设置")
        capture("07-chaos-return")
        tapDeskWorkspace()
        awaitHomeReady()
    }

    private suspend fun Ui.verifyInspirationConnectionRoundTrip() {
        tapInspirationEntry()
        delay(900)
        awaitContains("铺开素笺")
        val route = listOf("配置模型连接", "打开设置", "选择模型").firstNotNullOfOrNull { label ->
            find { it.text?.toString() == label && it.isVisibleToUser }
        }
        checkNotNull(route) { "Inspiration connection entry missing" }
        tap(route)
        await("AI 模型与连接")
        capture("08-inspiration-connection")
        pressSystemBack()
        delay(400)
        awaitContains("铺开素笺")
        capture("09-inspiration-return")
        find { it.text?.toString() == "返回目录" || it.contentDescription?.toString() == "返回目录" }
            ?.let { tap(it) } ?: pressBackUntilHome()
        awaitHomeReady()
    }

    private suspend fun Ui.tapInspirationEntry() {
        find { it.text?.toString() == "灵感" && it.isVisibleToUser }?.let { tap(it); return }
        shell("input tap 685 2160")
    }

    private fun Ui.tapDeskWorkspace() {
        val segment = find { it.contentDescription?.toString() == "笔记，黑洞" }
        if (segment != null) {
            val rect = Rect().also(segment::getBoundsInScreen)
            shell("input tap ${rect.left + rect.width() / 4} ${rect.centerY()}")
            return
        }
        find { it.text?.toString() == "笔记" && it.isVisibleToUser }?.let { tap(it) }
            ?: shell("input tap 440 200")
    }

    private fun Ui.tapBlackHoleWorkspace() {
        val segment = find { it.contentDescription?.toString() == "笔记，黑洞" }
        if (segment != null) {
            val rect = Rect().also(segment::getBoundsInScreen)
            shell("input tap ${rect.left + rect.width() * 3 / 4} ${rect.centerY()}")
            return
        }
        find { it.text?.toString() == "黑洞" && it.isVisibleToUser }?.let { tap(it) }
            ?: shell("input tap 640 200")
    }

    private suspend fun Ui.verifySettingsConnectionRoundTrip() {
        openDrawer()
        tap("全局设置")
        awaitContains("能力槽位")
        tapContains("能力槽位")
        awaitContains("能力分工")
        capture("10-settings-connection")
        pressSystemBack()
        delay(400)
        awaitContains("能力槽位")
        pressSystemBack()
        awaitHomeReady()
    }

    private suspend fun Ui.verifyFolderDrillAndBack(runner: Instrumentation) {
        awaitHomeReady()
        runBlocking {
            (runner.targetContext.applicationContext as DsApplication).container.notesRepository
                .createFolder(FOLDER_MARKER, projectId = null, parentId = null)
        }
        launchCold()
        awaitHomeReady()
        awaitContains(FOLDER_MARKER)
        tapContains(FOLDER_MARKER)
        delay(600)
        capture("11-folder-drill")
        val back = find { it.contentDescription?.toString() == "返回上一级" && it.isVisibleToUser }
        if (back != null) {
            tap(back)
        } else {
            shell("input keyevent 4")
        }
        delay(400)
        awaitContains("根目录")
        awaitContains(FOLDER_MARKER)
    }

    private suspend fun Ui.verifySearchEditAndReturn() {
        awaitHomeReady()
        find { it.contentDescription?.toString() == "搜索当前工作区" && it.isVisibleToUser }
            ?.let { tap(it) } ?: shell("input tap 880 200")
        delay(600)
        val searchReady = withTimeoutOrNull(20_000) {
            while (firstEditable() == null) delay(150)
            true
        }
        check(searchReady == true) { "Search screen did not open" }
        firstEditable()?.let { setText(it, SEARCH_MARKER) }
        delay(900)
        awaitContains(SEARCH_MARKER)
        tapContains(SEARCH_MARKER)
        await("笔记正文")
        capture("12-search-note")
        repeat(2) {
            shell("input keyevent 4")
            delay(350)
        }
        awaitHomeReady()
    }

    private suspend fun Ui.verifyNewNoteLifecycle() {
        createNoteFromHome()
        enterPhase04NoteBody()
        tap("返回目录")
        awaitHomeReady()
        delay(900)
        awaitContains(NOTE_MARKER)
        tapContains(NOTE_MARKER)
        await("笔记正文")
        assertPhase04NoteVisible()
        tap("返回目录")
        awaitHomeReady()
        capture("13-note-reopen")
    }

    private suspend fun Ui.enterPhase04NoteBody() {
        val body = checkNotNull(find { it.contentDescription?.toString() == "笔记正文" }) { "Editor body missing" }
        tap(body)
        delay(350)
        val field = checkNotNull(findEditableNoteField()) { "Editable note field missing" }
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, NOTE_MARKER)
        }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "Failed to set phase04 note body" }
        delay(500)
    }

    private fun Ui.assertPhase04NoteVisible() {
        check(find {
            val text = it.text?.toString().orEmpty()
            val desc = it.contentDescription?.toString().orEmpty()
            NOTE_MARKER in text || NOTE_MARKER in desc
        } != null) { "Reopened note missing phase04 marker" }
    }

    private fun Ui.onHomeWorkspace(): Boolean = find {
        if (!it.isVisibleToUser) return@find false
        val desc = it.contentDescription?.toString().orEmpty()
        val text = it.text?.toString().orEmpty()
        desc == "打开侧边栏" || desc == "搜索当前工作区" || text == "笔记" || text == "灵感" || text == "新建"
    } != null

    private suspend fun Ui.awaitHomeReady(timeoutMs: Long = 90_000) {
        val ok = withTimeoutOrNull(timeoutMs) {
            while (!onHomeWorkspace()) delay(200)
            true
        }
        check(ok == true) { "Timed out waiting for home workspace" }
    }

    private suspend fun Ui.openDrawer() {
        repeat(4) {
            if (drawerOpen()) return
            find { it.contentDescription?.toString() == "打开侧边栏" }?.let { tap(it) }
            delay(900)
        }
        check(drawerOpen()) { "Sidebar did not open" }
    }

    private fun Ui.drawerOpen(): Boolean {
        val archive = find { it.text?.toString() == "归档" && it.isVisibleToUser } != null
        val settings = find { it.text?.toString() == "全局设置" && it.isVisibleToUser } != null
        return archive && settings
    }

    private fun Ui.tapSidebarArchive() {
        val row = checkNotNull(find {
            val text = it.text?.toString().orEmpty()
            text == "归档" && it.isVisibleToUser
        }) { "Sidebar archive row missing" }
        tap(row)
    }

    private fun Ui.tapSidebarTrashRow() {
        val row = checkNotNull(find {
            val text = it.text?.toString().orEmpty()
            text.startsWith("回收站") && it.isVisibleToUser
        }) { "Sidebar trash row missing" }
        tap(row)
    }

    private fun Ui.capture(tag: String) {
        shell("screencap -p /sdcard/Download/rt04a-$tag.png")
    }

    private fun Ui.capture04b(tag: String) {
        shell("screencap -p /sdcard/Download/rt04b-$tag.png")
    }

    suspend fun Ui.openNoteByTitle(title: String) {
        awaitHomeReady()
        val quick = withTimeoutOrNull(6_000) {
            while (find {
                    val text = it.text?.toString().orEmpty()
                    val desc = it.contentDescription?.toString().orEmpty()
                    title in text || title in desc
                } == null) delay(150)
            true
        }
        if (quick != true) {
            find { it.contentDescription?.toString() == "搜索当前工作区" }?.let { tap(it) }
            delay(500)
            findEditableSearchField()?.let { setText(it, title) }
            delay(900)
        }
        awaitContains(title)
        tapContains(title)
        await("笔记正文")
    }

    suspend fun Ui.tapBodyToEdit(runner: Instrumentation) {
        val body = checkNotNull(find { it.contentDescription?.toString() == "笔记正文" }) { "Body missing" }
        tap(body)
        delay(400)
        runner.waitForIdleSync()
        waitForEditableField()
    }

    suspend fun Ui.waitForEditableField(): AccessibilityNodeInfo {
        val field = withTimeoutOrNull(15_000) {
            var found: AccessibilityNodeInfo? = null
            while (found == null) {
                found = findEditableNoteField()
                delay(120)
            }
            found
        }
        return checkNotNull(field) { "Editable field missing" }
    }

    suspend fun Ui.importPhotoFromDownloads(fileName: String) {
        val uri = mediaUriForFileName(runner, fileName)
        val openDoc = Instrumentation.ActivityMonitor(Intent.ACTION_OPEN_DOCUMENT, null, false)
        val getContent = Instrumentation.ActivityMonitor(Intent.ACTION_GET_CONTENT, null, false)
        val pickImages = Instrumentation.ActivityMonitor("android.provider.action.PICK_IMAGES", null, false)
        runner.addMonitor(openDoc)
        runner.addMonitor(getContent)
        runner.addMonitor(pickImages)
        try {
            waitForEditableField()
            shell("input keyevent 111")
            delay(250)
            find { it.contentDescription?.toString() == "插入" }
                ?.let { tap(it) } ?: tapExact("插入")
            val photoReady = withTimeoutOrNull(8_000) {
                while (find {
                        it.isVisibleToUser &&
                            it.contentDescription?.toString() == "插入照片"
                    } == null) delay(120)
                true
            }
            check(photoReady == true) { "Insert panel never exposed 插入照片" }
            val photo = find { it.contentDescription?.toString() == "插入照片" }!!
            tap(photo)
            delay(200)
            val picker = (
                openDoc.waitForActivityWithTimeout(25_000)
                    ?: pickImages.waitForActivityWithTimeout(2_000)
                    ?: getContent.waitForActivityWithTimeout(2_000)
                ) as? Activity
                ?: error("Document picker did not open")
            runner.runOnMainSync {
                picker.setResult(
                    Activity.RESULT_OK,
                    Intent().setDataAndType(uri, "image/png").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
                picker.finish()
            }
            runner.waitForIdleSync()
            delay(1_200)
        } finally {
            runner.removeMonitor(openDoc)
            runner.removeMonitor(getContent)
            runner.removeMonitor(pickImages)
        }
    }

    private fun mediaUriForFileName(runner: Instrumentation, displayName: String): Uri {
        val resolver = runner.targetContext.contentResolver
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(displayName),
            null,
        ).use { cursor ->
            checkNotNull(cursor) { "Media cursor null for $displayName" }
            check(cursor.moveToFirst()) { "MediaStore missing $displayName; seed fixtures first" }
            return ContentUris.withAppendedId(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                cursor.getLong(0),
            )
        }
    }

    suspend fun Ui.tapBodyImageTarget() {
        val body = find { it.contentDescription?.toString() == "笔记正文" }
        if (body != null) {
            val rect = Rect().also(body::getBoundsInScreen)
            shell("input tap ${rect.centerX()} ${rect.top + (rect.height() * 0.38f).toInt()}")
        } else {
            tapImageArea()
        }
        delay(500)
    }

    suspend fun Ui.tapImageArea() {
        val size = runner.uiAutomation.rootInActiveWindow?.let {
            val r = Rect().also(it::getBoundsInScreen)
            r.width() to r.height()
        } ?: (1080 to 1920)
        val x = size.first * 2 / 5
        val y = size.second * 2 / 5
        shell("input tap $x $y")
        delay(500)
    }

    fun Ui.findByContentDescription(desc: String): AccessibilityNodeInfo =
        checkNotNull(find { it.contentDescription?.toString() == desc && it.isVisibleToUser }) { "Missing: $desc" }

    fun Ui.treeContains(label: String): Boolean = find {
        val text = it.text?.toString().orEmpty()
        val d = it.contentDescription?.toString().orEmpty()
        label in text || label in d
    } != null

    private suspend fun verifyPhase04bEditor(runner: Instrumentation): String {
        withUi(runner) {
            launchCold()
            awaitHomeReady()
            seedPhase04bFixtures(runner)
            delay(600)
            launchCold()
            awaitHomeReady()
            awaitContains(EDITOR_MD_TITLE)
            tapContains(EDITOR_MD_TITLE)
            await("笔记正文")
            capture04b("01-md-read")
            awaitContains("RT04B-标题")
            awaitContains("RT04B-强调")
            val readBody = checkNotNull(find { it.contentDescription?.toString() == "笔记正文" }) { "Body semantics missing" }
            tap(readBody)
            delay(600)
            val field = withTimeoutOrNull(15_000) {
                var found: AccessibilityNodeInfo? = null
                while (found == null) {
                    found = findEditableNoteField()
                    delay(120)
                }
                found
            }
            checkNotNull(field) { "Markdown/table note did not enter edit" }
            capture04b("02-md-edit")
            val append = "\n\nRT04B-追加"
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    EDITOR_MD_BODY + append,
                )
            }
            check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "Failed to append markdown body" }
            delay(500)
            tap("返回目录")
            awaitHomeReady()
            delay(700)
            awaitContains(EDITOR_MD_TITLE)
            tapContains(EDITOR_MD_TITLE)
            await("笔记正文")
            awaitContains("RT04B-追加")
            capture04b("03-md-saved")
            tap("返回目录")
            awaitHomeReady()
            createNoteFromHome()
            val plainBody = checkNotNull(find { it.contentDescription?.toString() == "笔记正文" })
            tap(plainBody)
            delay(400)
            val plainField = withTimeoutOrNull(12_000) {
                var found: AccessibilityNodeInfo? = null
                while (found == null) {
                    found = findEditableNoteField()
                    delay(120)
                }
                found
            }
            checkNotNull(plainField) { "Plain compose field missing" }
            plainField.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val plainText = "$EDITOR_PLAIN\n\nRT04B-纯文-内容"
            val plainArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, plainText)
            }
            check(plainField.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, plainArgs)) { "Plain SET_TEXT failed" }
            delay(400)
            capture04b("04-plain-edit")
            tap("返回目录")
            awaitHomeReady()
            delay(900)
            val plainList = listOf(EDITOR_PLAIN, "RT04B-纯文", "无标题").firstOrNull { label ->
                withTimeoutOrNull(8_000) {
                    while (find {
                        val text = it.text?.toString().orEmpty()
                        val desc = it.contentDescription?.toString().orEmpty()
                        label in text || label in desc
                    } == null) delay(120)
                    true
                } == true
            }
            checkNotNull(plainList) { "Saved plain note missing from library" }
            tapContains(plainList)
            await("笔记正文")
            awaitContains("RT04B-纯文-内容")
            capture04b("05-plain-saved")
            assertMarkdownPersisted(runner)
        }
        return "phase04b read/edit markdown+table, plain text save/reopen"
    }

    private fun seedPhase04bFixtures(runner: Instrumentation) {
        val repo = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        runBlocking {
            if (repo.notes.first().none { it.title == EDITOR_MD_TITLE }) {
                repo.createNote(title = EDITOR_MD_TITLE, content = EDITOR_MD_BODY)
            }
        }
    }

    private fun assertMarkdownPersisted(runner: Instrumentation) {
        val notes = (runner.targetContext.applicationContext as DsApplication).container.notesRepository
        val stored = runBlocking { notes.notes.first().firstOrNull { it.title == EDITOR_MD_TITLE }?.content.orEmpty() }
        check("RT04B-追加" in stored) { "Markdown note missing append marker" }
        check("# RT04B-标题" in stored) { "Markdown heading source lost" }
        check("| RT04B-列A" in stored) { "Table source lost" }
    }

    private suspend fun Ui.awaitContains(label: String, timeoutMs: Long = 25_000) {
        val ok = withTimeoutOrNull(timeoutMs) {
            while (find {
                val text = it.text?.toString().orEmpty()
                val desc = it.contentDescription?.toString().orEmpty()
                label in text || label in desc
            } == null) delay(120)
            true
        }
        check(ok == true) { "Timed out waiting to contain: $label" }
    }

    private suspend fun Ui.pressSystemBack() {
        shell("input keyevent 4")
        delay(350)
    }

    private suspend fun Ui.pressBackUntilHome(maxAttempts: Int = 8) {
        repeat(maxAttempts) {
            if (onHomeWorkspace()) return
            shell("input keyevent 4")
            delay(350)
        }
        awaitHomeReady()
    }

    private fun Ui.firstEditable(): AccessibilityNodeInfo? = find {
        it.isEditable && it.isVisibleToUser && it.packageName?.toString() == PACKAGE
    }

    private fun Ui.findEditableSearchField(): AccessibilityNodeInfo? {
        return find {
            it.isEditable && it.isVisibleToUser && it.packageName?.toString() == PACKAGE &&
                (it.hintText?.toString()?.contains("搜索") == true ||
                    it.text?.toString().orEmpty().contains("搜索"))
        } ?: find {
            it.isEditable && it.isVisibleToUser && it.packageName?.toString() == PACKAGE
        }
    }
}