package com.localmind.app.core.inference.remote

import com.localmind.app.core.domain.model.ChatMessage
import com.localmind.app.core.domain.model.GenerationParams
import com.localmind.app.core.domain.model.MessageRole
import com.localmind.app.core.domain.model.ProviderProtocol
import com.localmind.app.core.inference.TokenUsage
import com.localmind.app.core.tool.MiniJson

/** Parsed delta from a single SSE or non-streaming chat completion payload. */
data class ParsedStreamChunk(
    val content: String? = null,
    val reasoning: String? = null,
    val error: String? = null,
    val usage: TokenUsage? = null,
    val done: Boolean = false,
)

/**
 * Pure-Kotlin request builders and response parsers for OpenAI-compatible and
 * Anthropic Messages HTTP APIs. Built on [MiniJson] so it requires no extra
 * dependencies and is directly unit-testable on the JVM.
 */
object RemoteApiPayloads {

    fun buildChatRequestBody(
        protocol: ProviderProtocol,
        modelId: String,
        messages: List<ChatMessage>,
        systemPrompt: String,
        params: GenerationParams,
        stream: Boolean = true,
    ): String = when (protocol) {
        ProviderProtocol.OPENAI_COMPATIBLE -> buildOpenAiChatRequest(
            modelId = modelId,
            messages = messages,
            systemPrompt = systemPrompt,
            params = params,
            stream = stream,
        )
        ProviderProtocol.ANTHROPIC -> buildAnthropicChatRequest(
            modelId = modelId,
            messages = messages,
            systemPrompt = systemPrompt,
            params = params,
            stream = stream,
        )
    }

