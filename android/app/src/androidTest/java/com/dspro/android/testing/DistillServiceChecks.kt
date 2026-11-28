package com.dspro.android.testing

import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import com.dspro.android.distill.UnifiedNotePayload
import com.dspro.android.DsApplication
import com.dspro.android.MainActivity
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.ApiConfigStore
import com.dspro.android.ui.capture.ShareIntakeActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

internal object DistillServiceChecks {
    fun run(runner: Instrumentation): String = runBlocking {
        val context = runner.targetContext
        val app = context.applicationContext as DsApplication
        val token = UUID.randomUUID().toString()
        val first = "前台服务合成分享 第一条 $token"
        val second = "前台服务合成分享 第二条 $token"
        val store = ApiConfigStore(app)
        val firstAccepted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val mainModel = "main-distill-fixture"
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 12_000
            val endpoint = "http://127.0.0.1:${server.localPort}/v1"
            check(store.save(ApiConfig(provider = "ollama", baseUrl = endpoint, trustedBaseUrl = endpoint,
                model = mainModel, fastModel = "fast-fixture", backgroundAiEnabled = true)))
            val activity = runner.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val serverJob = async(Dispatchers.IO) {
                repeat(2) { index ->
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val body = readRequest(socket)
                        check(body.getString("model") == mainModel)
                        check((if (index == 0) first else second) in body.toString())
                        if (index == 0) {
                            firstAccepted.complete(Unit)
                            withTimeout(10_000) { releaseFirst.await() }
                        }
                        val content = """{"s":"合成整理成功。","content":"归档正文 ${if (index == 0) first else second}","tags":[],"todos":[],"send":"合成分享摘要"}"""
                        val message = JSONObject().put("content", content)
                        val choice = JSONObject().put("finish_reason", "stop").put("message", message)
                        val response = "{\"choices\":[$choice]}".toByteArray()
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(response)
                            flush()
                        }
                    }
                }
            }
            val entries = app.container.notesRepository.chaosEntries
            fun share(text: String) = runner.runOnMainSync {
                activity.startActivity(Intent(activity, ShareIntakeActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                })
            }
            try {
                val manager = app.getSystemService(ActivityManager::class.java)
                share(first)
                withTimeout(12_000) { firstAccepted.await() }
                share(second)
                withTimeout(6_000) { entries.first { list -> list.any { it.content == second } } }
                delay(300)
                android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    runner.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME"),
                ).use { it.readBytes() }
                withTimeout(6_000) {
                    while (runner.uiAutomation.rootInActiveWindow?.packageName == context.packageName) delay(50)
                }
                check(manager.distillForeground())
                releaseFirst.complete(Unit)
                withTimeout(12_000) {
                    entries.first { list -> list.count { it.content in setOf("归档正文 $first", "归档正文 $second") && it.distillStatus == "DONE" } == 2 }
                    serverJob.await()
                    while (manager.distillForeground()) delay(50)
                }
            } finally {
                releaseFirst.complete(Unit)
                runner.runOnMainSync { activity.finish() }
                store.clear("ollama")
            }
        }
        "two share intents committed before finish, one foreground queue completed both after Home, both used Main, service stopped"
    }

    fun runLocalVideo(runner: Instrumentation): String = runBlocking {
        runner.waitForIdleSync()
        val app = runner.targetContext.applicationContext as DsApplication
        val notes = app.container.notesRepository
        val fixture = File(app.filesDir, "v080-fixtures/video.mp4")
        check(fixture.isFile)
        val id = UUID.randomUUID().toString()
        val source = File(app.filesDir, "chaos-media/$id.media").also {
            it.parentFile?.mkdirs()
            fixture.copyTo(it)
        }
        val store = ApiConfigStore(app)
        val body = "这是由本地视频生成的完整正文。"
        val title = "完整原始标题"
        val intro = "这是完整导语。"
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 12_000
                val endpoint = "http://127.0.0.1:${server.localPort}/v1"
                check(store.save(ApiConfig(provider = "ollama", baseUrl = endpoint, trustedBaseUrl = endpoint,
                    model = "main-video-fixture", backgroundAiEnabled = true, deepMediaEnabled = true)))
                val request = async(Dispatchers.IO) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val data = readRequest(socket)
                        check(data.getString("model") == "main-video-fixture")
                        val messages = data.getJSONArray("messages")
                        val blocks = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
                        check((0 until blocks.length()).any { index ->
                            blocks.getJSONObject(index).optJSONObject("image_url")?.optString("url")
                                ?.startsWith("data:image/jpeg;base64,") == true
                        }) { "未发送合成视频的推理图片" }
                        val result = JSONObject().put("title", title).put("s", intro + "未完成导语")
                            .put("points", org.json.JSONArray(listOf(body))).put("todos", org.json.JSONArray()).put("send", "")
                        val reply = """{"choices":[{"finish_reason":"stop","message":${JSONObject().put("content", result.toString())}}]}"""
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${reply.toByteArray().size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(reply.toByteArray())
                            flush()
                        }
                    }
                }
                // Empty pre-AI body reproduces the local video entry path.
                notes.createChaosEntry(id, "", "VIDEO", Uri.fromFile(source).toString())
                withTimeout(20_000) {
                    app.container.chaos.runQueuedDistill(id)
                    val note = requireNotNull(notes.getNote(id))
                    check(note.distillStatus == "DONE" && note.title == title && note.summary80 == intro) { note.distillError.orEmpty() }
                    check(body in note.content)
                    val cover = File(requireNotNull(UnifiedNotePayload.storedCoverPath(note.distilledCollagePath, "VIDEO")))
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(cover.path, bounds)
                    check(bounds.outWidth in 1..720)
                    check(app.cacheDir.listFiles().orEmpty().none { it.name.startsWith("distill-") })
                    notes.moveNoteToTrash(id)
                    notes.permanentlyDelete(id)
                    check(notes.getNote(id) == null && !cover.exists() && !source.exists())
                    request.await()
                }
            }
        } finally {
            notes.moveNoteToTrash(id)
            notes.permanentlyDelete(id)
            source.delete()
            store.clear("ollama")
        }
        "local video reached DONE with a full body, complete intro and one original frame; temporary files and deleted note were removed"
    }

    @Suppress("DEPRECATION") // Android reports this application's own services.
    private fun ActivityManager.distillForeground() = getRunningServices(20).any {
        it.foreground && it.service.className == "com.dspro.android.media.DistillForegroundService"
    }

    internal fun readRequest(socket: Socket): JSONObject {
        val input = DataInputStream(socket.getInputStream().buffered())
        @Suppress("DEPRECATION")
        val headers = generateSequence { input.readLine()?.takeIf(String::isNotBlank) }.take(40).toList()
        check(headers.first().startsWith("POST /v1/chat/completions "))
        val size = headers.first { it.startsWith("Content-Length:", ignoreCase = true) }.substringAfter(':').trim().toInt()
        check(size in 1..12_000_000)
        return JSONObject(ByteArray(size).also(input::readFully).toString(Charsets.UTF_8))
    }
}
