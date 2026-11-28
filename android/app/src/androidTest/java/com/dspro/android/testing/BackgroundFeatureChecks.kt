package com.dspro.android.testing

import android.app.Instrumentation
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.drawable.IconCompat
import com.dspro.android.DsApplication
import com.dspro.android.MainActivity
import com.dspro.android.R
import com.dspro.android.background.AppNotifications
import com.dspro.android.data.*
import com.dspro.android.data.notes.NoteReminderEntity
import com.dspro.android.data.notes.ChatDraft
import com.dspro.android.data.notes.ContextSnapshotService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import java.io.BufferedInputStream
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

internal object BackgroundFeatureChecks {
    fun run(runner: Instrumentation, editorCollaboration: Boolean = false): String = runBlocking {
        // Instrumentation can start before the application's main-thread initialization.
        runner.waitForIdleSync()
        val context = runner.targetContext
        val container = (context.applicationContext as DsApplication).container
        val chats = container.chatRepository
        val notes = container.notesRepository
        val coordinator = withContext(Dispatchers.Main) { container.generation }
        coordinator.awaitRecovery()
        check(!container.apiConfigStore.load("custom").isConfigured)
        val previousConfig = container.loadConfig()
        val certificate = File(context.cacheDir, "background-fixture.p12")
        check(certificate.isFile) { "Synthetic TLS fixture missing" }
        val password = "syntheticFixtureOnly".toCharArray()
        val key = KeyStore.getInstance("PKCS12").apply { certificate.inputStream().use { load(it, password) } }
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("loopback", key.getCertificate("loopback"))
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trustStore) }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(key, password) }
        val ssl = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, trust.trustManagers, null) }
        val oldFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        val server = ssl.serverSocketFactory.createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val accepted = AtomicInteger()
        val received = ConcurrentLinkedQueue<String>()
        val listener = thread(isDaemon = true, name = "synthetic-loopback-sse") {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                accepted.incrementAndGet()
                socket.use {
                    runCatching {
                        socket.soTimeout = 10_000
                        val input = BufferedInputStream(socket.getInputStream())
                        fun line(): String {
                            val result = StringBuilder()
                            while (true) {
                                val byte = input.read()
                                check(byte >= 0)
                                if (byte == 10) return result.toString().trimEnd('\r')
                                result.append(byte.toChar())
                            }
                        }
                        check(line().startsWith("POST /v1/chat/completions "))
                        var length = 0
                        while (true) {
                            val header = line()
                            if (header.isBlank()) break
                            if (header.startsWith("Content-Length:", true)) length = header.substringAfter(':').trim().toInt()
                        }
                        check(length in 1..65536)
                        val body = ByteArray(length)
                        java.io.DataInputStream(input).readFully(body)
                        received.add(body.toString(Charsets.UTF_8))
                        val output = socket.getOutputStream()
                        fun emit(value: String) { output.write(value.toByteArray()); output.flush() }
                        emit("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n")
                        repeat(9) {
                            emit("data: {\"choices\":[{\"delta\":{\"content\":\"chunk-$it \"}}]}\n\n")
                            Thread.sleep(480)
                        }
                        emit("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
                    }
                }
            }
        }

        suspend fun waitUntil(timeout: Long = 15_000, label: String = "synthetic state", ready: suspend () -> Boolean) {
            val reached = withTimeoutOrNull(timeout) {
                while (!ready()) delay(120)
                true
            }
            check(reached == true) { "Timed out waiting for $label" }
        }
        fun shell(command: String) = runner.uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes().toString(Charsets.UTF_8)
        }
        fun findVisibleNode(packageName: String, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            val root = runner.uiAutomation.rootInActiveWindow ?: return null
            val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            while (stack.isNotEmpty()) {
                val node = stack.removeFirst()
                if (node.isVisibleToUser && node.packageName?.toString() == packageName && matches(node)) return node
                for (index in 0 until node.childCount) node.getChild(index)?.let(stack::addLast)
            }
            return null
        }
        fun visibleNode(text: String, packageName: String): AccessibilityNodeInfo? =
            findVisibleNode(packageName) { it.text?.contains(text) == true || it.contentDescription?.contains(text) == true }
        suspend fun awaitContent(title: String, stage: String = title) {
            val reached = withTimeoutOrNull(15_000) {
                while (visibleNode(title, context.packageName) == null) delay(120)
                true
            }
            check(reached == true) {
                val window = runner.uiAutomation.rootInActiveWindow
                "Timed out at $stage; expected $title; active window: ${window?.packageName}, ${window?.className}"
            }
        }
        suspend fun tapNotification(title: String) {
            shell("cmd statusbar expand-notifications")
            var bounds: Rect? = null
            waitUntil(label = "visible notification $title") {
                bounds = visibleNode(title, "com.android.systemui")?.let { row -> Rect().also(row::getBoundsInScreen) }
                bounds?.isEmpty == false
            }
            val target = checkNotNull(bounds)
            shell("input tap ${target.centerX()} ${target.centerY()}")
        }
        val first = chats.createSession(null, "Synthetic foreground generation")
        val second = chats.createSession(null, "Synthetic other conversation")
        val note = notes.createNote(title = "Synthetic exact reminder")
        var blankCollaborationNoteId: String? = null
        var filedNoteId: String? = null
        val previousTemporaryDraft = if (editorCollaboration) chats.getTemporaryDraft(null) else null
        val reminders = container.noteReminders
        val notifications = context.getSystemService(NotificationManager::class.java)
        val id = System.currentTimeMillis() * 1000
        var actualDelay = 0L
        var reminder: NoteReminderEntity? = null
        val base = "https://127.0.0.1:${server.localPort}/v1"
        try {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            if (editorCollaboration) {
                val original = "BEFORE SELECT_THIS AFTER"
                val excerpt = "SELECT_THIS"
                val start = original.indexOf(excerpt)
                val end = start + excerpt.length
                val draft = "KEEP_STANDALONE_DRAFT"
                val standaloneReply = "Standalone saved reply"
                HttpsURLConnection.setDefaultSSLSocketFactory(ssl.socketFactory)
                check(container.apiConfigStore.save(ApiConfig(provider = "custom", apiKey = "synthetic-editor-fixture",
                    model = "synthetic-model", baseUrl = base, trustedBaseUrl = base)))
                notes.updateNote(note.id, note.title, original, null, false)
                chats.saveDraft(ChatDraft(second.id, draft))
                chats.saveTemporaryDraft(null, ChatDraft(0L, "KEEP_TEMPORARY_DRAFT"))
                chats.appendGeneration(second.id, listOf(ChatMessage(id, Role.ASSISTANT, standaloneReply, "08:30")))

                suspend fun find(label: String, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
                    var found: AccessibilityNodeInfo? = null
                    waitUntil(label = label) {
                        found = findVisibleNode(context.packageName, matches)
                        found != null
                    }
                    return requireNotNull(found)
                }
                suspend fun node(label: String) = find(label) { it.text?.toString() == label || it.contentDescription?.toString() == label }
                fun tap(target: AccessibilityNodeInfo) {
                    val bounds = Rect().also(target::getBoundsInScreen)
                    check(!bounds.isEmpty)
                    shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
                }
                suspend fun openComposer(): AccessibilityNodeInfo =
                    find("dialog composer") { it.className?.toString() == "android.widget.EditText" && it.isEditable }
                suspend fun sendPrompt(text: String) {
                    val field = openComposer()
                    check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    })) { "Composer rejected text input: enabled=${field.isEnabled}" }
                    awaitContent(text)
                    tap(find("enabled Send button") {
                        it.isEnabled && it.contentDescription?.toString() == "发送"
                    })
                    awaitContent("确认发送资料")
                }
                fun open(kind: String, key: String) =
                    shell("am start -W -a com.dspro.android.OPEN_LOCAL_CONTENT -d bugu://$kind/$key -n com.dspro.android/.MainActivity")

                open("chat", second.id.toString())
                awaitContent(draft)
                open("note", note.id)
                awaitContent(original)
                val body = find("note body") { it.className?.toString() == "android.widget.EditText" && it.text?.toString() == original }
                check(body.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
                }))
                tap(node("Aa 格式"))
                node("1 级标题")
                tap(node("✦ AI 改选区"))
                awaitContent("已锁定选中片段")
                val header = Rect().also(node("AI 协作")::getBoundsInScreen)
                val composer = Rect().also(openComposer()::getBoundsInScreen)
                val partialHandle = Rect().also(node("Drag handle")::getBoundsInScreen)
                val screenHeight = context.resources.displayMetrics.heightPixels
                check(partialHandle.top in (screenHeight * 0.44f).toInt()..(screenHeight * 0.50f).toInt())
                check(composer.bottom > header.bottom && composer.bottom <= screenHeight)
                tap(node("选择模型"))
                awaitContent("管理连接")
                shell("input keyevent KEYCODE_BACK")
                awaitContent("AI 协作")
                val dragHandle = Rect().also(node("Drag handle")::getBoundsInScreen)
                val x = context.resources.displayMetrics.widthPixels / 2
                shell("input swipe $x ${dragHandle.centerY()} $x ${(screenHeight * 0.13f).toInt()} 550")
                waitUntil(label = "expanded drawer") {
                    val expandedHandle = Rect()
                    visibleNode("Drag handle", context.packageName)?.getBoundsInScreen(expandedHandle)
                    expandedHandle.top in (screenHeight * 0.10f).toInt()..(screenHeight * 0.16f).toInt()
                }
                sendPrompt("Rewrite")
                awaitContent("笔记片段")
                tap(node("发送"))
                waitUntil(label = "first request") { received.size == 1 }
                val created = checkNotNull(chats.getLatestSessionByBoundNoteId(note.id))
                check(created.boundNoteId == note.id && chats.loadSessions().none { it.id == created.id })
                check(received.single().contains(excerpt) && !received.single().contains("BEFORE"))
                check(notes.getNote(note.id)?.content == original)
                check(findVisibleNode(context.packageName) { it.text?.toString() == "替换选中片段" } == null)
                val snapshot = ContextSnapshotService.decodeJson(checkNotNull(chats.loadMessages(created.id).first().contextSnapshot))
                check(snapshot.notes.single().content == excerpt)
                waitUntil(label = "first reply done") { coordinator.active.value == null }
                val reply = chats.loadMessages(created.id).last().text
                tap(node("替换选中片段"))
                awaitContent("已应用 AI 修改")
                val appliedBounds = Rect().also(node("已应用 AI 修改")::getBoundsInScreen)
                val toolsBounds = Rect().also(node("1 级标题")::getBoundsInScreen)
                check(appliedBounds.bottom <= toolsBounds.top) { "AI undo overlaps the expanded toolbar" }
                waitUntil(label = "Room autosave") { notes.getNote(note.id)?.content == original.replace(excerpt, reply) }
                tap(find("AI undo") { it.text?.toString() == "撤销" })
                waitUntil(label = "Room undo") { notes.getNote(note.id)?.content == original }
                tap(node("✦ AI 改选区"))
                awaitContent("chunk-0")
                tap(node("📄 改为关联全文"))
                awaitContent("已关联当前笔记全文")
                sendPrompt("Continue")
                awaitContent("笔记全文")
                tap(node("发送"))
                waitUntil(label = "second request") { received.size == 2 }
                check(received.last().contains(original))
                waitUntil(label = "second reply done") { coordinator.active.value == null }
                tap(node("追加到末尾"))
                waitUntil(label = "Room append") { notes.getNote(note.id)?.content == "$original\n\n$reply" }
                delay(4_500)
                check(visibleNode("已应用 AI 修改", context.packageName) == null)
                check(chats.getDraft(second.id)?.text == draft && chats.getTemporaryDraft(null)?.text == "KEEP_TEMPORARY_DRAFT")
                open("chat", second.id.toString())
                awaitContent(standaloneReply)
                awaitContent(draft)
                open("note", note.id)
                awaitContent(note.title)
                tap(find("reopened note collaboration") { it.text?.toString()?.startsWith("✦ AI ") == true })
                awaitContent("chunk-0")
                tap(find("enabled new topic") { it.isEnabled && it.contentDescription?.toString() == "新开话题" })
                waitUntil(label = "clean replacement topic") {
                    val newest = chats.getLatestSessionByBoundNoteId(note.id)
                    newest != null && newest.id != created.id && chats.loadMessages(newest.id).isEmpty()
                }
                check(chats.findSession(created.id)?.deleted == true && chats.loadMessages(created.id).size == 4)
                check(chats.trashedSessions.first().none { it.id == created.id })
                shell("input keyevent KEYCODE_BACK")
                open("chat", second.id.toString())
                awaitContent(standaloneReply)
                awaitContent(draft)
                val filingButton = find("enabled Save Note button") { button ->
                    button.isClickable && button.isEnabled &&
                        (button.contentDescription?.toString() == "存为新笔记" ||
                            (0 until button.childCount).any {
                                button.getChild(it)?.contentDescription?.toString() == "存为新笔记"
                            })
                }
                check(filingButton.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                waitUntil(label = "new note saved from standalone reply") {
                    filedNoteId = notes.findInProject(standaloneReply, null)?.id
                    filedNoteId != null
                }
                node("返回原对话")
                check(notes.getNote(checkNotNull(filedNoteId))?.content == standaloneReply)
                tap(node("返回原对话"))
                awaitContent(draft)
                val existing = notes.notes.first().map { it.id }.toSet()
                shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10008000 -n com.dspro.android/.MainActivity")
                tap(node("新建笔记"))
                tap(node("✦ AI 协作"))
                check(notes.notes.first().all { it.id in existing })
                sendPrompt("BLANK_NOTE_COLLABORATION")
                tap(node("发送"))
                waitUntil(label = "blank note request") { received.size == 3 }
                val blank = notes.notes.first().single { it.id !in existing }
                blankCollaborationNoteId = blank.id
                val blankChat = checkNotNull(chats.getLatestSessionByBoundNoteId(blank.id))
                check(blank.content.isBlank() && blankChat.boundNoteId == blank.id)
                shell("input keyevent KEYCODE_BACK")
                node("✦ AI 协作")
                waitUntil(label = "background reply completed after drawer dismiss") {
                    chats.loadMessages(blankChat.id).lastOrNull()?.status == MsgStatus.DONE
                }
                check(chats.loadMessages(blankChat.id).last().text.contains("chunk-8"))
                tap(node("✦ AI 协作"))
                awaitContent("chunk-8")
                return@runBlocking "drawer, snapshots, writeback, autosave, undo, standalone filing, reopened history, new topic reset, blank-draft binding and background reply checked"
            }
            runner.startActivitySync(Intent(context, MainActivity::class.java).setAction(AppNotifications.ACTION_OPEN)
                .setData(Uri.parse("bugu://chat/${second.id}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            runner.waitForIdleSync()
            awaitContent(second.title, "open notification destination")
            suspend fun checkRejectedTls(url: String) {
                val before = accepted.get()
                val config = ApiConfig(provider = "custom", apiKey = "synthetic-tls-fixture", model = "synthetic-model",
                    baseUrl = url, trustedBaseUrl = url)
                check(requestConfigError(config) == null)
                val events = withTimeout(16_000) {
                    DeepSeekClient(config).stream(listOf(ChatTurn("user", "synthetic TLS check"))).toList()
                }
                waitUntil { accepted.get() > before }
                check(events.size == 1 && events.single() is StreamEvent.Failure && received.isEmpty()) {
                    "TLS failure must terminate without a decrypted POST"
                }
            }
            checkRejectedTls(base)
            HttpsURLConnection.setDefaultSSLSocketFactory(ssl.socketFactory)
            checkRejectedTls("https://localhost:${server.localPort}/v1")
            check(container.apiConfigStore.save(ApiConfig(provider = "custom", apiKey = "synthetic-foreground-fixture", model = "synthetic-model",
                baseUrl = base, trustedBaseUrl = base)))
            val config = container.loadConfig("custom")
            suspend fun start(messageId: Long) = withContext(Dispatchers.Main) {
                val owner = checkNotNull(coordinator.reserve("custom"))
                val assistant = ChatMessage(messageId, Role.ASSISTANT, "", "08:30", status = MsgStatus.THINKING, attemptId = owner.id)
                chats.appendGeneration(first.id, listOf(assistant))
                val turns = requestContextTurns(listOf(ChatTurn("user", "synthetic question")), null, "project rule", listOf("fixture memory"), "extra rule")
                val request = GenerationRequest(GenerationTarget.of(config), turns, "synthetic question", ThinkingEffort.Auto, null, null, false,
                    outgoingConsent(config, turns, "project rule", listOf("fixture memory"), "extra rule"))
                coordinator.start(owner, first.id, assistant, request, config)
            }
            start(id)
            waitUntil { received.size == 1 && chats.loadMessages(first.id).any { it.status == MsgStatus.STREAMING } }
            check(withContext(Dispatchers.Main) { coordinator.reserve("custom") } == null)
            runner.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
            runner.uiAutomation.executeShellCommand("input keyevent KEYCODE_SLEEP").close()
            waitUntil { coordinator.active.value == null }
            runner.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
            runner.uiAutomation.executeShellCommand("wm dismiss-keyguard").close()
            val done = chats.loadMessages(first.id).single()
            check(done.status == MsgStatus.DONE && done.text.contains("chunk-8") && done.attemptId == null)
            check(chats.loadMessages(second.id).isEmpty() && received.size == 1)
            check(received.single().let { body -> "project rule" in body && "extra rule" in body && "fixture memory" in body })
            val completed = notifications.activeNotifications.single { it.tag == "chat:${first.id}:$id" }
            check(IconCompat.createFromIcon(completed.notification.smallIcon)?.resId == R.drawable.ic_sujian_notification)
            check(IconCompat.createFromIcon(completed.notification.publicVersion.smallIcon)?.resId == R.drawable.ic_sujian_notification)
            shell("am start -W -n com.dspro.android/.MainActivity")
            awaitContent(second.title, "resume original conversation")
            tapNotification("回答已完成")
            awaitContent(first.title)
            var back: Rect? = null
            waitUntil(label = "enabled conversation back arrow") {
                back = findVisibleNode(context.packageName) { button ->
                    button.isEnabled && button.isClickable &&
                        (button.contentDescription?.toString() == "返回原对话" ||
                            (0 until button.childCount).any {
                                button.getChild(it)?.contentDescription?.toString() == "返回原对话"
                            })
                }?.let { row -> Rect().also(row::getBoundsInScreen) }
                back?.isEmpty == false
            }
            val destination = checkNotNull(back)
            shell("input tap ${destination.centerX()} ${destination.centerY()}")
            awaitContent(second.title, "return from completion notification")
            start(id + 1)
            waitUntil { received.size == 2 && chats.loadMessages(first.id).any { it.id == id + 1 && it.text.isNotBlank() } }
            withContext(Dispatchers.Main) { coordinator.stopAndJoin(setOf(first.id)) }
            val cancelled = chats.loadMessages(first.id).single { it.id == id + 1 }
            check(cancelled.status == MsgStatus.STOPPED && cancelled.text.isNotBlank() && cancelled.attemptId == null)
            check(notifications.activeNotifications.none { it.tag == "chat:${first.id}:${id + 1}" })

            check(reminders.canSchedule()) { "Synthetic exact alarm permission not enabled" }
            check(AppNotifications.enabled(context, AppNotifications.REMINDERS)) { "Synthetic notification permission not enabled" }
            val time = ZonedDateTime.now().plusSeconds(70).truncatedTo(ChronoUnit.MINUTES)
            val rule = NoteReminderEntity(UUID.randomUUID().toString(), note.id, true,
                time.hour * 60 + time.minute, 0, time.toLocalDate().toString(), "Synthetic reminder notification", "")
            reminder = rule
            withContext(Dispatchers.Main) { reminders.save(rule) }
            val expected = time.toInstant().toEpochMilli()
            check(reminders.scheduled.value[rule.id] == expected)
            runner.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
            waitUntil(90_000) { notifications.activeNotifications.any { it.tag == "reminder:${rule.id}" } }
            val notification = notifications.activeNotifications.single { it.tag == "reminder:${rule.id}" }
            actualDelay = notification.postTime - expected
            check(actualDelay in 0..30_000)
            check(notes.reminder(rule.id)?.enabled == false && reminders.scheduled.value[rule.id] == null)
            check(notification.notification.contentIntent != null && notification.notification.publicVersion.extras.getCharSequence("android.text") == null)
            check(IconCompat.createFromIcon(notification.notification.smallIcon)?.resId == R.drawable.ic_sujian_notification)
            tapNotification("素笺 · 笔记闹钟")
            awaitContent(note.title)
            "untrusted certificate and wrong hostname rejected before POST; one trusted TLS POST after Home and screen sleep; generation shade tap opens original conversation and back returns to source; cancelled partial without completion notification; exact alarm posted after ${actualDelay} ms and shade tap opens note"
        } finally {
            withContext(Dispatchers.Main) {
                coordinator.stopAndJoin()
                reminder?.let { reminders.delete(it) }
            }
            notifications.cancel("chat:${first.id}:$id", 1)
            reminder?.let { notifications.cancel("reminder:${it.id}", 1) }
            chats.permanentlyDelete(listOf(first.id, second.id))
            if (editorCollaboration) {
                if (previousTemporaryDraft == null) chats.clearTemporaryDraft(null)
                else chats.saveTemporaryDraft(null, previousTemporaryDraft)
                val createdNotes = listOfNotNull(filedNoteId, blankCollaborationNoteId)
                notes.moveNotesToTrash(createdNotes)
                notes.permanentlyDeleteNotes(createdNotes)
            }
            notes.moveNoteToTrash(note.id)
            notes.permanentlyDelete(note.id)
            container.apiConfigStore.clear("custom")
            container.apiConfigStore.save(previousConfig)
            server.close()
            listener.join(800)
            HttpsURLConnection.setDefaultSSLSocketFactory(oldFactory)
            certificate.delete()
        }
    }
}
