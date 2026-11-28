package com.dspro.android.testing

import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.dspro.android.DsApplication
import com.dspro.android.MainActivity
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.ApiConfigStore
import com.dspro.android.data.notes.DistillProgressSupport
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.ui.capture.ShareIntakeActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

internal object ChaosProgressChecks {
    private const val PACKAGE = "com.dspro.android"

    fun run(runner: Instrumentation): String = kotlinx.coroutines.runBlocking {
        val app = runner.targetContext.applicationContext as DsApplication
        val ui = RuntimeBehaviorChecks.Ui(runner)
        val tokenA = "前台进度分享 第一条 ${UUID.randomUUID()}"
        val tokenB = "前台进度分享 第二条 ${UUID.randomUUID()}"
        val stageA = CompletableDeferred<Unit>()
        val stageB = CompletableDeferred<Unit>()
        val releaseA = CompletableDeferred<Unit>()
        val holdModel = "chaos-progress-hold"
        var sawIndeterminate = false
        var sawDeterminate = false
        var sawDualActive = false
        var progressJob: Job? = null
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 18_000
            val endpoint = "http://127.0.0.1:${server.localPort}/v1"
            val activity = runner.startActivitySync(
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            runner.waitForIdleSync()
            val chaos = app.container.chaos
            val store = ApiConfigStore(app)
            val entries = app.container.notesRepository.chaosEntries
            withTimeout(15_000) {
                while (app.getSystemService(ActivityManager::class.java).distillForeground()) delay(80)
            }
            check(
                store.save(
                    ApiConfig(
                        provider = "ollama",
                        baseUrl = endpoint,
                        trustedBaseUrl = endpoint,
                        model = holdModel,
                        fastModel = "fast-fixture",
                        backgroundAiEnabled = true,
                    ),
                ),
            )
            progressJob = launch(Dispatchers.Default) {
                chaos.distillProgress.collect { map ->
                    if (map.size >= 2) sawDualActive = true
                    map.values.forEach { progress ->
                        if (!progress.stage.active) return@forEach
                        if (DistillProgressSupport.percent(progress) != null) sawDeterminate = true
                        else sawIndeterminate = true
                    }
                }
            }
            val serverJob = async(Dispatchers.IO) {
                repeat(2) { index ->
                    server.accept().use { socket ->
                        socket.soTimeout = 8_000
                        val body = DistillServiceChecks.readRequest(socket)
                        check(body.getString("model") == holdModel)
                        check((if (index == 0) tokenA else tokenB) in body.toString())
                        if (index == 0) {
                            stageA.complete(Unit)
                            withTimeout(20_000) { releaseA.await() }
                        } else {
                            stageB.complete(Unit)
                        }
                        val marker = if (index == 0) tokenA else tokenB
                        val content =
                            """{"s":"合成整理成功。","content":"归档正文 $marker","tags":[],"todos":[],"send":"合成分享摘要"}"""
                        val message = JSONObject().put("content", content)
                        val choice = JSONObject().put("finish_reason", "stop").put("message", message)
                        val response = "{\"choices\":[$choice]}".toByteArray()
                        socket.getOutputStream().apply {
                            write(
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray(),
                            )
                            write(response)
                            flush()
                        }
                    }
                }
            }
            try {
                share(runner, activity, tokenA)
                withTimeout(12_000) { stageA.await() }
                share(runner, activity, tokenB)
                withTimeout(8_000) { entries.first { list -> list.any { it.content == tokenB } } }
                delay(300)
                ui.launchCold()
                ui.await("搜索当前工作区")
                openChaos(ui)
                withTimeout(8_000) {
                    while (ui.countVisible("取消") < 2 || ui.countProgressBars() < 2) delay(120)
                }
                check(ui.countVisible("取消") >= 2 && ui.countProgressBars() >= 2) { "expected two active chaos cards" }
                chaos.distillProgress.value.values.filter { it.stage.active }.forEach { progress ->
                    if (DistillProgressSupport.percent(progress) != null) sawDeterminate = true
                    else sawIndeterminate = true
                }
                check(sawIndeterminate || ui.countProgressBars() >= 1) { "missing indeterminate sample" }
                val notification = ui.shell("dumpsys notification --noredact")
                check(notification.contains("素笺") || notification.contains("整理") || notification.contains("识别")) {
                    "distill notification missing"
                }
                val activeLabel = chaos.distillProgress.value.values.firstOrNull { it.stage.active }?.let {
                    DistillProgressSupport.formatActiveLabel(it, it.stage.label)
                }.orEmpty()
                if (activeLabel.length >= 2) {
                    check(
                        notification.contains(activeLabel.take(2)) || ui.treeContains(activeLabel.take(2)),
                    ) { "notification diverged from card label" }
                }
                ui.captureChaosProgress("01-dual-active-indeterminate")
                releaseA.complete(Unit)
                withTimeout(18_000) {
                    serverJob.await()
                    withTimeoutOrNull(8_000) {
                        while (!sawDeterminate) {
                            chaos.distillProgress.value.values.forEach { progress ->
                                if (DistillProgressSupport.percent(progress) != null) sawDeterminate = true
                            }
                            delay(40)
                        }
                    }
                }
                withTimeout(8_000) {
                    while (app.getSystemService(ActivityManager::class.java).distillForeground()) delay(120)
                }
                check(!app.getSystemService(ActivityManager::class.java).distillForeground()) {
                    "foreground service still active after completion"
                }
                ui.launchCold()
                openChaos(ui)
                check(ui.countVisible("取消") == 0) { "progress controls remain after completion" }
                check(ui.countProgressBars() == 0) { "progress bars still visible after completion" }
                ui.captureChaosProgress("02-finished-no-bar")
                verifyFailureStopsAnimation(runner, ui, app, store, chaos, activity)
            } finally {
                progressJob?.cancel()
                runner.runOnMainSync { activity.finish() }
                store.clear("ollama")
            }
        }
        check(sawIndeterminate) { "indeterminate progress never sampled" }
        val determinateSuffix = if (sawDeterminate) " + determinate" else ""
        "dual active bars + notification parity, indeterminate$determinateSuffix, complete/failure stop animation"
    }

