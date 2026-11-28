package com.dspro.android.ai

import com.dspro.android.data.ApiConfig
import com.dspro.android.data.TelegraphicHttpException
import com.dspro.android.data.notes.NoteEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaosTieredDistillTest {
    private val configured = ApiConfig(apiKey = "test-key", model = "deepseek-flash", backgroundAiEnabled = true)

    private fun textNote(content: String) =
        NoteEntity("id", content, content, createdAt = 1, updatedAt = 1, isChaosEntry = true)

    @Test fun shortThoughtSkipsEvenWithoutConfigurationAndMakesZeroRequests() = runBlocking {
        var calls = 0
        val distiller = ChaosDistiller(loadConfig = { error("短念头不应读取连接配置") },
            complete = { _, _, _, _, _, _ -> calls++; error("unexpected request") })
        val result = distiller.distill(textNote(" 东风 ")) { error("不是媒体") }
        assertEquals(ChaosDistillResult.Skipped, result)
        assertEquals(0, calls)
    }

    @Test fun mainModelMustBeUsedForTextDistill() = runBlocking {
        val distiller = ChaosDistiller(loadConfig = { configured.copy(fastModel = "fast-test") },
            complete = { config, _, _, _, _, _ ->
                assertEquals("deepseek-flash", config.model)
                assertEquals("", config.fastModel)
                throw TelegraphicHttpException(429, "限".repeat(50))
            })
        val result = distiller.distill(textNote("长".repeat(15))) { error("不是媒体") }
        assertEquals(ChaosDistillResult.Failed("HTTP 429:" + "限".repeat(27)), result)
    }

    @Test fun screenCaptureCombinesTreeAndSingleImageAndFallsBackToText() = runBlocking {
        val note = textNote("称 20 克咖啡粉\n注入 320 毫升热水")
            .copy(id = "screen-fixture", mediaType = "IMAGE", distilledCollagePath = "/fixture/screen.jpg")
        var config = configured
        val sentImages = mutableListOf<String?>()
        var previews = 0
        val distiller = ChaosDistiller(loadConfig = { config },
            complete = { _, system, input, image, output, lowDetail ->
                assertEquals(DRY_GOODS_SYSTEM, system)
                assertEquals(note.content, input)
                assertEquals(image != null, lowDetail)
                if (image == null) assertEquals(420, output)
                sentImages.add(image)
                """{"s":"水粉比 16:1","points":["称 20 克粉","注入 320 毫升水"],"tags":[],"todos":[],"send":"水粉比 16:1"}"""
            })
        suspend fun distill() = distiller.distill(note) { edge ->
            assertEquals(336, edge)
            previews++
            "single-jpeg"
        }
        val result = distill() as ChaosDistillResult.Done
        assertEquals(2, result.derived.points.size)
        config = configured.copy(provider = "custom", baseUrl = "https://synthetic.example/v1", trustedBaseUrl = "https://synthetic.example/v1")
        assertTrue(distill() is ChaosDistillResult.Done)
        assertEquals(listOf("single-jpeg", null), sentImages)
        assertEquals(1, previews)
    }

    @Test fun restoredOrdinaryPhotoStillUsesOriginalImageDistillation() = runBlocking {
        val photo = textNote("合成相册图片").copy(mediaType = "IMAGE", distilledCollagePath = "/fixture/photo.jpg")
        val distiller = ChaosDistiller(loadConfig = { configured },
            complete = { _, system, input, image, output, lowDetail ->
                assertEquals(DISTILL_SYSTEM, system)
                assertEquals(photo.content, input)
                assertEquals("photo-jpeg", image)
                assertEquals(320, output)
                assertTrue(!lowDetail)
                """{"s":"图片提纯","tags":[],"todos":[],"send":"图片提纯"}"""
            })
        val result = distiller.distill(photo) { edge ->
            assertEquals(768, edge)
            "photo-jpeg"
        }
        assertTrue(result is ChaosDistillResult.Done)
    }

    @Test fun missingConfigurationAndConsentHaveDifferentMessages() = runBlocking {
        val note = textNote("长".repeat(15))
        assertEquals(ChaosDistillResult.Failed("未配置 API Key 或主脑模型"),
            ChaosDistiller({ configured.copy(model = "") }).distill(note) { error("不是媒体") })
        assertEquals(ChaosDistillResult.Failed("未配置 API Key 或主脑模型"),
            ChaosDistiller({ configured.copy(apiKey = "") }).distill(note) { error("不是媒体") })
        assertEquals(ChaosDistillResult.Failed("请在设置中允许后台整理发送内容"),
            ChaosDistiller({ configured.copy(backgroundAiEnabled = false) }).distill(note) { error("不是媒体") })
    }
}
