package com.localmind.app.core.inference.remote

import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.ProviderProtocol
import com.localmind.app.core.inference.InferenceEvent
import com.localmind.app.core.inference.InferenceRequest
import com.localmind.app.core.inference.TokenUsage
import com.localmind.app.core.inference.estimateTokens
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Lightweight HTTP client for remote LLM providers built on [HttpURLConnection]
 * so the app needs no third-party networking or JSON dependency.
 */
class RemoteProviderClient {

    /** Queries `GET {baseUrl}/models` to verify credentials and discover model IDs. */
    suspend fun fetchModels(provider: ApiProvider): Result<List<String>> = withContext(Dispatchers.IO) {
        val baseUrl = provider.normalizedBaseUrl
        if (!isValidHttpUrl(baseUrl)) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter a valid http:// or https:// base URL."),
            )
        }
        var connection: HttpURLConnection? = null
        try {
            connection = openConnection("$baseUrl/models", "GET", provider)
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = MODELS_READ_TIMEOUT_MS
            val code = connection.responseCode
            val body = readStream(if (code in 200..299) connection.inputStream else connection.errorStream)
            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException(RemoteApiPayloads.formatHttpError(code, body)),
                )
            }
            val models = RemoteApiPayloads.parseModelsResponse(body)
            if (models.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Connected, but the provider returned no models. You can add a model ID manually."),
                )
            }
            Result.success(models)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(IllegalStateException(error.message ?: "Failed to connect to provider.", error))
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Streams completion tokens from [provider] for [modelId]. Reasoning deltas
     * (when provided by the backend) are wrapped in `<think>...</think>` so
     * LocalMind's existing thinking block UI renders them automatically.
     */
    fun streamChat(
        request: InferenceRequest,
        provider: ApiProvider,
        modelId: String,
    ): Flow<InferenceEvent> = flow {
        val baseUrl = provider.normalizedBaseUrl
        if (!isValidHttpUrl(baseUrl)) {
            emit(InferenceEvent.Failed("Invalid provider base URL: $baseUrl"))
            return@flow
        }
        if (modelId.isBlank()) {
            emit(InferenceEvent.Failed("Select a model for ${provider.name} first."))
            return@flow
        }

        val endpoint = when (provider.protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE -> "$baseUrl/chat/completions"
            ProviderProtocol.ANTHROPIC -> "$baseUrl/messages"
        }

        val payload = RemoteApiPayloads.buildChatRequestBody(
            protocol = provider.protocol,
            modelId = modelId,
            messages = request.messages,
            systemPrompt = request.systemPrompt,
            params = request.params,
            stream = true,
        )

        var connection: HttpURLConnection? = null
        val activeConnection = AtomicReference<HttpURLConnection?>(null)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { activeConnection.get()?.disconnect() }
            }
        }
        var insideThink = false
        var generatedChars = 0
        var promptTokens = estimateTokens(
            request.systemPrompt + request.messages.joinToString("\n") { it.content },
        )
        var completionTokens: Int? = null
        var failed = false

        try {
            connection = openConnection(endpoint, "POST", provider).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = STREAM_READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "text/event-stream, application/json")
            }
            activeConnection.set(connection)

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = readStream(connection.errorStream)
                emit(InferenceEvent.Failed(RemoteApiPayloads.formatHttpError(code, errorBody)))
                return@flow
            }

            val contentType = connection.contentType.orEmpty().lowercase()
            if (!contentType.contains("text/event-stream")) {
                val body = readStream(connection.inputStream)
                val chunk = RemoteApiPayloads.parseStreamPayload(provider.protocol, body)
                if (chunk.error != null) {
                    emit(InferenceEvent.Failed(chunk.error))
                    return@flow
                }
                chunk.reasoning?.let {
                    emit(InferenceEvent.Token("<thinking>$it</thinking>\n\n"))
                    generatedChars += it.length
                }
                chunk.content?.let {
                    emit(InferenceEvent.Token(it))
                    generatedChars += it.length
                }
                val finalUsage = chunk.usage ?: TokenUsage(
                    promptTokens = promptTokens,
                    generatedTokens = (generatedChars / 4).coerceAtLeast(1),
                )
                emit(InferenceEvent.Completed(finalUsage))
                return@flow
            }

            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break

                    val chunk = RemoteApiPayloads.parseStreamPayload(provider.protocol, data)
                    if (chunk.error != null) {
                        if (insideThink) {
                            emit(InferenceEvent.Token("</thinking>\n\n"))
                            insideThink = false
                        }
                        emit(InferenceEvent.Failed(chunk.error))
                        failed = true
                        break
                    }

                    chunk.usage?.let { usage ->
                        if (usage.promptTokens > 0) promptTokens = usage.promptTokens
                        if (usage.generatedTokens > 0) completionTokens = usage.generatedTokens
                    }

                    if (!chunk.reasoning.isNullOrEmpty()) {
                        if (!insideThink) {
                            emit(InferenceEvent.Token("<thinking>"))
                            insideThink = true
                        }
                        emit(InferenceEvent.Token(chunk.reasoning))
                        generatedChars += chunk.reasoning.length
                    }

                    if (!chunk.content.isNullOrEmpty()) {
                        if (insideThink) {
                            emit(InferenceEvent.Token("</thinking>\n\n"))
                            insideThink = false
                        }
                        emit(InferenceEvent.Token(chunk.content))
                        generatedChars += chunk.content.length
                    }

                    if (chunk.done && provider.protocol == ProviderProtocol.ANTHROPIC) {
                        break
                    }
                }
            }

            if (insideThink) {
                emit(InferenceEvent.Token("</thinking>\n\n"))
            }

            if (!failed) {
                val finalUsage = TokenUsage(
                    promptTokens = promptTokens,
                    generatedTokens = completionTokens ?: (generatedChars / 4).coerceAtLeast(1),
                )
                emit(InferenceEvent.Completed(finalUsage))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (insideThink) {
                emit(InferenceEvent.Token("</thinking>\n\n"))
            }
            emit(
                InferenceEvent.Failed(
                    message = error.message?.takeIf { it.isNotBlank() }
                        ?: "Network error while calling ${provider.name}.",
                    cause = error,
                ),
            )
        } finally {
            cancelHandle?.dispose()
            activeConnection.set(null)
            connection?.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    private fun openConnection(url: String, method: String, provider: ApiProvider): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", "application/json")
        val key = provider.apiKey.trim()
        when (provider.protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE -> {
                if (key.isNotEmpty()) {
                    connection.setRequestProperty("Authorization", "Bearer $key")
                }
            }
            ProviderProtocol.ANTHROPIC -> {
                if (key.isNotEmpty()) {
                    connection.setRequestProperty("x-api-key", key)
                }
                connection.setRequestProperty("anthropic-version", ANTHROPIC_VERSION)
            }
        }
        return connection
    }

    private fun readStream(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }

    private fun isValidHttpUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val MODELS_READ_TIMEOUT_MS = 20_000
        const val STREAM_READ_TIMEOUT_MS = 90_000
        const val ANTHROPIC_VERSION = "2023-06-01"
    }
}
