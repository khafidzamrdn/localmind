package com.localmind.app.core.domain.repository

import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.model.GenerationParams
import com.localmind.app.core.domain.model.InferenceSource
import com.localmind.app.core.domain.model.RuntimeDefaults
import com.localmind.app.core.domain.model.ThemeMode
import com.localmind.app.core.i18n.AppLanguage
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun current(): AppSettings

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setLanguage(language: AppLanguage)

    suspend fun setSystemPrompt(prompt: String)

    suspend fun setGenerationParams(params: GenerationParams)

    suspend fun setRuntimeDefaults(defaults: RuntimeDefaults)

    suspend fun setActiveModel(modelId: String?)

    suspend fun setInferenceSource(source: InferenceSource)

    suspend fun setActiveRemoteModel(providerId: String?, modelId: String?)

    suspend fun setRemoteThinkingEnabled(enabled: Boolean)

    suspend fun setToolsEnabled(enabled: Boolean)

    suspend fun setAgentAutoReadOnly(enabled: Boolean)

    suspend fun setWebFetchEnabled(enabled: Boolean)

    suspend fun setColabSettings(colab: com.localmind.app.core.domain.model.ColabSettings)

    suspend fun getColabHfToken(): String

    suspend fun setColabHfToken(token: String)
}
