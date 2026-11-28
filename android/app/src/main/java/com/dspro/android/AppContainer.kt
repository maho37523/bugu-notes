package com.dspro.android

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.StatFs
import com.dspro.android.media.CapturedMedia
import com.dspro.android.media.asr.AsrModelManager
import com.dspro.android.media.asr.AsrModelState
import com.dspro.android.media.asr.LocalAsrEngine
import com.dspro.android.media.asr.AndroidAsrAudioInput
import com.dspro.android.media.asr.AsrDurationEmaStore
import com.dspro.android.media.asr.CloudAsrEngine
import com.dspro.android.media.asr.UnifiedTranscriptRouter
import com.dspro.android.media.asr.LocalAsrTranscriptProvider
import com.dspro.android.media.asr.LocalTranscriptCache
import com.dspro.android.media.asr.SherpaOnnxAsrBackend
import com.dspro.android.media.asr.StreamingAudioDecoder
import androidx.annotation.MainThread
import com.dspro.android.background.AppNotifications
import com.dspro.android.background.GenerationCoordinator
import com.dspro.android.background.NoteReminderScheduler
import com.dspro.android.data.*
import com.dspro.android.data.apiProviderPresets
import com.dspro.android.data.ApiConfigStore
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.ChatClient
import com.dspro.android.data.chatgpt.AndroidChatGptStore
import com.dspro.android.data.chatgpt.ChatGptAccounts
import com.dspro.android.data.chatgpt.ChatGptClient
import com.dspro.android.data.DeepSeekClient
import com.dspro.android.data.notes.ChatRepository
import com.dspro.android.data.notes.MemoryRepository
import com.dspro.android.data.notes.NotesDatabase
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.ProjectsRepository
import com.dspro.android.data.notes.ContextSnapshotService
import com.dspro.android.data.notes.WorkspaceSearchService
import com.dspro.android.data.notes.WorkspaceHarnessService
import com.dspro.android.data.notes.BackupService
import com.dspro.android.data.notes.MarkdownImportService
import com.dspro.android.ui.AppDarkMode
import com.dspro.android.ui.AppFontStyle
import com.dspro.android.ui.AppThemeConfig
import com.dspro.android.ui.AppThemeStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppContainer(context: Context) {
    private val appearancePreferences = context.getSharedPreferences("bugu_appearance", Context.MODE_PRIVATE)
    private val mutableAppearance = MutableStateFlow(AppThemeConfig(
        style = appearancePreferences.getString("style", null).let { saved ->
            AppThemeStyle.entries.firstOrNull { it.name == saved } ?: AppThemeStyle.WARM_PAPER
        },
        darkMode = appearancePreferences.getString("dark_mode", null).let { saved ->
            AppDarkMode.entries.firstOrNull { it.name == saved } ?: AppDarkMode.SYSTEM
        },
        fontStyle = appearancePreferences.getString("font_style", null).let { saved ->
            AppFontStyle.entries.firstOrNull { it.name == saved } ?: AppFontStyle.WENKAI
        },
    ))
    val appearance: StateFlow<AppThemeConfig> = mutableAppearance.asStateFlow()

    @MainThread
    fun setThemeStyle(style: AppThemeStyle) = saveAppearance(appearance.value.copy(style = style))

    @MainThread
    fun setDarkMode(mode: AppDarkMode) = saveAppearance(appearance.value.copy(darkMode = mode))

    @MainThread
    fun setFontStyle(style: AppFontStyle) = saveAppearance(appearance.value.copy(fontStyle = style))

    private fun saveAppearance(config: AppThemeConfig) {
        if (config == appearance.value) return
        appearancePreferences.edit()
            .putString("style", config.style.name)
            .putString("dark_mode", config.darkMode.name)
            .putString("font_style", config.fontStyle.name)
            .apply()
        mutableAppearance.value = config
    }

    private val database = NotesDatabase.create(context.applicationContext)
    val notesRepository = NotesRepository(database, context.applicationContext.filesDir).also { repo ->
        val cacheDir = context.applicationContext.cacheDir.resolve("asr_transcripts")
        val cache = com.dspro.android.media.asr.LocalTranscriptCache(cacheDir)
        repo.cachedTranscriptLookup = cache::getForCapture
    }
    val projectsRepository = ProjectsRepository(database)
    val chatRepository = ChatRepository(database)
    internal val noteReminders = NoteReminderScheduler(context.applicationContext, notesRepository)
    val memoryRepository = MemoryRepository(database)
    val contextSnapshotService = ContextSnapshotService(notesRepository)
    val workspaceSearchService = WorkspaceSearchService(notesRepository, chatRepository)
    internal val workspaceHarness = WorkspaceHarnessService(notesRepository, workspaceSearchService, chatRepository)
    internal val attachmentRecovery = com.dspro.android.data.notes.AttachmentRecovery(context.applicationContext, database)
    val backupService = BackupService(context.applicationContext, database)
    val markdownImportService = MarkdownImportService(notesRepository)
    val apiConfigStore = ApiConfigStore(context.applicationContext)
    internal val asrModels by lazy {
        AsrModelManager(context.filesDir.resolve("asr_models/sensevoice-2024-07-17"), usableBytes = {
            StatFs(context.filesDir.absolutePath).availableBytes
        })
    }
    internal val cloudAsr by lazy {
        val app = context.applicationContext
        CloudAsrEngine(
            StreamingAudioDecoder(app),
            app.cacheDir.resolve("asr_chunks"),
            AndroidAsrAudioInput(app)::describe,
            durationStore = AsrDurationEmaStore(app),
        )
    }
    @Suppress("DEPRECATION")
    private val asr by lazy {
        val app = context.applicationContext
        val engine = LocalAsrEngine(SherpaOnnxAsrBackend(), StreamingAudioDecoder(app))
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = engine.releaseWhenIdle()
            override fun onTrimMemory(level: Int) = engine.releaseWhenIdle()
        })
        val cache = LocalTranscriptCache(app.cacheDir.resolve("asr_transcripts"))
        val fingerprint = CapturedMedia(app)::transcriptFingerprint
        val local = LocalAsrTranscriptProvider(asrModels, engine, cache, fingerprint)
        UnifiedTranscriptRouter(local, cache, fingerprint, apiConfigStore::loadCloudAsr,
            cloudAsr::transcribe, cloudAsr::clearCheckpoints)
    }
    internal val chaos by lazy {
        val app = context.applicationContext
        val http = com.dspro.android.media.HttpRedirectClient()
        val resolver = com.dspro.android.media.PlatformMediaResolver(http,
            cookieFor = { android.webkit.CookieManager.getInstance().getCookie(it) })
        com.dspro.android.ai.ChaosEngineService(app, database.notesDao(), notesRepository,
            apiConfigStore::loadBackgroundConfig, resolver, com.dspro.android.media.SoftSubtitleFetcher(http),
            com.dspro.android.media.AndroidNativeMediaSlicer(app, http), http, asr, com.dspro.android.media.TranscriptMediaDownloader(app, http))
    }
    internal val generation by lazy {
        AppNotifications.prepare(context.applicationContext)
        GenerationCoordinator(context.applicationContext, chatRepository, ::loadConfig, ::chatClient, workspaceHarness)
    }
    val chatGptAccounts = ChatGptAccounts(AndroidChatGptStore(context.applicationContext))
    private fun catalogKey(config: ApiConfig) = consentDestination(config)
    private val apiModelCatalogs = mutableMapOf<String, List<ApiCatalogModel>>()
    fun decorateConfig(config: ApiConfig): ApiConfig {
        val catalog = apiModelCatalogs[catalogKey(config)]
        val decorated = if (config.provider == "chatgpt") chatGptAccounts.configuration(config).let { cfg ->
            cfg.copy(advertisedThinkingLevels = chatGptAccounts.state.value.accounts.find { it.id == cfg.chatGptAccountId }?.models?.find { it.slug == cfg.model }?.reasoningLevels)
        } else config.copy(
            advertisedThinkingLevels = catalog?.find { it.id == config.model }?.levels,
            modelAvailable = config.provider != "moonshot-cn" || catalog == null || catalog.any { it.id == config.model },
        )
        return decorated.copy(effort = effectiveThinkingEffort(decorated))
    }
    fun loadConfig(provider: String? = null) = decorateConfig(apiConfigStore.load(provider))
    fun invalidateModelCatalog(provider: String) { apiModelCatalogs.keys.removeAll { it.startsWith("$provider|") } }
    fun registryInputs(): AiRegistryInputs = AiRegistryInputs(
        activeProvider = loadConfig().provider,
        loadProvider = { provider, model, account -> decorateConfig(apiConfigStore.load(provider, model, account)) },
        loadPrimary = { loadConfig() },
        loadFast = { decorateConfig(apiConfigStore.loadBackgroundConfig()) },
        chatGptAccounts = chatGptAccounts.state.value.accounts,
        chatGptSecure = chatGptAccounts.state.value.secureStorageAvailable,
        asr = apiConfigStore.loadCloudAsr(),
        asrLocalModelReady = asrModels.state.value is AsrModelState.Ready,
    )

    fun unifiedConnections(): List<UnifiedAiConnection> = AiConnectionRegistry.aggregate(registryInputs())

    fun slotAssignments(): List<SlotAssignment> =
        AiConnectionRegistry.slotAssignments(registryInputs(), unifiedConnections())

    fun unifiedPickerSections(): UnifiedPickerSections =
        AiConnectionRegistry.buildPickerSections(unifiedConnections(), ::composerForConnection)

    suspend fun refreshComposerModels(provider: String, currentProvider: String): List<ComposerConnection> {
        val config = loadConfig(provider)
        if (provider == "chatgpt") chatGptAccounts.refreshModels(config.chatGptAccountId)
        else apiModelCatalogs[catalogKey(config)] = loadApiModelCatalog(config)
        return composerConnections(currentProvider)
    }

    fun composerConnections(currentProvider: String): List<ComposerConnection> =
        unifiedConnections().mapNotNull { composerForConnection(it) }
            .filter { it.models.isNotEmpty() || it.provider == currentProvider }

    suspend fun refreshUnifiedPicker(provider: String, accountId: String): UnifiedPickerSections {
        val config = loadConfig(provider)
        if (provider == "chatgpt") chatGptAccounts.refreshModels(accountId.ifBlank { config.chatGptAccountId })
        else apiModelCatalogs[catalogKey(config)] = loadApiModelCatalog(config)
        return unifiedPickerSections()
    }

    fun composerForConnection(connection: UnifiedAiConnection): ComposerConnection? {
        if (connection.kind == AiConnectionKind.ChatGptSubscription && connection.status != AiConnectionStatus.Ready) {
            return ComposerConnection("chatgpt", connection.displayName, "", emptyList())
        }
        val provider = connection.provider
        val cfg = if (connection.kind == AiConnectionKind.ChatGptSubscription) {
            decorateConfig(apiConfigStore.load("chatgpt", accountOverride = connection.accountId))
        } else {
            decorateConfig(apiConfigStore.load(provider))
        }
        if (!cfg.isConfigured && connection.kind == AiConnectionKind.ApiKey) return null
        val catalog = chatGptAccounts.state.value.accounts.find { it.id == cfg.chatGptAccountId }?.models.orEmpty()
        val models = if (provider == "chatgpt") catalog.map { it.slug to it.displayName }
            else buildList {
                cfg.model.takeIf(String::isNotBlank)?.let { add(it to "主脑 · $it") }
                cfg.fastModel.takeIf { it.isNotBlank() && it != cfg.model }?.let { add(it to "快脑 · $it") }
                addAll(apiModelCatalogs[catalogKey(cfg)]?.map { it.id to it.label }
                    ?: suggestedChatModels(provider).map { it to it })
            }.distinctBy { it.first }
        val label = when (connection.kind) {
            AiConnectionKind.ChatGptSubscription -> connection.displayName
            else -> providerLabel(provider)
        }
        return ComposerConnection(provider, label, cfg.model, models.map { (id, modelLabel) ->
            val stored = decorateConfig(
                if (provider == "chatgpt") apiConfigStore.load(provider, id, cfg.chatGptAccountId)
                else apiConfigStore.load(provider, id),
            )
            val advertised = if (provider == "chatgpt") catalog.find { it.slug == id }?.reasoningLevels else stored.advertisedThinkingLevels
            ComposerModel(id, modelLabel, effectiveThinkingEffort(stored, advertised), supportedThinkingEfforts(provider, id, advertised), stored.thinkingBudget)
        })
    }
    fun chatClient(config: ApiConfig): ChatClient = if (config.provider == "chatgpt") ChatGptClient(chatGptAccounts, config) else DeepSeekClient(config)
}
