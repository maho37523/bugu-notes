package com.dspro.android.testing

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.ThinkingEffort
import com.dspro.android.data.ApiConfigStore
import com.dspro.android.data.chatgpt.*
import java.io.File
import java.net.Socket
import java.net.URI
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject

/** Framework-only runner: installed solely by the guarded disposable-AVD script. No JUnit dependency. */
class ChatGptInstrumentation : Instrumentation() {
    private var syntheticAvd = ""
    private var workspaceData = false
    private var mediaSlice = false
    private var asrAudioDecode = false
    private var distillService = false
    private var unifiedVideo = false
    private var refinementUi = false
    private var attachmentEditor: String? = null
    private var seedUi = false
    private var backgroundFeatures = false
    private var editorCollaboration = false
    private var runtimeBehavior = false
    private var runtimeBehaviorPhase = ""
    private var remoteAudioProbe = false
    private var remoteShareUrl = ""
    private var remoteProbePhase = "short"
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        syntheticAvd = arguments?.getString("synthetic_avd").orEmpty()
        workspaceData = arguments?.getString("workspace_data") == "true"
        mediaSlice = arguments?.getString("media_slice") == "true"
        asrAudioDecode = arguments?.getString("asr_audio_decode") == "true"
        distillService = arguments?.getString("distill_service") == "true"
        unifiedVideo = arguments?.getString("unified_video") == "true"
        refinementUi = arguments?.getString("refinement_ui") == "true"
        attachmentEditor = arguments?.getString("attachment_editor")
        seedUi = arguments?.getString("seed_ui") == "true"
        backgroundFeatures = arguments?.getString("background_features") == "true"
        editorCollaboration = arguments?.getString("editor_collaboration") == "true"
        runtimeBehavior = arguments?.getString("runtime_behavior") == "true"
        runtimeBehaviorPhase = arguments?.getString("runtime_behavior_phase").orEmpty()
        remoteAudioProbe = arguments?.getString("remote_audio_probe") == "true"
        remoteShareUrl = arguments?.getString("share_url").orEmpty().ifBlank {
            "https://v.douyin.com/PWI-8sSSm1Q/"
        }
        remoteProbePhase = arguments?.getString("probe_phase").orEmpty().ifBlank { "short" }
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            if (remoteAudioProbe) {
                try {
                    result.putString("stream", "PASS: remote audio extract; ${RemoteAudioExtractChecks.run(this, remoteShareUrl, remoteProbePhase)}")
                    finish(Activity.RESULT_OK, result)
                } catch (failure: Throwable) {
                    result.putString("stream", "FAIL: remote audio extract; ${failure.stackTraceToString()}")
                    finish(Activity.RESULT_CANCELED, result)
                }
                return
            }
            check(Build.HARDWARE in setOf("ranchu", "goldfish") && syntheticAvd.startsWith("BuguSmoke"))
            if (runtimeBehavior) {
                val details = RuntimeBehaviorChecks.run(this, runtimeBehaviorPhase)
                result.putString("stream", "PASS: Android runtime behavior; $details")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (asrAudioDecode) {
                try {
                    result.putString("stream", "PASS: Android ASR decode; ${AsrAudioDecodeChecks.run(this)}")
                    finish(Activity.RESULT_OK, result)
                } catch (failure: Throwable) {
                    result.putString("stream", "FAIL: Android ASR decode; ${failure.stackTraceToString()}")
                    finish(Activity.RESULT_CANCELED, result)
                }
                return
            }
            if (distillService || unifiedVideo) {
                val label = if (unifiedVideo) "local video persistence" else "distill foreground service"
                try {
                    val details = if (unifiedVideo) DistillServiceChecks.runLocalVideo(this) else DistillServiceChecks.run(this)
                    result.putString("stream", "PASS: Android $label; $details")
                    finish(Activity.RESULT_OK, result)
                } catch (failure: Throwable) {
                    result.putString("stream", "FAIL: Android $label; ${failure.stackTraceToString()}")
                    finish(Activity.RESULT_CANCELED, result)
                }
                return
            }
            if (mediaSlice) {
                try {
                    result.putString("stream", "PASS: Android native media slicing; ${MediaSlicerChecks.run(this)}")
                    finish(Activity.RESULT_OK, result)
                } catch (failure: Throwable) {
                    result.putString("stream", "FAIL: Android native media slicing; ${failure.stackTraceToString()}")
                    finish(Activity.RESULT_CANCELED, result)
                }
                return
            }
            if (backgroundFeatures || editorCollaboration) {
                val label = if (editorCollaboration) "Android editor collaboration" else "Android background features"
                try {
                    result.putString("stream", "PASS: $label; ${BackgroundFeatureChecks.run(this, editorCollaboration)}")
                    finish(Activity.RESULT_OK, result)
                } catch (failure: Throwable) {
                    result.putString("stream", "FAIL: $label; ${failure.stackTraceToString()}")
                    finish(Activity.RESULT_CANCELED, result)
                }
                return
            }
            attachmentEditor?.let { mode ->
                try {
                    val details = AttachmentEditorChecks.run(this, baseline = mode == "baseline")
                    result.putString("stream", "PASS: Android attachment editor; $details")
                } catch (error: Throwable) {
                    result.putString("stream", "FAIL: synthetic attachment editor; ${error.stackTraceToString()}")
                    finish(Activity.RESULT_CANCELED, result)
                    return
                }
                finish(Activity.RESULT_OK, result)
                return
            }
            if (refinementUi) {
                try { RefinementChecks.run(this) }
                catch (error: Throwable) { android.util.Log.e("BuguV062Test", "Synthetic input assertion failed", error); throw error }
                result.putString("stream", "PASS: v062 native continuous input, selection, composition, undo and exact source; 400-paragraph decoration ${RefinementChecks.longLayoutMillis} ms, incremental edit ${RefinementChecks.longEditMillis} ms")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (workspaceData) {
                workspaceFiles()
                ChatAttachmentChecks.run(this)
                result.putString("stream", "PASS: Android workspace attachment import/export/backup and source protection; chat capacity, stale owner, failed persistence and extraction cleanup")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (seedUi) {
                seedComposerFixture()
                result.putString("stream", "PASS: synthetic composer fixture seeded; never send inference")
                finish(Activity.RESULT_OK, result)
                return
            }
            loopback()
            crypto()
            secureStore()
            result.putString("stream", "PASS: Android loopback callback, RS256 validation and actual encrypted-store isolation")
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            val label = when {
                runtimeBehavior -> "Android runtime behavior"
                else -> "Android ChatGPT isolated instrumentation; no credentials logged"
            }
            val detail = if (runtimeBehavior) error.stackTraceToString() else label
            result.putString("stream", "FAIL: $label; $detail")
            finish(Activity.RESULT_CANCELED, result)
        }
    }
    private fun workspaceFiles() = kotlinx.coroutines.runBlocking {
        val fixtureId = "workspace-fixture-${UUID.randomUUID()}"
        val root = File(targetContext.cacheDir, fixtureId).apply { check(mkdirs()) }
        val shared = File(targetContext.filesDir, "attachments").apply { check(mkdirs() || isDirectory) }
        val source = File(shared, "$fixtureId.txt").apply { writeText("RAW SYNTHETIC FILE 123\n") }
        val imageSource = File(shared, "$fixtureId.png")
        android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888).let { bitmap ->
            bitmap.eraseColor(android.graphics.Color.GREEN)
            imageSource.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) }
            bitmap.recycle()
        }
        val individual = File(shared,"$fixtureId-exported.txt")
        val output = File(shared, "$fixtureId.zip")
        val backup = File(shared, "$fixtureId-backup.zip")
        val fixtureContext = object : android.content.ContextWrapper(targetContext) { override fun getFilesDir(): File = root }
        val database = androidx.room.Room.inMemoryDatabaseBuilder(targetContext, com.dspro.android.data.notes.NotesDatabase::class.java).build()
        try {
            val notes = com.dspro.android.data.notes.NotesRepository(database)
            val files = com.dspro.android.data.notes.NoteAttachmentFiles(fixtureContext, notes)
            val note = notes.createNote(title = "Synthetic attachments")
            fun uri(file: File) = androidx.core.content.FileProvider.getUriForFile(targetContext, "${targetContext.packageName}.attachments", file)
            val row = files.import(note.id, uri(source))
            check(row.size == source.length() && files.file(row).readBytes().contentEquals(source.readBytes()))
            val copies = File(root, "attachments")
            val absent = File(shared, "$fixtureId-missing.txt")
            check(runCatching {
                files.importIfCurrent(note.id, uri(absent), { true }) { error("Missing source was accepted") }
            }.exceptionOrNull() is java.io.FileNotFoundException)
            check(notes.noteAttachments(note.id).first() == listOf(row) && copies.list().orEmpty().size == 1)
            for (validChecks in 0..2) {
                var calls = 0
                check(files.importIfCurrent(note.id, uri(source), { calls++ < validChecks }) {
                    error("An expired request inserted its reference")
                } == null)
                check(notes.noteAttachments(note.id).first() == listOf(row))
                check(copies.list().orEmpty().size == 1)
            }
            coroutineScope {
                launch {
                    var calls = 0
                    files.importIfCurrent(note.id, uri(source), {
                        if (++calls == 2) cancel()
                        true
                    }) { error("A cancelled request inserted its reference") }
                }.join()
            }
            check(notes.noteAttachments(note.id).first() == listOf(row) && copies.list().orEmpty().size == 1)
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_fixture_attachment BEFORE INSERT ON attachments BEGIN SELECT RAISE(ABORT,'fixture'); END"
            )
            try {
                check(runCatching {
                    files.importIfCurrent(note.id, uri(source), { true }) { error("A failed write inserted its reference") }
                }.exceptionOrNull() is android.database.sqlite.SQLiteException)
                check(notes.noteAttachments(note.id).first() == listOf(row) && copies.list().orEmpty().size == 1)
            } finally {
                database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_fixture_attachment")
            }
            files.exportFile(row,uri(individual))
            check(individual.readBytes().contentEquals(source.readBytes()))
            val imageNote = notes.createNote(title="Synthetic image")
            val imageRow = files.import(imageNote.id,uri(imageSource))
            check(imageRow.mime=="image/png" && files.file(imageRow).readBytes().contentEquals(imageSource.readBytes()))
            val decoded=android.graphics.BitmapFactory.decodeFile(files.file(imageRow).path)
            check(decoded.width==8 && decoded.height==8 && decoded.getPixel(0,0)==android.graphics.Color.GREEN)
            decoded.recycle()
            val reference = com.dspro.android.data.notes.NoteAttachmentFiles.reference(row)
            val sized = "![合成图 {bugu-width=55%}](attachment:${row.id})"
            val literal = "```markdown\n![示例 {bugu-width=40%}](attachment:example)\n```"
            val layout = "$reference\n$sized\n$literal"
            notes.updateNote(note.id,note.title,layout,null,false)
            notes.saveVersion(note.id,layout,"正式","manual")
            notes.updateNote(note.id,note.title,"current without attachment",null,false)
            val copy = notes.copyNote(note.id)
            val rows = notes.noteAttachments(copy.id).first()
            check(rows.size == 1 && rows.single().id != row.id)
            val historical = notes.revisions(copy.id).single().content
            files.export(copy.id, historical, uri(output))
            val entries = java.util.zip.ZipInputStream(output.inputStream()).use { input ->
                val result = mutableMapOf<String,ByteArray>()
                while (true) { val entry = input.nextEntry ?: break; result[entry.name] = input.readBytes(); input.closeEntry() }
                result
            }
            check(entries.getValue("note.md").toString(Charsets.UTF_8).contains("attachments/"))
            check(entries.filterKeys { it.startsWith("attachments/") }.values.single().contentEquals(source.readBytes()))
            val exported = entries.getValue("note.md").toString(Charsets.UTF_8)
            check(exported.lineSequence().take(2).all { "attachment:" !in it && "bugu-width" !in it })
            check(exported.endsWith(literal))
            check(historical.contains("{bugu-width=55%}](attachment:${rows.single().id})"))
            val backupService = com.dspro.android.data.notes.BackupService(fixtureContext,database)
            backupService.exportTo(uri(backup))
            backupService.restore(uri(backup))
            val restored = notes.noteAttachments(copy.id).first().single()
            check(files.file(restored).readBytes().contentEquals(source.readBytes()))
            check(source.readText() == "RAW SYNTHETIC FILE 123\n")
            check(notes.revisions(copy.id).single().content == historical)
        } finally {
            database.close()
            source.delete(); imageSource.delete(); individual.delete(); output.delete(); backup.delete(); root.deleteRecursively()
        }
    }

    private fun seedComposerFixture() {
        val store = AndroidChatGptStore(targetContext)
        val original = store.load()
        check(original.accounts.isEmpty())
        val id = "composer-fixture-account"
        store.save(ChatGptSnapshot(original.hostId.ifBlank { "urn:uuid:${UUID.randomUUID()}" }, listOf(
            ChatGptCredential(id, "测试账号", "fixture-client", "fixture-subject", "private-fixture@example.invalid",
                idToken = "synthetic-not-a-token", accessToken = "synthetic-never-send", scopes = setOf(CHATGPT_PLAN_SCOPE),
                expiresAt = System.currentTimeMillis() + 86_400_000, welcomed = true,
                models = listOf(ChatGptModel("fixture-fast", "测试快速模型", listOf("low", "medium", "high")),
                    ChatGptModel("fixture-deep", "测试深思模型", listOf("high", "xhigh", "max")))))))
        val api = ApiConfigStore(targetContext)
        for ((provider, model, base) in listOf(
            Triple("deepseek", "deepseek-flash", "https://api.deepseek.com"),
            Triple("openai", "gpt-5.4-mini", "https://api.openai.com/v1"),
            Triple("anthropic", "claude-sonnet-5-5", "https://api.anthropic.com/v1"),
            Triple("aliyun", "qwen3.8-max", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
            Triple("custom", "fixture-custom", "https://fixture.invalid/v1"),
        )) check(api.save(ApiConfig(provider = provider, model = model, baseUrl = base, apiKey = "synthetic-never-send", effort = ThinkingEffort.Auto, trustedBaseUrl = base)))
        check(api.save(ApiConfig(provider = "chatgpt", model = "fixture-fast", baseUrl = CHATGPT_RESOURCE, chatGptAccountId = id, effort = ThinkingEffort.Medium)))
    }
    private fun loopback() {
        OAuthAttempt("urn:uuid:${UUID.randomUUID()}").use { attempt ->
            val uri = URI(attempt.redirectUri)
            check(uri.host == "127.0.0.1")
            val pending = FutureTask { attempt.awaitCallback() }
            val thread = Thread(pending).apply { start() }
            fun request(state: String): String = Socket(uri.host, uri.port).use { socket ->
                socket.soTimeout = 3000
                val path = uri.path + "?" + encodeForm(mapOf("state" to state, "code" to "fixture-code", "client_id" to "fixture-client"))
                socket.getOutputStream().write("GET $path HTTP/1.1\r\nHost: 127.0.0.1:${uri.port}\r\n\r\n".toByteArray())
                socket.getInputStream().bufferedReader().readLine()
            }
            try {
                check(request("wrong-state").contains("400"))
                check(!pending.isDone)
                check(request(attempt.state).contains("200"))
                val code = pending.get(3, TimeUnit.SECONDS)
                check(code.clientId == "fixture-client" && code.code == "fixture-code")
            } finally { attempt.close(); pending.cancel(true); thread.join(3000) }
        }
    }
    private fun crypto() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val pub = pair.public as RSAPublicKey
        val jwks = JSONObject().put("keys", JSONArray().put(JSONObject().put("kid", "test").put("kty", "RSA")
            .put("n", b64(pub.modulus.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())).put("e", b64(pub.publicExponent.toByteArray()))))
        val now = System.currentTimeMillis() / 1000
        val body = b64(JSONObject().put("alg", "RS256").put("kid", "test").toString().toByteArray()) + "." +
            b64(JSONObject().put("iss", CHATGPT_ISSUER).put("aud", "test-client").put("sub", "test-subject")
                .put("nonce", "test-nonce").put("iat", now).put("exp", now + 60).toString().toByteArray())
        val signature = Signature.getInstance("SHA256withRSA").apply { initSign(pair.private); update(body.toByteArray()) }.sign()
        val token = body + "." + b64(signature)
        check(verifyChatGptIdToken(token, jwks, "test-client", "test-nonce").subject == "test-subject")
        check(runCatching { verifyChatGptIdToken(token, jwks, "test-client", "wrong-nonce") }.isFailure)
    }
    private fun secureStore() {
        val context = targetContext
        val store = AndroidChatGptStore(context)
        val original = store.load()
        // Refuse existing authorizations even in an emulator. The host guard is an additional check.
        check(original.accounts.isEmpty())
        val apiBefore = ApiConfigStore(context).load("openai")
        val marker = "fixture-${UUID.randomUUID()}"
        val hostId = original.hostId.ifBlank { "urn:uuid:${UUID.randomUUID()}" }
        val account = ChatGptCredential("fixture-id", "Fixture", "fixture-client", "fixture-subject", "fixture@example.invalid",
            idToken = marker + "-identity", accessToken = marker + "-access", refreshToken = marker + "-refresh",
            scopes = setOf(CHATGPT_PLAN_SCOPE), expiresAt = System.currentTimeMillis() + 60_000)
        try {
            val value = ChatGptSnapshot(hostId, listOf(account))
            store.save(value)
            check(store.load() == value)
            val xml = File(context.applicationInfo.dataDir, "shared_prefs/ds_chatgpt_secure.xml").readText()
            check(marker !in xml && "fixture-subject" !in xml)
            check(ApiConfigStore(context).load("openai") == apiBefore)
        } finally { store.save(original.copy(hostId = hostId)) }
    }
}