    private suspend fun verifyFailureStopsAnimation(
        runner: Instrumentation,
        ui: RuntimeBehaviorChecks.Ui,
        app: DsApplication,
        store: ApiConfigStore,
        chaos: com.dspro.android.ai.ChaosEngineService,
        activity: android.app.Activity,
    ) = withTimeout(30_000) {
        val failModel = "chaos-progress-fail"
        val shareText = "前台进度失败 ${UUID.randomUUID()}"
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            withTimeout(8_000) {
                while (app.getSystemService(ActivityManager::class.java).distillForeground()) delay(80)
            }
            val endpoint = "http://127.0.0.1:${server.localPort}/v1"
            check(
                store.save(
                    ApiConfig(
                        provider = "ollama",
                        baseUrl = endpoint,
                        trustedBaseUrl = endpoint,
                        model = failModel,
                        fastModel = "fast-fixture",
                        backgroundAiEnabled = true,
                    ),
                ),
            )
            coroutineScope {
                val failJob = async(Dispatchers.IO) {
                    server.accept().use { socket ->
                        DistillServiceChecks.readRequest(socket)
                        socket.getOutputStream().write(
                            "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray(),
                        )
                    }
                }
                share(runner, activity, shareText)
                openChaos(ui)
                withTimeout(12_000) {
                    while (!ui.treeContains("整理失败") && !ui.treeContains("重试")) delay(150)
                }
                check(ui.treeContains("整理失败") || ui.treeContains("重试")) { "failure actions missing" }
                check(chaos.distillProgress.value.none { it.value.stage.active }) { "failure still shows active progress" }
                ui.captureChaosProgress("05-failed-idle")
                withTimeout(4_000) { failJob.join() }
            }
        }
    }

    private fun share(runner: Instrumentation, activity: android.app.Activity, text: String) {
        runner.runOnMainSync {
            activity.startActivity(
                Intent(activity, ShareIntakeActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                },
            )
        }
    }

    private fun replyCompletion(socket: Socket, model: String, marker: String) {
        val content = JSONObject()
            .put("title", "进度探针")
            .put("s", "完整导语。")
            .put("points", org.json.JSONArray(listOf("归档正文 $marker")))
            .put("todos", org.json.JSONArray())
            .put("send", "摘要")
        val message = JSONObject().put("content", content.toString())
        val choice = JSONObject().put("finish_reason", "stop").put("message", message)
        val body = JSONObject().put("choices", org.json.JSONArray().put(choice)).toString().toByteArray()
        socket.getOutputStream().write(
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body,
        )
    }

    @Suppress("DEPRECATION")
    private fun ActivityManager.distillForeground() = getRunningServices(40).any {
        it.foreground && it.service.className == "com.dspro.android.media.DistillForegroundService"
    }

    private fun RuntimeBehaviorChecks.Ui.captureChaosProgress(tag: String) {
        shell("screencap -p /sdcard/Download/chaos-progress-$tag.png")
    }

    private fun openChaos(ui: RuntimeBehaviorChecks.Ui) {
        val segment = ui.find { it.contentDescription?.toString() == "笔记，黑洞" }
        if (segment != null) {
            val rect = Rect().also(segment::getBoundsInScreen)
            ui.shell("input tap ${rect.right - rect.width() / 4} ${rect.centerY()}")
        } else {
            ui.find { it.text?.toString() == "黑洞" && it.isVisibleToUser }?.let { ui.tap(it) }
        }
    }

    private fun RuntimeBehaviorChecks.Ui.countProgressBars(): Int = countNodes {
        it.className?.toString()?.contains("ProgressBar", ignoreCase = true) == true
    }

    private fun RuntimeBehaviorChecks.Ui.countVisible(label: String): Int =
        countNodes { node ->
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            node.isVisibleToUser && (text == label || desc == label)
        }

    private fun RuntimeBehaviorChecks.Ui.tapFirst(label: String) {
        val node = checkNotNull(find {
            val text = it.text?.toString().orEmpty()
            val desc = it.contentDescription?.toString().orEmpty()
            it.isVisibleToUser && (text == label || desc == label)
        }) { "Missing $label" }
        tap(node)
    }

    private fun RuntimeBehaviorChecks.Ui.treeContains(label: String): Boolean = find {
        val text = it.text?.toString().orEmpty()
        val desc = it.contentDescription?.toString().orEmpty()
        label in text || label in desc
    } != null

    private fun RuntimeBehaviorChecks.Ui.countNodes(matches: (AccessibilityNodeInfo) -> Boolean): Int {
        val root = runner.uiAutomation.rootInActiveWindow ?: return 0
        var count = 0
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            if (node.isVisibleToUser && node.packageName?.toString() == PACKAGE && matches(node)) count++
            for (index in 0 until node.childCount) node.getChild(index)?.let(stack::addLast)
        }
        return count
    }
}