    fun buildOpenAiChatRequest(
        modelId: String,
        messages: List<ChatMessage>,
        systemPrompt: String,
        params: GenerationParams,
        stream: Boolean = true,
    ): String {
        val wireMessages = mutableListOf<Pair<String, String>>()
        val trimmedSystem = systemPrompt.trim()
        if (trimmedSystem.isNotEmpty()) {
            wireMessages += "system" to trimmedSystem
        }
        messages.forEach { msg ->
            if (msg.content.isBlank()) return@forEach
            val role = when (msg.role) {
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
                MessageRole.SYSTEM -> "system"
                // LocalMind uses a text-based tool protocol instead of native tool_call_id.
                MessageRole.TOOL -> "user"
            }
            wireMessages += role to msg.content
        }

        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"model\":").append(MiniJson.quote(modelId))
        sb.append(",\"stream\":").append(stream)
        sb.append(",\"temperature\":").append(params.temperature.coerceIn(0.0, 2.0))
        sb.append(",\"top_p\":").append(params.topP.coerceIn(0.01, 1.0))
        sb.append(",\"max_tokens\":").append(params.maxTokens.coerceAtLeast(1))
        sb.append(",\"messages\":[")
        wireMessages.forEachIndexed { index, (role, content) ->
            if (index > 0) sb.append(',')
            sb.append("{\"role\":").append(MiniJson.quote(role))
            sb.append(",\"content\":").append(MiniJson.quote(content))
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    fun buildAnthropicChatRequest(
        modelId: String,
        messages: List<ChatMessage>,
        systemPrompt: String,
        params: GenerationParams,
        stream: Boolean = true,
    ): String {
        val systemParts = mutableListOf<String>()
        if (systemPrompt.isNotBlank()) systemParts += systemPrompt.trim()

        // Anthropic requires strictly alternating user/assistant messages; merge consecutive same-role entries.
        val merged = mutableListOf<Pair<String, StringBuilder>>()
        messages.forEach { msg ->
            if (msg.content.isBlank()) return@forEach
            if (msg.role == MessageRole.SYSTEM) {
                systemParts += msg.content.trim()
                return@forEach
            }
            val role = when (msg.role) {
                MessageRole.ASSISTANT -> "assistant"
                MessageRole.USER, MessageRole.TOOL, MessageRole.SYSTEM -> "user"
            }
            val last = merged.lastOrNull()
            if (last != null && last.first == role) {
                last.second.append("\n\n").append(msg.content)
            } else {
                merged += role to StringBuilder(msg.content)
            }
        }
        if (merged.isNotEmpty() && merged.first().first != "user") {
            merged.add(0, "user" to StringBuilder("Continue."))
        }

        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"model\":").append(MiniJson.quote(modelId))
        sb.append(",\"stream\":").append(stream)
        sb.append(",\"max_tokens\":").append(params.maxTokens.coerceAtLeast(1))
        sb.append(",\"temperature\":").append(params.temperature.coerceIn(0.0, 1.0))
        if (systemParts.isNotEmpty()) {
            sb.append(",\"system\":").append(MiniJson.quote(systemParts.joinToString("\n\n")))
        }
        sb.append(",\"messages\":[")
        merged.forEachIndexed { index, (role, content) ->
            if (index > 0) sb.append(',')
            sb.append("{\"role\":").append(MiniJson.quote(role))
            sb.append(",\"content\":").append(MiniJson.quote(content.toString()))
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    /** Parses `GET /models` responses for both OpenAI-compatible and Anthropic APIs. */
    fun parseModelsResponse(body: String): List<String> {
        val root = MiniJson.parseObject(body) ?: return emptyList()
        val data = root["data"] as? List<*> ?: root["models"] as? List<*> ?: return emptyList()
        return data.mapNotNull { entry ->
            when (entry) {
                is String -> entry.trim().takeIf { it.isNotEmpty() }
                is Map<*, *> -> {
                    val raw = (entry["id"] as? String) ?: (entry["name"] as? String)
                    raw?.trim()?.removePrefix("models/")?.takeIf { it.isNotEmpty() }
                }
                else -> null
            }
        }.distinct().sorted()
    }

    /** Parses a single SSE `data:` payload or full JSON completion response. */
    fun parseStreamPayload(
        protocol: ProviderProtocol,
        data: String,
    ): ParsedStreamChunk {
        val trimmed = data.trim()
        if (trimmed.isEmpty()) return ParsedStreamChunk()
        if (trimmed == "[DONE]") return ParsedStreamChunk(done = true)

        val root = MiniJson.parseObject(trimmed) ?: return ParsedStreamChunk()

        extractErrorMessage(root)?.let { return ParsedStreamChunk(error = it) }

        return when (protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE -> parseOpenAiChunk(root)
            ProviderProtocol.ANTHROPIC -> parseAnthropicChunk(root)
        }
    }

    private fun parseOpenAiChunk(root: Map<String, Any?>): ParsedStreamChunk {
        val usage = (root["usage"] as? Map<*, *>)?.let { u ->
            val prompt = (u["prompt_tokens"] as? Number)?.toInt() ?: 0
            val completion = (u["completion_tokens"] as? Number)?.toInt() ?: 0
            if (prompt > 0 || completion > 0) TokenUsage(prompt, completion) else null
        }

        val choices = root["choices"] as? List<*>
        val first = choices?.firstOrNull() as? Map<*, *>
        val container = (first?.get("delta") as? Map<*, *>)
            ?: (first?.get("message") as? Map<*, *>)

        val content = container?.get("content") as? String
        val reasoning = (container?.get("reasoning_content") as? String)
            ?: (container?.get("reasoning") as? String)
        val finishReason = first?.get("finish_reason") as? String

        return ParsedStreamChunk(
            content = content?.takeIf { it.isNotEmpty() },
            reasoning = reasoning?.takeIf { it.isNotEmpty() },
            usage = usage,
            done = finishReason != null,
        )
    }

    private fun parseAnthropicChunk(root: Map<String, Any?>): ParsedStreamChunk {
        val type = root["type"] as? String
        return when (type) {
            "content_block_delta" -> {
                val delta = root["delta"] as? Map<*, *>
                when (delta?.get("type") as? String) {
                    "text_delta" -> ParsedStreamChunk(
                        content = (delta["text"] as? String)?.takeIf { it.isNotEmpty() },
                    )
                    "thinking_delta" -> ParsedStreamChunk(
                        reasoning = (delta["thinking"] as? String)?.takeIf { it.isNotEmpty() },
                    )
                    else -> ParsedStreamChunk()
                }
            }
            "message_start" -> {
                val message = root["message"] as? Map<*, *>
                val usageMap = message?.get("usage") as? Map<*, *>
                val input = (usageMap?.get("input_tokens") as? Number)?.toInt() ?: 0
                val output = (usageMap?.get("output_tokens") as? Number)?.toInt() ?: 0
                ParsedStreamChunk(usage = if (input > 0 || output > 0) TokenUsage(input, output) else null)
            }
            "message_delta" -> {
                val usageMap = root["usage"] as? Map<*, *>
                val input = (usageMap?.get("input_tokens") as? Number)?.toInt() ?: 0
                val output = (usageMap?.get("output_tokens") as? Number)?.toInt() ?: 0
                ParsedStreamChunk(usage = if (input > 0 || output > 0) TokenUsage(input, output) else null)
            }
            "message_stop" -> ParsedStreamChunk(done = true)
            "error" -> ParsedStreamChunk(error = extractErrorMessage(root) ?: "Provider returned an error.")
            null -> {
                // Non-streaming Anthropic Messages response fallback.
                val contentBlocks = root["content"] as? List<*>
                val text = contentBlocks?.mapNotNull { block ->
                    val map = block as? Map<*, *> ?: return@mapNotNull null
                    if (map["type"] == "text") map["text"] as? String else null
                }?.joinToString("")?.takeIf { it.isNotEmpty() }
                val usageMap = root["usage"] as? Map<*, *>
                val usage = usageMap?.let {
                    val input = (it["input_tokens"] as? Number)?.toInt() ?: 0
                    val output = (it["output_tokens"] as? Number)?.toInt() ?: 0
                    if (input > 0 || output > 0) TokenUsage(input, output) else null
                }
                ParsedStreamChunk(content = text, usage = usage, done = true)
            }
            else -> ParsedStreamChunk()
        }
    }

    /** Formats an HTTP error status and body safely (never including secrets). */
    fun formatHttpError(code: Int, rawBody: String?): String {
        val parsed = rawBody?.trim()?.takeIf { it.isNotEmpty() }?.let { body ->
            MiniJson.parseObject(body)?.let(::extractErrorMessage)
                ?: body.take(240).replace(Regex("\\s+"), " ")
        }
        return if (!parsed.isNullOrBlank()) {
            "HTTP $code: $parsed"
        } else {
            "HTTP $code from provider"
        }
    }

    private fun extractErrorMessage(root: Map<String, Any?>): String? {
        val err = root["error"]
        if (err is Map<*, *>) {
            (err["message"] as? String)?.takeIf { it.isNotBlank() }?.let { return it }
            (err["type"] as? String)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (err is String && err.isNotBlank()) return err
        return (root["message"] as? String)?.takeIf {
            it.isNotBlank() && root["type"] == "error"
        }
    }
}
