package com.dspro.android.media.asr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest

internal const val MIN_MODEL_FREE_BYTES = 500_000_000L
internal const val MODEL_REQUIRED_MESSAGE = "需先下载离线语音模型"

internal sealed interface AsrModelState {
    data object NotInstalled : AsrModelState
    data class Downloading(val bytes: Long, val total: Long) : AsrModelState
    data object Importing : AsrModelState
    data class Ready(val bytes: Long) : AsrModelState
    data class Failed(val reason: String) : AsrModelState
}

internal data class AsrModelFile(
    val name: String,
    val sources: List<String>,
    val estimatedBytes: Long,
    val expectedBytes: Long? = null,
    val sha256: String? = null,
    val alternateSha256: String? = null,
) {
    val maxBytes: Long get() = expectedBytes ?: Long.MAX_VALUE
    fun acceptsSize(bytes: Long): Boolean =
        bytes in 1..maxBytes && (expectedBytes == null || bytes == expectedBytes || alternateSha256 != null)
}

internal data class AsrModelImport(val name: String, val open: () -> InputStream)

internal class AsrModelManager(
    private val modelDir: File,
    private val transport: AsrModelTransport = UrlConnectionAsrModelTransport(),
    private val files: List<AsrModelFile> = SENSE_VOICE_FILES,
    private val usableBytes: () -> Long,
) {
    private val fileLock = Mutex()
    private val mutableState = MutableStateFlow(installedState())
    val state = mutableState.asStateFlow()

    suspend fun <T> withInstalledModel(action: suspend (File) -> T): T? {
        if (installedState() !is AsrModelState.Ready) return null
        return fileLock.withLock {
            if (installedState() is AsrModelState.Ready) action(modelDir) else null
        }
    }

    fun reportStartFailure() {
        if (mutableState.value !is AsrModelState.Downloading && mutableState.value !is AsrModelState.Importing) {
            mutableState.value = AsrModelState.Failed("系统未允许启动后台下载，请重试")
        }
    }

    suspend fun download() = withContext(Dispatchers.IO) {
        fileLock.withLock {
            updateInstallation("下载失败，请重试") {
                if (installedState() is AsrModelState.Ready) return@updateInstallation
                prepareDirectory()
                check(usableBytes() >= MIN_MODEL_FREE_BYTES) { "内部存储空间不足，至少需要 500 MB" }
                val totals = files.associateWith { it.estimatedBytes }.toMutableMap()
                val sizes = files.associateWith { entry ->
                    if (installed(entry)) modelDir.resolve(entry.name).length()
                    else partial(entry).length().coerceAtMost(entry.maxBytes)
                }.toMutableMap()
                fun progress() {
                    val bytes = sizes.values.sum()
                    mutableState.value = AsrModelState.Downloading(bytes, maxOf(bytes, totals.values.sum()))
                }
                progress()
                for (entry in files.filterNot(::installed)) {
                    downloadFile(entry) { bytes, total ->
                        if (total != null) totals[entry] = total
                        sizes[entry] = bytes
                        progress()
                    }
                }
            }
        }
    }

    suspend fun importFiles(selection: List<AsrModelImport>) = withContext(Dispatchers.IO) {
        fileLock.withLock {
            updateInstallation("无法导入所选模型文件") {
                mutableState.value = AsrModelState.Importing
                prepareDirectory()
                require(selection.isNotEmpty() && selection.map { it.name }.distinct().size == selection.size) {
                    "请分别选择三个指定文件"
                }
                val staged = mutableListOf<Pair<AsrModelFile, File>>()
                try {
                    for (selected in selection) {
                        val entry = files.find { it.name == selected.name }
                            ?: error("请选择 model.int8.onnx、tokens.txt 或 silero_vad.onnx")
                        val file = modelDir.resolve("${entry.name}.import")
                        staged += entry to file
                        selected.open().use { copy(it, file, append = false, limit = entry.maxBytes) {} }
                        verify(entry, file)
                    }
                    currentCoroutineContext().ensureActive()
                    for ((entry, file) in staged) publish(entry, file)
                } finally {
                    staged.forEach { (_, file) -> file.delete() }
                }
            }
        }
    }

    suspend fun delete() = withContext(Dispatchers.IO) {
        fileLock.withLock {
            updateInstallation("无法删除模型文件") {
                for (entry in files) {
                    for (file in listOf(modelDir.resolve(entry.name), partial(entry), modelDir.resolve("${entry.name}.import"))) {
                        check(!file.exists() || file.delete()) { "无法删除模型文件" }
                    }
                }
            }
        }
    }

    private suspend fun updateInstallation(fallback: String, action: suspend () -> Unit) {
        try {
            action()
            mutableState.value = installedState()
        } catch (cancelled: CancellationException) {
            mutableState.value = installedState()
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = AsrModelState.Failed(when (error) {
                is SocketTimeoutException -> "模型下载超时，请检查网络后重试"
                is UnknownHostException -> "无法连接模型下载站点"
                is IllegalStateException, is IllegalArgumentException, is ModelDownloadError -> error.message ?: fallback
                else -> fallback
            })
        }
    }

    private fun prepareDirectory() {
        check(modelDir.isDirectory || modelDir.mkdirs()) { "无法创建离线模型目录" }
    }

    private suspend fun downloadFile(entry: AsrModelFile, onProgress: (Long, Long?) -> Unit) {
        val part = partial(entry)
        // A process may have stopped after writing the final byte and before publishing.
        if (entry.sha256 != null && part.length() == entry.expectedBytes) {
            try {
                verify(entry, part)
                publish(entry, part)
                onProgress(entry.expectedBytes, entry.expectedBytes)
                return
            } catch (_: ModelDownloadError) {
                part.delete()
            }
        }

        var failure: Exception? = null
        for (source in entry.sources) {
            try {
                val resumed = part.length() > 0
                transfer(entry, part, source, onProgress)
                try {
                    verify(entry, part)
                } catch (error: ModelDownloadError) {
                    part.delete()
                    if (!resumed) throw error
                    // A previous attempt may have used a different authorized release of this file.
                    transfer(entry, part, source, onProgress)
                    try {
                        verify(entry, part)
                    } catch (invalid: ModelDownloadError) {
                        part.delete()
                        throw invalid
                    }
                }
                publish(entry, part)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                failure = error
            }
        }
        throw failure ?: ModelDownloadError("模型下载地址不可用")
    }

    private suspend fun transfer(entry: AsrModelFile, part: File, source: String, onProgress: (Long, Long?) -> Unit) {
        var offset = part.length()
        while (true) {
            val next = transport.get(source, offset) { response, input ->
                when {
                    response.status == 416 && offset > 0 -> {
                        if (response.range == "bytes */$offset" && entry.acceptsSize(offset)) {
                            return@get null
                        }
                        check(part.delete()) { "无法重置模型下载文件" }
                        return@get 0L
                    }
                    response.status == 206 -> {
                        val match = response.range?.let(CONTENT_RANGE::matchEntire)
                            ?: throw ModelDownloadError("模型下载的续传范围无效")
                        val start = match.groupValues[1].toLongOrNull()
                        val end = match.groupValues[2].toLongOrNull()
                        val total = match.groupValues[3].toLongOrNull()
                        if (start != offset || end == null || total == null || end < offset || end >= total ||
                            !entry.acceptsSize(total) ||
                            response.length?.let { it != end - offset + 1 } == true) {
                            throw ModelDownloadError("模型下载的续传范围无效")
                        }
                        receive(input, part, offset, end + 1, total, onProgress)
                        if (end + 1 == total) null else end + 1
                    }
                    response.status == 200 -> {
                        val total = response.length ?: entry.expectedBytes.takeIf { entry.alternateSha256 == null }
                        if (total != null && !entry.acceptsSize(total)) {
                            throw ModelDownloadError("模型下载的文件大小无效")
                        }
                        receive(input, part, 0, total, total, onProgress, entry.maxBytes)
                        null
                    }
                    else -> throw ModelDownloadError("模型服务返回 HTTP ${response.status}")
                }
            }
            if (next == null) return
            offset = next
        }
    }

    private suspend fun receive(
        input: InputStream, part: File, offset: Long, expected: Long?, total: Long?,
        onProgress: (Long, Long?) -> Unit, limit: Long = checkNotNull(expected),
    ) {
        onProgress(offset, total)
        val size = copy(input, part, append = offset > 0, limit = limit) { onProgress(it, total) }
        if (expected != null && size != expected) throw ModelDownloadError("模型下载不完整，可断点重试")
    }

    private suspend fun copy(
        input: InputStream, destination: File, append: Boolean, limit: Long, onProgress: (Long) -> Unit,
    ): Long {
        var size = if (append) destination.length() else 0L
        val context = currentCoroutineContext()
        java.io.FileOutputStream(destination, append).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count > limit - size) throw ModelDownloadError("模型文件超过预期大小")
                output.write(buffer, 0, count)
                size += count
                onProgress(size)
            }
            output.fd.sync()
        }
        return size
    }

    private suspend fun verify(entry: AsrModelFile, file: File) {
        if (!entry.acceptsSize(file.length())) {
            throw ModelDownloadError("${entry.name} 为空或大小不符")
        }
        entry.sha256?.let { expected ->
            val digest = MessageDigest.getInstance("SHA-256")
            val context = currentCoroutineContext()
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().hex()
            val primary = actual == expected && (entry.expectedBytes == null || file.length() == entry.expectedBytes)
            if (!primary && actual != entry.alternateSha256) throw ModelDownloadError("${entry.name} 校验失败")
        }
    }

    private fun publish(entry: AsrModelFile, file: File) {
        check(file.renameTo(modelDir.resolve(entry.name))) { "无法保存 ${entry.name}" }
    }

    private fun partial(entry: AsrModelFile) = modelDir.resolve("${entry.name}.part")

    private fun installed(entry: AsrModelFile): Boolean {
        val file = modelDir.resolve(entry.name)
        return file.isFile && entry.acceptsSize(file.length())
    }

    private fun installedState(): AsrModelState = if (files.all(::installed)) {
        AsrModelState.Ready(files.sumOf { modelDir.resolve(it.name).length() })
    } else AsrModelState.NotInstalled
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

private class ModelDownloadError(message: String) : IOException(message)
private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""")
private const val MODEL_REPO = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main"
private fun modelSources(name: String) = listOf(
    "https://hf-mirror.com/$MODEL_REPO/$name",
    "https://huggingface.co/$MODEL_REPO/$name",
)

private val SENSE_VOICE_FILES = listOf(
    AsrModelFile("model.int8.onnx", modelSources("model.int8.onnx"), 239_233_841, 239_233_841,
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
    AsrModelFile("tokens.txt", modelSources("tokens.txt"), 315_894, 315_894,
        "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
    AsrModelFile("silero_vad.onnx", listOf(
        "https://hf-mirror.com/csukuangfj/vad/resolve/main/silero_vad.onnx",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
    ), 1_807_522, 1_807_522, "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28",
        alternateSha256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
)
