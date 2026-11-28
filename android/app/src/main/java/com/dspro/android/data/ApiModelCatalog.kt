package com.dspro.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class ApiCatalogModel(val id: String, val label: String, val levels: List<String>?)
internal fun parseApiCatalogModels(provider: String, json: String): List<ApiCatalogModel> {
    val root = JSONObject(json)
    val gemini = provider == "gemini"
    val data = if (gemini) root.getJSONArray("models") else root.getJSONArray("data")
    require(data.length() <= 10000) { "模型目录过大" }
    return (0 until data.length()).mapNotNull { index ->
        val row = data.getJSONObject(index)
        val id = if (gemini) {
            val methods = row.optJSONArray("supportedGenerationMethods") ?: return@mapNotNull null
            if ((0 until methods.length()).none { methods.optString(it) == "generateContent" }) return@mapNotNull null
            val name = row.optString("name")
            if (!name.startsWith("models/") || !validGeminiModel(name)) return@mapNotNull null
            name.removePrefix("models/")
        } else row.getString("id")
        if (id.isBlank() || id.length > 200 || id.any { it.isWhitespace() || it.isISOControl() } || row.optString("lifecycle") == "retired") return@mapNotNull null
        if (provider == "moonshot-cn" && id !in moonshotModels || provider == "mimo" && id !in mimoTextModels) return@mapNotNull null
        val levels = when (provider) {
            "deepseek" -> row.optJSONObject("effort")?.optJSONArray("supported_levels")?.let { a ->
                val off = if (id in setOf("deepseek-flash", "deepseek-v4-pro")) listOf("none") else emptyList()
                off + (0 until a.length()).map { a.getString(it) }
            }
            "anthropic" -> row.optJSONObject("capabilities")?.let { capabilities ->
                val effort = capabilities.optJSONObject("effort")
                val adaptive = capabilities.optJSONObject("thinking")?.optJSONObject("types")?.optJSONObject("adaptive")?.optBoolean("supported") == true
                if (effort != null && (adaptive || supportsThinkingBudget(provider, id))) listOf("low", "medium", "high", "xhigh", "max").filter { effort.optJSONObject(it)?.optBoolean("supported") == true } else null
            }
            else -> null
        }
        val label = if (gemini) row.optString("displayName") else row.optString("display_name").ifBlank { row.optString("name") }
        ApiCatalogModel(id, label.ifBlank { id }, levels)
    }.distinctBy { it.id }
}
internal fun parseApiModelCatalog(json: String): List<String> = parseApiCatalogModels("openai", json).map { it.id }

/** Explicit refresh only; bounded/paginated, no inference and no credential-bearing redirects. */
internal suspend fun loadApiModelCatalog(
    config: ApiConfig,
    openConnection: (URL) -> HttpURLConnection = ::openApiConnection,
): List<ApiCatalogModel> = withContext(Dispatchers.IO) {
    require(apiPreset(config.provider) != null) { "此服务商未提供 API 模型目录" }
    require(config.secureStorageAvailable && config.hasCredentials) { "请先配置安全可用的 API Key" }
    requestDestinationError(config)?.let { error(it) }
    val result = mutableListOf<ApiCatalogModel>()
    var cursor: String? = null
    val seen = mutableSetOf<String>()
    do {
        val query = when (config.protocol) {
            ApiProtocol.CLAUDE_MESSAGES -> "?limit=1000" + cursor?.let { "&after_id=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            ApiProtocol.GEMINI_NATIVE -> "?pageSize=1000" + cursor?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            else -> ""
        }
        val connection = openConnection(URL("${config.apiBase}/models$query"))
        val json = try {
            connection.apply {
                requestMethod = "GET"; instanceFollowRedirects = false; useCaches = false
                connectTimeout = 15000; readTimeout = 15000
                applyApiHeaders(config)
            }
            val status = connection.responseCode
            require(status == 200) { when (status) {
                401 -> "API Key 无效（401）"
                403 -> "此账号无权读取模型目录（403）"
                404, 405 -> "此地址未提供 /models 目录（HTTP $status），请填写模型 ID"
                429 -> "模型目录请求受限（429）"
                else -> "模型目录读取失败（HTTP $status）"
            } }
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 2 * 1024 * 1024) { "模型目录过大" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }
        } finally { connection.disconnect() }
        result.addAll(parseApiCatalogModels(config.provider, json))
        require(result.size <= 10000) { "模型目录过大，读取未完成" }
        val root = JSONObject(json)
        cursor = when (config.protocol) {
            ApiProtocol.CLAUDE_MESSAGES -> if (root.optBoolean("has_more")) root.getString("last_id") else null
            ApiProtocol.GEMINI_NATIVE -> (root.opt("nextPageToken") as? String)?.takeIf { it.isNotBlank() }
            else -> null
        }
        if (cursor != null) require(cursor.isNotBlank() && seen.size < 50 && seen.add(cursor)) { "模型目录分页无效" }
    } while (cursor != null)
    result.distinctBy { it.id }
}
