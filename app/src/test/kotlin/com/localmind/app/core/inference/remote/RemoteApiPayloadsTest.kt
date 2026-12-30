package com.localmind.app.core.inference.remote

import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.ChatMessage
import com.localmind.app.core.domain.model.GenerationParams
import com.localmind.app.core.domain.model.MessageRole
import com.localmind.app.core.domain.model.ProviderProtocol
import com.localmind.app.core.domain.model.normalizeBaseUrl
import com.localmind.app.core.data.provider.PlainTextApiKeyCipher
import com.localmind.app.core.data.provider.ProviderCodec
import com.localmind.app.core.tool.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteApiPayloadsTest {

    private val params = GenerationParams(
        temperature = 0.5,
        topP = 0.85,
        maxTokens = 256,
    )

    private fun msg(role: MessageRole, content: String, id: Long = 1L) = ChatMessage(
        id = id,
        conversationId = "c1",
        role = role,
        content = content,
        createdAt = id,
    )

    @Test
    fun normalizeBaseUrlStripsTrailingSlashAndEndpointSuffixes() {
        assertEquals("https://api.openai.com/v1", normalizeBaseUrl("https://api.openai.com/v1/"))
        assertEquals("https://api.openai.com/v1", normalizeBaseUrl(" https://api.openai.com/v1/chat/completions "))
        assertEquals("https://api.anthropic.com/v1", normalizeBaseUrl("https://api.anthropic.com/v1/messages/"))
        assertEquals("http://localhost:11434/v1", normalizeBaseUrl("http://localhost:11434/v1/models"))
    }

    @Test
    fun providerMaskHidesKeyContents() {
        val provider = ApiProvider(name = "Test", baseUrl = "https://example.com/v1", apiKey = "sk-secret-1234abcd")
        assertEquals("••••abcd", provider.maskedApiKey())
        assertEquals("No key", provider.copy(apiKey = "").maskedApiKey())
        assertEquals("••••", provider.copy(apiKey = "1234").maskedApiKey())
    }

    @Test
    fun providerCodecRoundTripsWithCipher() {
        val original = listOf(
            ApiProvider(
                id = "p1",
                name = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "sk-or-test-key",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE,
                models = listOf("openai/gpt-4.1-mini", "google/gemini-2.5-flash"),
                defaultModelId = "openai/gpt-4.1-mini",
                enabled = true,
            ),
            ApiProvider(
                id = "p2",
                name = "Anthropic",
                baseUrl = "https://api.anthropic.com/v1",
                apiKey = "sk-ant-test",
                protocol = ProviderProtocol.ANTHROPIC,
                models = listOf("claude-sonnet-4-20250514"),
                defaultModelId = null,
                enabled = false,
            ),
        )
        val encoded = ProviderCodec.encodeList(original, PlainTextApiKeyCipher)
        val decoded = ProviderCodec.decodeList(encoded, PlainTextApiKeyCipher)
        assertEquals(original, decoded)
    }

    @Test
    fun openAiChatRequestMapsRolesAndIncludesSystemPrompt() {
        val body = RemoteApiPayloads.buildOpenAiChatRequest(
            modelId = "gpt-4.1-mini",
            messages = listOf(
                msg(MessageRole.USER, "Hello", 1),
                msg(MessageRole.ASSISTANT, "Hi there", 2),
                msg(MessageRole.TOOL, "{\"status\":\"ok\"}", 3),
            ),
            systemPrompt = "Be helpful.",
            params = params,
            stream = true,
        )
        val json = MiniJson.parseObject(body)
        assertNotNull(json)
        assertEquals("gpt-4.1-mini", json!!["model"])
        assertEquals(true, json["stream"])
        assertEquals(256L, json["max_tokens"])

        val messages = json["messages"] as List<*>
        assertEquals(4, messages.size)
        assertEquals("system", (messages[0] as Map<*, *>)["role"])
        assertEquals("user", (messages[1] as Map<*, *>)["role"])
        assertEquals("assistant", (messages[2] as Map<*, *>)["role"])
        assertEquals("user", (messages[3] as Map<*, *>)["role"])
    }

    @Test
    fun anthropicChatRequestMergesConsecutiveUserAndToolMessages() {
        val body = RemoteApiPayloads.buildAnthropicChatRequest(
            modelId = "claude-sonnet-4-20250514",
            messages = listOf(
                msg(MessageRole.USER, "Run ls", 1),
                msg(MessageRole.TOOL, "file.txt", 2),
                msg(MessageRole.ASSISTANT, "Found file.txt", 3),
                msg(MessageRole.SYSTEM, "Extra system note", 4),
            ),
            systemPrompt = "Base system.",
            params = params,
            stream = true,
        )
        val json = MiniJson.parseObject(body)
        assertNotNull(json)
        assertEquals("Base system.\n\nExtra system note", json!!["system"])
        val messages = json["messages"] as List<*>
        assertEquals(2, messages.size)
        val first = messages[0] as Map<*, *>
        assertEquals("user", first["role"])
        assertEquals("Run ls\n\nfile.txt", first["content"])
        assertEquals("assistant", (messages[1] as Map<*, *>)["role"])
        assertFalse(json.containsKey("top_p"))
    }

    @Test
    fun parsesOpenAiAndGeminiStyleModelsResponse() {
        val openAi = """{"data":[{"id":"gpt-4o-mini"},{"id":"gpt-4.1-mini"},{"id":"gpt-4o-mini"}]}"""
        assertEquals(listOf("gpt-4.1-mini", "gpt-4o-mini"), RemoteApiPayloads.parseModelsResponse(openAi))

        val gemini = """{"models":[{"name":"models/gemini-2.5-flash"},{"name":"models/gemini-2.5-pro"}]}"""
        assertEquals(
            listOf("gemini-2.5-flash", "gemini-2.5-pro"),
            RemoteApiPayloads.parseModelsResponse(gemini),
        )
    }

    @Test
    fun parsesOpenAiStreamingChunksIncludingReasoningAndDone() {
        val reasoning = RemoteApiPayloads.parseStreamPayload(
            ProviderProtocol.OPENAI_COMPATIBLE,
            """{"choices":[{"delta":{"reasoning_content":"Think first"}}]}""",
        )
        assertEquals("Think first", reasoning.reasoning)
        assertNull(reasoning.content)

        val content = RemoteApiPayloads.parseStreamPayload(
            ProviderProtocol.OPENAI_COMPATIBLE,
            """{"choices":[{"delta":{"content":"Hello"}}]}""",
        )
        assertEquals("Hello", content.content)

        val done = RemoteApiPayloads.parseStreamPayload(ProviderProtocol.OPENAI_COMPATIBLE, "[DONE]")
        assertTrue(done.done)
    }

    @Test
    fun parsesAnthropicStreamingEventsAndErrors() {
        val textDelta = RemoteApiPayloads.parseStreamPayload(
            ProviderProtocol.ANTHROPIC,
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"World"}}""",
        )
        assertEquals("World", textDelta.content)

        val thinkingDelta = RemoteApiPayloads.parseStreamPayload(
            ProviderProtocol.ANTHROPIC,
            """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"Step 1"}}""",
        )
        assertEquals("Step 1", thinkingDelta.reasoning)

        val error = RemoteApiPayloads.parseStreamPayload(
            ProviderProtocol.ANTHROPIC,
            """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""",
        )
        assertEquals("invalid x-api-key", error.error)
    }

    @Test
    fun formatsHttpErrorFromJsonBody() {
        assertEquals(
            "HTTP 401: Incorrect API key provided",
            RemoteApiPayloads.formatHttpError(401, """{"error":{"message":"Incorrect API key provided"}}"""),
        )
        assertEquals("HTTP 500 from provider", RemoteApiPayloads.formatHttpError(500, ""))
    }

    @Test
    fun vikeyPresetsMatchOfficialEndpoints() {
        val vikey = com.localmind.app.core.domain.model.ApiProviderPreset.ALL.first { it.id == "vikey" }
        assertEquals("Vikey", vikey.name)
        assertEquals("https://api.vikey.ai/v1", normalizeBaseUrl(vikey.baseUrl + "/"))
        assertEquals(ProviderProtocol.OPENAI_COMPATIBLE, vikey.protocol)
        assertTrue(vikey.suggestedModels.contains("vikey/agent-gpt"))

        val vikeyPlan = com.localmind.app.core.domain.model.ApiProviderPreset.ALL.first { it.id == "vikey-plan" }
        assertEquals("Vikey Plan", vikeyPlan.name)
        assertEquals("https://api-plan.vikey.ai/v1", normalizeBaseUrl(vikeyPlan.baseUrl + "/chat/completions"))
        assertEquals(ProviderProtocol.OPENAI_COMPATIBLE, vikeyPlan.protocol)
        assertTrue(vikeyPlan.suggestedModels.contains("vikey/plan"))
    }
}
