package com.longzhousz.ami.data

import android.content.SharedPreferences
import com.longzhousz.ami.core.ModelProvider
import com.longzhousz.ami.core.TranslationModel
import com.longzhousz.ami.core.TranslationModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

data class TranslationModelState(
    val models: List<TranslationModel>,
    val selection: String,
    val automaticUpdates: Boolean = true,
    val updatedAt: Long = 0,
    val refreshing: Boolean = false,
    val error: String? = null,
    val provider: ModelProvider = ModelProvider.DEEPSEEK,
    val chatModel: String = provider.defaultModel,
    val generation: Long = 0,
    val translationRevision: Long = 0,
    internal val updatingKey: Boolean = false,
    // Credential writes invalidate requests immediately. Conversation identity changes only on commit.
    internal val chatGeneration: Long = generation,
    internal val textOnlyChatModels: Set<String> = emptySet(),
) {
    internal val cacheModel: String get() = if (provider == ModelProvider.DEEPSEEK) selection else "${provider.id}|$selection"

    internal val requestRevision: Long get() = maxOf(generation, chatGeneration)

    fun allowsChatTools(model: String = chatModel): Boolean = provider.supportsTools && provider.acceptsModel(model) && model !in textOnlyChatModels

    internal fun sameTranslationConfiguration(other: TranslationModelState) = generation == other.generation && translationRevision == other.translationRevision

    fun resolved() = if (selection.isEmpty()) TranslationModel("", "填写推理接入点 ID") else TranslationModels.resolve(selection, models)

    val summary: String get() =
        when (selection) {
            "" -> "填写推理接入点 ID"
            TranslationModels.AUTO_FLASH -> "自动跟随最新 Flash"
            TranslationModels.AUTO_PRO -> "自动跟随最新 Pro"
            else -> models.find { it.id == selection }?.name ?: selection
        }
}

