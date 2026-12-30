package com.localmind.app.core.domain.model

import com.localmind.app.core.i18n.AppLanguage

enum class ThemeMode {
    DARK,
    LIGHT,
    SYSTEM,
}

/**
 * Sampling configuration handed to an inference backend. Defaults are
 * deliberately conservative for small local models.
 */
data class GenerationParams(
    val temperature: Double = 0.7,
    val topP: Double = 0.9,
    val topK: Int = 40,
    val repeatPenalty: Double = 1.1,
    val maxTokens: Int = 512,
    val contextLength: Int = 4096,
)

/**
 * Device-wide defaults used when a model has no explicit runtime override.
 * `threadCount = 0` means the app picks a conservative default.
 *
 * [lowMemory] applies a conservative profile for small devices: the context is
 * capped at 2k tokens, the batch at 256 and threads at 4, which keeps the KV
 * cache and compute buffers small at the cost of shorter conversations.
 */
data class RuntimeDefaults(
    val threadCount: Int = 0,
    val batchSize: Int = LocalModel.DEFAULT_BATCH_SIZE,
    val gpuEnabled: Boolean = false,
    val lowMemory: Boolean = false,
)

/** Metadata for a local Text-to-Image checkpoint imported via SAF for upload to Colab. */
data class ColabLocalModel(
    val id: String,
    val displayName: String,
    val uriString: String,
    val sizeBytes: Long,
    val remotePath: String,
    val familyHint: String = "AUTO",
    val importedAt: Long = System.currentTimeMillis(),
)

/** Settings for the opt-in Google Colab text-to-image bridge via Micro Runtime (`google-colab-cli`). */
data class ColabSettings(
    val enabled: Boolean = false,
    val sessionName: String = "localmind-img",
    val gpu: String = "T4",
    val modelId: String = "stabilityai/sdxl-turbo",
    val timeoutSeconds: Int = 240,
    val defaultSize: String = "512x512",
    val defaultSteps: Int = 0,
    val hasHfToken: Boolean = false,
    val modelFamilyHint: String = "AUTO",
    val localModels: List<ColabLocalModel> = emptyList(),
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val generation: GenerationParams = GenerationParams(),
    val runtime: RuntimeDefaults = RuntimeDefaults(),
    val activeModelId: String? = null,
    val inferenceSource: InferenceSource = InferenceSource.LOCAL,
    val activeProviderId: String? = null,
    val activeRemoteModelId: String? = null,
    val remoteThinkingEnabled: Boolean = false,
    /**
     * When true the model is told about the Micro Runtime shell tool (`shell_run`)
     * and may propose Linux commands. Off by default; safety policy applies.
     */
    val toolsEnabled: Boolean = false,
    /**
     * Smart agent policy: read-only commands may run without a tap. Commands
     * that change the system always need explicit approval, and blocked
     * commands never run.
     */
    val agentAutoReadOnly: Boolean = true,
    /** Opt-in web_fetch tool; every request always waits for explicit user approval. */
    val webFetchEnabled: Boolean = false,
    /** Opt-in Google Colab text-to-image bridge via Micro Runtime (`google-colab-cli`). */
    val colab: ColabSettings = ColabSettings(),
) {
    companion object {
        val DEFAULT_SYSTEM_PROMPT = """
            You are LocalMind, an offline AI assistant running on the user's Android device.
            Answer clearly and concisely. Use Markdown for structure and fenced code blocks
            with a language tag for code. Never claim to have executed a tool, read a file,
            or accessed the network unless a tool result was provided in this conversation.
        """.trimIndent()
    }
}
