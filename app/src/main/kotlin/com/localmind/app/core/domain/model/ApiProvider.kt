package com.localmind.app.core.domain.model

import java.util.UUID

/** Which inference backend handles chat generation. */
enum class InferenceSource {
    LOCAL,
    REMOTE,
}

/** Wire protocol spoken by a remote LLM API provider. */
enum class ProviderProtocol(val label: String) {
    OPENAI_COMPATIBLE("OpenAI-compatible"),
    ANTHROPIC("Anthropic"),
}

/**
 * Configuration for a remote LLM API provider.
 *
 * [apiKey] is held in memory here and encrypted at rest by the provider repository.
 * Never log or include [apiKey] in error messages.
 */
data class ApiProvider(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE,
    val models: List<String> = emptyList(),
    val defaultModelId: String? = null,
    val enabled: Boolean = true,
) {
    val normalizedBaseUrl: String get() = normalizeBaseUrl(baseUrl)

    val hasApiKey: Boolean get() = apiKey.isNotBlank()

    /** Safe display hint showing at most the last 4 characters of the key. */
    fun maskedApiKey(): String {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) return "No key"
        if (trimmed.length <= 6) return "•".repeat(trimmed.length)
        return "••••${trimmed.takeLast(4)}"
    }

    /** Model IDs available for selection, deduplicated while preserving order. */
    fun selectableModels(): List<String> {
        val ordered = LinkedHashSet<String>()
        defaultModelId?.trim()?.takeIf { it.isNotEmpty() }?.let { ordered += it }
        models.map { it.trim() }.filter { it.isNotEmpty() }.forEach { ordered += it }
        return ordered.toList()
    }
}

/** Common provider presets to speed up setup. */
data class ApiProviderPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val protocol: ProviderProtocol,
    val suggestedModels: List<String>,
    val note: String,
) {
    companion object {
        val ALL: List<ApiProviderPreset> = listOf(
            ApiProviderPreset(
                id = "openai",
                name = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf("gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini"),
                note = "Uses Bearer API key and /chat/completions.",
            ),
            ApiProviderPreset(
                id = "gemini",
                name = "Gemini",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
                note = "Uses Google AI Studio OpenAI-compatible endpoint.",
            ),
            ApiProviderPreset(
                id = "openrouter",
                name = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf(
                    "google/gemini-2.5-flash",
                    "openai/gpt-4.1-mini",
                    "anthropic/claude-sonnet-4",
                ),
                note = "Single API key for multiple model providers.",
            ),
            ApiProviderPreset(
                id = "anthropic",
                name = "Anthropic",
                baseUrl = "https://api.anthropic.com/v1",
                protocol = ProviderProtocol.ANTHROPIC,
                suggestedModels = listOf("claude-sonnet-4-20250514", "claude-3-5-haiku-20241022"),
                note = "Uses native /messages endpoint with x-api-key header.",
            ),
            ApiProviderPreset(
                id = "groq",
                name = "Groq",
                baseUrl = "https://api.groq.com/openai/v1",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant"),
                note = "Fast OpenAI-compatible inference endpoint.",
            ),
            ApiProviderPreset(
                id = "deepseek",
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf("deepseek-chat", "deepseek-reasoner"),
                note = "OpenAI-compatible endpoint with reasoning support.",
            ),
            ApiProviderPreset(
                id = "vikey",
                name = "Vikey",
                baseUrl = "https://api.vikey.ai/v1",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf(
                    "vikey/agent-gpt",
                    "vikey/agent-coding",
                    "vikey/agent-mocin",
                    "anthropic/claude-sonnet-5.5",
                    "openai/gpt-6-luna",
                    "deepseek/deepseek-v4.1-flash",
                ),
                note = "Single API key for pay-as-you-go models and Vikey Auto routing.",
            ),
            ApiProviderPreset(
                id = "vikey-plan",
                name = "Vikey Plan",
                baseUrl = "https://api-plan.vikey.ai/v1",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = listOf(
                    "vikey/plan",
                    "qwen/qwen4-35b-a3b-uncensored",
                    "deepseek/deepseek-v4.1-flash",
                    "vikey/deepseek-v4.1-flash-uncensored",
                ),
                note = "Monthly Vikey Token Plan endpoint using vikey/plan and bonus models.",
            ),
            ApiProviderPreset(
                id = "custom",
                name = "Custom",
                baseUrl = "",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                suggestedModels = emptyList(),
                note = "Any OpenAI-compatible or Anthropic-compatible endpoint (including Ollama / LM Studio).",
            ),
        )
    }
}

/** Strips whitespace and trailing slashes (and accidental endpoint suffixes). */
fun normalizeBaseUrl(raw: String): String {
    var url = raw.trim().trimEnd('/')
    for (suffix in listOf("/chat/completions", "/messages", "/models")) {
        if (url.endsWith(suffix, ignoreCase = true)) {
            url = url.dropLast(suffix.length).trimEnd('/')
        }
    }
    return url
}