class TranslationModelCatalog internal constructor(
    private val prefs: SharedPreferences,
    private val keyFor: (ModelProvider) -> String?,
    private val apiFor: (ModelProvider) -> DeepSeekApi,
    private val now: () -> Long,
) {
    internal constructor(
        prefs: SharedPreferences,
        readKey: () -> String?,
        api: DeepSeekApi = DeepSeekHttpApi(),
        now: () -> Long = System::currentTimeMillis,
    ) : this(prefs, { _: ModelProvider -> readKey() }, { api }, now)

    constructor(repository: LibraryRepository) : this(repository.prefs, { repository.modelSecret(it).read() }, { DeepSeekHttpApi(it) }, System::currentTimeMillis)

    companion object {
        internal const val CACHE = "translationModels.cache.v1"
        internal const val UPDATED_AT = "translationModels.updatedAt"
        internal const val SELECTION = "translationModels.selection"
        internal const val AUTO_UPDATE = "translationModels.autoUpdate"
        internal const val PROVIDER = "modelProvider"
        internal const val CHAT_MODEL = "chatModel"

        // Device-local choices, deliberately outside the personal-backup allowlist.
        private const val TEXT_ONLY_CHAT_MODELS = "textOnlyChatModels"
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val RETRY_DELAY = 5 * 60 * 1000L

        internal val preferenceKeys: Set<String> =
            ModelProvider.entries.flatMap { provider -> listOf(SELECTION, AUTO_UPDATE, CHAT_MODEL).map { setting(it, provider) } }.toSet() + PROVIDER

        internal fun setting(
            key: String,
            provider: ModelProvider,
        ): String = if (provider == ModelProvider.DEEPSEEK) key else "${provider.id}.$key"

        // SiliconFlow's old cache mixed chat, image, and embedding models.
        private fun cacheKey(provider: ModelProvider) = setting(if (provider == ModelProvider.SILICONFLOW) "translationModels.chatCache.v2" else CACHE, provider)
    }

    private val requestLocks = ModelProvider.entries.associateWith { Mutex() }
    private val updatingKeys = mutableSetOf<ModelProvider>()
    private val attemptedAt = mutableMapOf<ModelProvider, Long>()
    private val mutableState = MutableStateFlow(load(ModelProvider.fromId(prefs.getString(PROVIDER, null)), 0))
    val state = mutableState.asStateFlow()

    private fun load(
        provider: ModelProvider,
        generation: Long,
    ): TranslationModelState {
        val cached = runCatching { TranslationModels.parse(prefs.getString(cacheKey(provider), "")!!) }.getOrNull()
        val name = setting(SELECTION, provider)
        val selection =
            prefs.getString(name, null)?.takeIf { validSelection(provider, it) }
                ?: if (provider == ModelProvider.DEEPSEEK) TranslationModels.migrate(prefs.getString("model", null)).also { prefs.edit().putString(name, it).apply() } else provider.defaultModel
        val defaults = if (provider == ModelProvider.DEEPSEEK) TranslationModels.defaults else provider.models.map { TranslationModel(it) }
        return TranslationModelState(
            models = cached ?: defaults,
            selection = selection,
            automaticUpdates = provider.supportsModelList && prefs.getBoolean(setting(AUTO_UPDATE, provider), true),
            updatedAt = if (cached == null) 0 else prefs.getLong(setting(UPDATED_AT, provider), 0),
            provider = provider,
            chatModel = prefs.getString(setting(CHAT_MODEL, provider), null)?.takeIf(provider::acceptsModel) ?: provider.defaultModel,
            textOnlyChatModels = prefs.getStringSet(setting(TEXT_ONLY_CHAT_MODELS, provider), emptySet()).orEmpty().toSet(),
            generation = generation,
            updatingKey = provider in updatingKeys,
        )
    }

    private fun validSelection(
        provider: ModelProvider,
        id: String,
    ) = if (provider == ModelProvider.DEEPSEEK) TranslationModels.validSelection(id) else provider.acceptsModel(id)

    @Synchronized
    fun selectProvider(provider: ModelProvider) {
        if (state.value.provider == provider) return
        prefs.edit().putString(PROVIDER, provider.id).apply()
        mutableState.value = load(provider, state.value.requestRevision + 1)
    }

    @Synchronized
    fun selectChatModel(model: String) = selectChatModel(model, state.value.allowsChatTools(model))

    @Synchronized
    fun selectChatModel(
        model: String,
        allowTools: Boolean,
    ) {
        val current = state.value
        require(current.provider.acceptsModel(model)) { "模型 ID 格式不正确" }
        val modeChanged = current.provider.supportsTools && allowTools != current.allowsChatTools(model)
        if (model == current.chatModel && !modeChanged) return
        val edit = prefs.edit().putString(setting(CHAT_MODEL, current.provider), model)
        var textOnly = current.textOnlyChatModels
        if (modeChanged) {
            textOnly = if (allowTools) textOnly - model else textOnly + model
            val key = setting(TEXT_ONLY_CHAT_MODELS, current.provider)
            if (textOnly.isEmpty()) edit.remove(key) else edit.putStringSet(key, textOnly)
        }
        edit.apply()
        mutableState.value = current.copy(chatModel = model, textOnlyChatModels = textOnly, chatGeneration = current.requestRevision + 1)
    }

    @Synchronized
    fun select(value: String) {
        val current = state.value
        require(validSelection(current.provider, value)) { "模型 ID 格式不正确" }
        if (value == TranslationModels.AUTO_FLASH || value == TranslationModels.AUTO_PRO) TranslationModels.resolve(value, current.models)
        prefs.edit().putString(setting(SELECTION, current.provider), value).apply()
        if (value != current.selection) mutableState.value = current.copy(selection = value, translationRevision = current.translationRevision + 1)
    }

    @Synchronized
    fun setAutomaticUpdates(enabled: Boolean) {
        val provider = state.value.provider
        if (!provider.supportsModelList) return
        prefs.edit().putBoolean(setting(AUTO_UPDATE, provider), enabled).apply()
        mutableState.value = state.value.copy(automaticUpdates = enabled)
    }

    @Synchronized
    internal fun restore(values: Map<String, String>) {
        val settings = values.filterKeys { it in preferenceKeys }
        if (settings.isEmpty()) return
        val edit = prefs.edit()
        settings.forEach { (key, value) ->
            BackupSettings.validate(key, value)
            if (key.endsWith(AUTO_UPDATE)) edit.putBoolean(key, value.toBooleanStrict()) else edit.putString(key, value)
        }
        edit.apply()
        val current = state.value
        val provider = settings[PROVIDER]?.let(ModelProvider::fromId) ?: current.provider
        mutableState.value = load(provider, current.requestRevision + 1)
    }

    @Synchronized
    internal fun keyChange(
        provider: ModelProvider,
        writing: Boolean,
        saved: Boolean = false,
    ) {
        if (writing) updatingKeys.add(provider) else updatingKeys.remove(provider)
        attemptedAt.remove(provider)
        val current = state.value
        if (current.provider != provider) return
        val next = current.requestRevision + 1
        mutableState.value = current.copy(generation = next, chatGeneration = if (saved) next else current.chatGeneration, refreshing = false, error = null, updatingKey = writing)
    }

    @Synchronized
    private fun changeIfCurrent(
        origin: TranslationModelState,
        transform: (TranslationModelState) -> TranslationModelState,
    ) {
        if (origin.generation == state.value.generation) mutableState.value = transform(state.value)
    }

    @Synchronized
    private fun refreshDue(
        current: TranslationModelState,
        time: Long,
    ): Boolean {
        val lastAttempt = attemptedAt[current.provider]
        return current.automaticUpdates &&
            !(current.updatedAt > 0 && time >= current.updatedAt && time - current.updatedAt < DAY) &&
            !(lastAttempt != null && time >= lastAttempt && time - lastAttempt < RETRY_DELAY)
    }

    suspend fun refresh(force: Boolean = false): TranslationModelState = refresh(force, state.value)

    internal suspend fun refresh(
        force: Boolean,
        origin: TranslationModelState,
    ): TranslationModelState =
        withContext(Dispatchers.IO) {
            val provider = origin.provider
            if (!provider.supportsModelList || origin.updatingKey) return@withContext origin
            requestLocks.getValue(provider).withLock {
                val time = now()
                val current = state.value
                if (origin.generation != current.generation) return@withLock current
                if (!force && !refreshDue(current, time)) return@withLock current
                try {
                    val key = keyFor(provider)
                    if (key.isNullOrBlank()) {
                        if (force) changeIfCurrent(origin) { it.copy(error = "请先保存 ${provider.displayName} API Key，再更新模型列表") }
                        return@withLock state.value
                    }
                    changeIfCurrent(origin) {
                        attemptedAt[provider] = time
                        it.copy(refreshing = true, error = null)
                    }
                    if (state.value.generation != origin.generation) return@withLock state.value
                    val models = TranslationModels.parse(apiFor(provider).models(key))
                    currentCoroutineContext().ensureActive()
                    if (keyFor(provider) == key) {
                        changeIfCurrent(origin) {
                            val updated = now()
                            prefs
                                .edit()
                                .putString(cacheKey(provider), TranslationModels.encode(models))
                                .putLong(setting(UPDATED_AT, provider), updated)
                                .also { if (provider == ModelProvider.SILICONFLOW) it.remove(setting(CACHE, provider)) }
                                .apply()
                            it.copy(models = models, updatedAt = updated, error = null)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason =
                        when (e) {
                            is java.net.SocketTimeoutException -> "连接超时"
                            is IOException -> "网络暂不可用"
                            else -> "请检查凭据或官方模型目录"
                        }
                    changeIfCurrent(origin) { it.copy(error = "更新失败：$reason。已保留现有预设。") }
                } finally {
                    changeIfCurrent(origin) { it.copy(refreshing = false) }
                }
                state.value
            }
        }
}
