package com.localmind.app.core.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.localmind.app.core.data.provider.ApiKeyCipher
import com.localmind.app.core.data.provider.KeystoreApiKeyCipher
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.model.GenerationParams
import com.localmind.app.core.domain.model.InferenceSource
import com.localmind.app.core.domain.model.RuntimeDefaults
import com.localmind.app.core.domain.model.ThemeMode
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.i18n.AppLanguage
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "localmind_settings",
)

class SettingsRepositoryImpl(
    private val context: Context,
    private val cipher: ApiKeyCipher = KeystoreApiKeyCipher(),
) : SettingsRepository {

    override val settings: Flow<AppSettings> = context.settingsDataStore.data
        .catch { error -> if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw error }
        .map { prefs -> prefs.toSettings() }

    override suspend fun current(): AppSettings = settings.first()

    override suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME] = mode.name }
    }

    override suspend fun setLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    override suspend fun setSystemPrompt(prompt: String) {
        context.settingsDataStore.edit { it[Keys.SYSTEM_PROMPT] = prompt }
    }

    override suspend fun setGenerationParams(params: GenerationParams) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TEMPERATURE] = params.temperature.toFloat()
            prefs[Keys.TOP_P] = params.topP.toFloat()
            prefs[Keys.TOP_K] = params.topK
            prefs[Keys.REPEAT_PENALTY] = params.repeatPenalty.toFloat()
            prefs[Keys.MAX_TOKENS] = params.maxTokens
            prefs[Keys.CONTEXT_LENGTH] = params.contextLength
        }
    }

    override suspend fun setActiveModel(modelId: String?) {
        context.settingsDataStore.edit { prefs ->
            if (modelId == null) {
                prefs.remove(Keys.ACTIVE_MODEL)
            } else {
                prefs[Keys.ACTIVE_MODEL] = modelId
            }
        }
    }

    override suspend fun setInferenceSource(source: InferenceSource) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.INFERENCE_SOURCE] = source.name
        }
    }

    override suspend fun setActiveRemoteModel(providerId: String?, modelId: String?) {
        context.settingsDataStore.edit { prefs ->
            if (providerId == null) {
                prefs.remove(Keys.ACTIVE_PROVIDER_ID)
            } else {
                prefs[Keys.ACTIVE_PROVIDER_ID] = providerId
            }
            if (modelId == null) {
                prefs.remove(Keys.ACTIVE_REMOTE_MODEL_ID)
            } else {
                prefs[Keys.ACTIVE_REMOTE_MODEL_ID] = modelId
            }
        }
    }

    override suspend fun setRemoteThinkingEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.REMOTE_THINKING_ENABLED] = enabled
        }
    }

    override suspend fun setRuntimeDefaults(defaults: RuntimeDefaults) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.THREAD_COUNT] = defaults.threadCount
            prefs[Keys.BATCH_SIZE] = defaults.batchSize
            prefs[Keys.GPU_ENABLED] = defaults.gpuEnabled
            prefs[Keys.LOW_MEMORY] = defaults.lowMemory
        }
    }

    override suspend fun setToolsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.AGENT_TOOLS_ENABLED] = enabled }
    }

    override suspend fun setAgentAutoReadOnly(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.AGENT_AUTO_READ_ONLY] = enabled }
    }

    override suspend fun setWebFetchEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.WEB_FETCH_ENABLED] = enabled }
    }

    override suspend fun setColabSettings(colab: com.localmind.app.core.domain.model.ColabSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.COLAB_ENABLED] = colab.enabled
            prefs[Keys.COLAB_SESSION] = colab.sessionName
            prefs[Keys.COLAB_GPU] = colab.gpu
            prefs[Keys.COLAB_MODEL] = colab.modelId
            prefs[Keys.COLAB_TIMEOUT_SECONDS] = colab.timeoutSeconds
            prefs[Keys.COLAB_DEFAULT_SIZE] = colab.defaultSize
            prefs[Keys.COLAB_DEFAULT_STEPS] = colab.defaultSteps
            prefs[Keys.COLAB_MODEL_FAMILY_HINT] = colab.modelFamilyHint
            prefs[Keys.COLAB_LOCAL_MODELS_JSON] = encodeLocalModels(colab.localModels)
        }
    }

    override suspend fun getColabHfToken(): String {
        val raw = context.settingsDataStore.data.first()[Keys.COLAB_HF_TOKEN_ENC].orEmpty()
        return if (raw.isBlank()) "" else cipher.decrypt(raw)
    }

    override suspend fun setColabHfToken(token: String) {
        val trimmed = token.trim()
        context.settingsDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.COLAB_HF_TOKEN_ENC)
            } else {
                val encrypted = cipher.encrypt(trimmed)
                if (encrypted.isNotBlank()) {
                    prefs[Keys.COLAB_HF_TOKEN_ENC] = encrypted
                }
            }
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val defaults = AppSettings()
        return AppSettings(
            themeMode = this[Keys.THEME]
                ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: defaults.themeMode,
            language = this[Keys.LANGUAGE]
                ?.let { AppLanguage.from(it) }
                ?: defaults.language,
            systemPrompt = this[Keys.SYSTEM_PROMPT] ?: defaults.systemPrompt,
            activeModelId = this[Keys.ACTIVE_MODEL],
            inferenceSource = this[Keys.INFERENCE_SOURCE]
                ?.let { runCatching { InferenceSource.valueOf(it) }.getOrNull() }
                ?: defaults.inferenceSource,
            activeProviderId = this[Keys.ACTIVE_PROVIDER_ID],
            activeRemoteModelId = this[Keys.ACTIVE_REMOTE_MODEL_ID],
            remoteThinkingEnabled = this[Keys.REMOTE_THINKING_ENABLED] ?: defaults.remoteThinkingEnabled,
            toolsEnabled = this[Keys.AGENT_TOOLS_ENABLED] ?: defaults.toolsEnabled,
            agentAutoReadOnly = this[Keys.AGENT_AUTO_READ_ONLY] ?: defaults.agentAutoReadOnly,
            webFetchEnabled = this[Keys.WEB_FETCH_ENABLED] ?: defaults.webFetchEnabled,
            colab = com.localmind.app.core.domain.model.ColabSettings(
                enabled = this[Keys.COLAB_ENABLED] ?: defaults.colab.enabled,
                sessionName = this[Keys.COLAB_SESSION] ?: defaults.colab.sessionName,
                gpu = this[Keys.COLAB_GPU] ?: defaults.colab.gpu,
                modelId = this[Keys.COLAB_MODEL] ?: defaults.colab.modelId,
                timeoutSeconds = this[Keys.COLAB_TIMEOUT_SECONDS] ?: defaults.colab.timeoutSeconds,
                defaultSize = this[Keys.COLAB_DEFAULT_SIZE] ?: defaults.colab.defaultSize,
                defaultSteps = this[Keys.COLAB_DEFAULT_STEPS] ?: defaults.colab.defaultSteps,
                hasHfToken = !this[Keys.COLAB_HF_TOKEN_ENC].isNullOrBlank(),
                modelFamilyHint = this[Keys.COLAB_MODEL_FAMILY_HINT] ?: defaults.colab.modelFamilyHint,
                localModels = decodeLocalModels(this[Keys.COLAB_LOCAL_MODELS_JSON]),
            ),
            generation = GenerationParams(
                temperature = (this[Keys.TEMPERATURE] ?: defaults.generation.temperature.toFloat()).toDouble(),
                topP = (this[Keys.TOP_P] ?: defaults.generation.topP.toFloat()).toDouble(),
                topK = this[Keys.TOP_K] ?: defaults.generation.topK,
                repeatPenalty = (this[Keys.REPEAT_PENALTY] ?: defaults.generation.repeatPenalty.toFloat()).toDouble(),
                maxTokens = this[Keys.MAX_TOKENS] ?: defaults.generation.maxTokens,
                contextLength = this[Keys.CONTEXT_LENGTH] ?: defaults.generation.contextLength,
            ),
            runtime = RuntimeDefaults(
                threadCount = this[Keys.THREAD_COUNT] ?: defaults.runtime.threadCount,
                batchSize = this[Keys.BATCH_SIZE] ?: defaults.runtime.batchSize,
                gpuEnabled = this[Keys.GPU_ENABLED] ?: defaults.runtime.gpuEnabled,
                lowMemory = this[Keys.LOW_MEMORY] ?: defaults.runtime.lowMemory,
            ),
        )
    }

    private fun encodeLocalModels(models: List<com.localmind.app.core.domain.model.ColabLocalModel>): String {
        val quote = com.localmind.app.core.tool.MiniJson::quote
        return buildString {
            append("{\"items\":[")
            models.forEachIndexed { index, m ->
                if (index > 0) append(',')
                append('{')
                append("\"id\":").append(quote(m.id)).append(',')
                append("\"displayName\":").append(quote(m.displayName)).append(',')
                append("\"uriString\":").append(quote(m.uriString)).append(',')
                append("\"sizeBytes\":").append(m.sizeBytes).append(',')
                append("\"remotePath\":").append(quote(m.remotePath)).append(',')
                append("\"familyHint\":").append(quote(m.familyHint)).append(',')
                append("\"importedAt\":").append(m.importedAt)
                append('}')
            }
            append("]}")
        }
    }

    private fun decodeLocalModels(raw: String?): List<com.localmind.app.core.domain.model.ColabLocalModel> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = com.localmind.app.core.tool.MiniJson.parseObject(raw) ?: return emptyList()
        val items = root["items"] as? List<*> ?: return emptyList()
        return items.mapNotNull { entry ->
            val obj = entry as? Map<*, *> ?: return@mapNotNull null
            val id = obj["id"] as? String ?: return@mapNotNull null
            val displayName = obj["displayName"] as? String ?: return@mapNotNull null
            val uriString = obj["uriString"] as? String ?: return@mapNotNull null
            val remotePath = obj["remotePath"] as? String ?: return@mapNotNull null
            val sizeBytes = (obj["sizeBytes"] as? Number)?.toLong() ?: 0L
            val familyHint = (obj["familyHint"] as? String)?.ifBlank { "AUTO" } ?: "AUTO"
            val importedAt = (obj["importedAt"] as? Number)?.toLong() ?: 0L
            com.localmind.app.core.domain.model.ColabLocalModel(
                id = id,
                displayName = displayName,
                uriString = uriString,
                sizeBytes = sizeBytes,
                remotePath = remotePath,
                familyHint = familyHint,
                importedAt = importedAt,
            )
        }
    }

    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("app_language")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val ACTIVE_MODEL = stringPreferencesKey("active_model_id")
        val INFERENCE_SOURCE = stringPreferencesKey("inference_source")
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("active_provider_id")
        val ACTIVE_REMOTE_MODEL_ID = stringPreferencesKey("active_remote_model_id")
        val REMOTE_THINKING_ENABLED = booleanPreferencesKey("remote_thinking_enabled")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_P = floatPreferencesKey("top_p")
        val TOP_K = intPreferencesKey("top_k")
        val REPEAT_PENALTY = floatPreferencesKey("repeat_penalty")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val CONTEXT_LENGTH = intPreferencesKey("context_length")
        val THREAD_COUNT = intPreferencesKey("runtime_thread_count")
        val BATCH_SIZE = intPreferencesKey("runtime_batch_size")
        val GPU_ENABLED = booleanPreferencesKey("runtime_gpu_enabled")
        val LOW_MEMORY = booleanPreferencesKey("runtime_low_memory")
        val AGENT_TOOLS_ENABLED = booleanPreferencesKey("agent_tools_enabled")
        val AGENT_AUTO_READ_ONLY = booleanPreferencesKey("agent_auto_read_only")
        val WEB_FETCH_ENABLED = booleanPreferencesKey("web_fetch_enabled")
        val COLAB_ENABLED = booleanPreferencesKey("colab_enabled")
        val COLAB_SESSION = stringPreferencesKey("colab_session")
        val COLAB_GPU = stringPreferencesKey("colab_gpu")
        val COLAB_MODEL = stringPreferencesKey("colab_model")
        val COLAB_TIMEOUT_SECONDS = intPreferencesKey("colab_timeout_seconds")
        val COLAB_DEFAULT_SIZE = stringPreferencesKey("colab_default_size")
        val COLAB_DEFAULT_STEPS = intPreferencesKey("colab_default_steps")
        val COLAB_HF_TOKEN_ENC = stringPreferencesKey("colab_hf_token_enc")
        val COLAB_MODEL_FAMILY_HINT = stringPreferencesKey("colab_model_family_hint")
        val COLAB_LOCAL_MODELS_JSON = stringPreferencesKey("colab_local_models_json")
    }
}
