package com.dspro.android.media.asr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class AsrModelDownloadStateTest {
    @get:Rule val root = TemporaryFolder()
    private val blob = "mock sensevoice model".toByteArray()
    private val model = AsrModelFile("model.int8.onnx", listOf("primary", "backup"),
        blob.size.toLong(), blob.size.toLong(), MessageDigest.getInstance("SHA-256").digest(blob).hex())

    @Test fun insufficientSpaceNeverOpensTheNetwork() = runBlocking {
        val manager = manager(transport { _, _ -> error("network must remain unused") }, MIN_MODEL_FREE_BYTES - 1)
        manager.download()
        assertEquals(AsrModelState.Failed("内部存储空间不足，至少需要 500 MB"), manager.state.value)
    }

    @Test fun commitsAValidated206AndRemovesThePartFile() = runBlocking {
        val part = root.newFile(model.name + ".part").apply { writeBytes(blob.copyOf(6)) }
        val manager = manager(transport { source, offset ->
            assertEquals("primary", source)
            assertEquals(6L, offset)
            assertFalse(root.root.resolve(model.name).exists())
            AsrHttpResponse(206, blob.size - 6L, "bytes 6-${blob.lastIndex}/${blob.size}") to blob.copyOfRange(6, blob.size)
        })
        manager.download()
        assertEquals(AsrModelState.Ready(blob.size.toLong()), manager.state.value)
        assertArrayEquals(blob, root.root.resolve(model.name).readBytes())
        assertFalse(part.exists())
    }

    @Test fun switchesFrom503ToBackupAndRestartsIfRangeIsIgnored() = runBlocking {
        root.newFile(model.name + ".part").writeText("bad")
        val requests = mutableListOf<Pair<String, Long>>()
        val manager = manager(transport { source, offset ->
            requests += source to offset
            if (source == "primary") AsrHttpResponse(503) to byteArrayOf()
            else AsrHttpResponse(200, blob.size.toLong()) to blob
        })
        manager.download()
        assertEquals(listOf("primary" to 3L, "backup" to 3L), requests)
        assertArrayEquals(blob, root.root.resolve(model.name).readBytes())
    }

    @Test fun acceptsThePinnedBackupVariantWithADifferentLengthAndDigest() = runBlocking {
        val alternate = "backup model".toByteArray()
        val alternateHash = MessageDigest.getInstance("SHA-256").digest(alternate).hex()
        root.newFile(model.name + ".part").writeBytes(blob.copyOf(4))
        val requests = mutableListOf<Pair<String, Long>>()
        val manager = manager(transport { source, offset ->
            requests += source to offset
            when {
                source == "primary" -> AsrHttpResponse(503) to byteArrayOf()
                offset == 0L -> AsrHttpResponse(200, alternate.size.toLong()) to alternate
                else -> AsrHttpResponse(206, alternate.size - offset, "bytes $offset-${alternate.lastIndex}/${alternate.size}") to
                    alternate.copyOfRange(offset.toInt(), alternate.size)
            }
        }, entry = model.copy(alternateSha256 = alternateHash))
        manager.download()
        assertEquals(listOf("primary" to 4L, "backup" to 4L, "backup" to 0L), requests)
        assertEquals(AsrModelState.Ready(alternate.size.toLong()), manager.state.value)
        assertArrayEquals(alternate, root.root.resolve(model.name).readBytes())
    }

    @Test fun emptyOrCorruptInputCannotPublishOrOverwriteAnInstalledModel() = runBlocking {
        val target = root.root.resolve(model.name)
        for (bad in listOf(byteArrayOf(), ByteArray(blob.size) { 42 })) {
            val manager = manager(transport { _, _ -> AsrHttpResponse(200, bad.size.toLong()) to bad })
            manager.download()
            assertTrue(manager.state.value is AsrModelState.Failed)
            assertFalse(target.exists())
            target.writeBytes(blob)
            manager.importFiles(listOf(AsrModelImport(model.name) { bad.inputStream() }))
            assertTrue(manager.state.value is AsrModelState.Failed)
            assertArrayEquals(blob, target.readBytes())
            target.delete()
        }
    }

    @Test fun interruptedLengthIsKeptForTheNextAttempt() = runBlocking {
        val manager = manager(transport { _, _ -> AsrHttpResponse(200, blob.size.toLong()) to blob.copyOf(5) })
        manager.download()
        assertTrue(manager.state.value is AsrModelState.Failed)
        assertArrayEquals(blob.copyOf(5), root.root.resolve(model.name + ".part").readBytes())
        assertFalse(root.root.resolve(model.name).exists())
    }

    @Test fun cancellationRestoresInstallStateAndPreservesPartialBytes() = runBlocking {
        val received = CompletableDeferred<Unit>()
        val transport = object : AsrModelTransport {
            override suspend fun <T> get(source: String, offset: Long, consume: suspend (AsrHttpResponse, InputStream) -> T): T {
                received.complete(Unit)
                awaitCancellation()
            }
        }
        val partial = root.newFile(model.name + ".part").apply { writeBytes(blob.copyOf(4)) }
        val manager = manager(transport)
        val job = launch { manager.download() }
        received.await()
        assertTrue(manager.state.value is AsrModelState.Downloading)
        job.cancelAndJoin()
        assertEquals(AsrModelState.NotInstalled, manager.state.value)
        assertArrayEquals(blob.copyOf(4), partial.readBytes())
    }

    @Test fun redirectChainResolvesRelativeTargetsAndKeepsTheRangeRequest() = runBlocking {
        val visited = mutableListOf<String>()
        val statuses = listOf(301, 302, 307, 308, 206)
        val transport = UrlConnectionAsrModelTransport { url ->
            val index = visited.size
            visited += url.path
            object : HttpURLConnection(URL(url.toString())) {
                override fun connect() = Unit
                override fun usingProxy() = false
                override fun disconnect() = Unit
                override fun getResponseCode(): Int {
                    assertEquals("bytes=3-", getRequestProperty("Range"))
                    assertEquals("identity", getRequestProperty("Accept-Encoding"))
                    assertFalse(instanceFollowRedirects)
                    return statuses[index]
                }
                override fun getHeaderField(name: String): String? = when (name.lowercase()) {
                    "location" -> "asset-${index + 1}"
                    "content-range" -> "bytes 3-5/6"
                    "content-length" -> "3"
                    else -> null
                }
                override fun getInputStream(): InputStream = "end".byteInputStream()
            }
        }
        val body = transport.get("https://fixture.test/source/asset-0", 3) { response, input ->
            assertEquals(AsrHttpResponse(206, 3, "bytes 3-5/6"), response)
            input.bufferedReader().readText()
        }
        assertEquals((0..4).map { "/source/asset-$it" }, visited)
        assertEquals("end", body)
    }

    private fun manager(transport: AsrModelTransport, bytes: Long = MIN_MODEL_FREE_BYTES, entry: AsrModelFile = model) =
        AsrModelManager(root.root, transport, listOf(entry), { bytes })

    private fun transport(reply: (String, Long) -> Pair<AsrHttpResponse, ByteArray>) = object : AsrModelTransport {
        override suspend fun <T> get(source: String, offset: Long, consume: suspend (AsrHttpResponse, InputStream) -> T): T {
            val (response, bytes) = reply(source, offset)
            return bytes.inputStream().use { consume(response, it) }
        }
    }
}
