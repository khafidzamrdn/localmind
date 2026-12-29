package com.localmind.app.core.data.provider

import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.ProviderProtocol
import com.localmind.app.core.tool.MiniJson

/**
 * Pure-Kotlin JSON codec for persisting [ApiProvider] records without adding a
 * serialization dependency. API keys are passed through [cipher].
 */
object ProviderCodec {

    fun encodeList(providers: List<ApiProvider>, cipher: ApiKeyCipher): String {
        val sb = StringBuilder()
        sb.append("{\"providers\":[")
        providers.forEachIndexed { index, provider ->
            if (index > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(MiniJson.quote(provider.id))
            sb.append(",\"name\":").append(MiniJson.quote(provider.name))
            sb.append(",\"baseUrl\":").append(MiniJson.quote(provider.baseUrl))
            sb.append(",\"apiKey\":").append(MiniJson.quote(cipher.encrypt(provider.apiKey)))
            sb.append(",\"protocol\":").append(MiniJson.quote(provider.protocol.name))
            sb.append(",\"enabled\":").append(provider.enabled)
            if (provider.defaultModelId != null) {
                sb.append(",\"defaultModelId\":").append(MiniJson.quote(provider.defaultModelId))
            }
            sb.append(",\"models\":[")
            provider.models.forEachIndexed { modelIndex, modelId ->
                if (modelIndex > 0) sb.append(',')
                sb.append(MiniJson.quote(modelId))
            }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
    }

    fun decodeList(raw: String?, cipher: ApiKeyCipher): List<ApiProvider> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = MiniJson.parseObject(raw) ?: return emptyList()
        val array = root["providers"] as? List<*> ?: return emptyList()
        return array.mapNotNull { entry ->
            val obj = entry as? Map<*, *> ?: return@mapNotNull null
            val id = obj["id"] as? String ?: return@mapNotNull null
            val name = obj["name"] as? String ?: return@mapNotNull null
            val baseUrl = obj["baseUrl"] as? String ?: ""
            val encryptedKey = obj["apiKey"] as? String ?: ""
            val protocolName = obj["protocol"] as? String
            val protocol = protocolName
                ?.let { runCatching { ProviderProtocol.valueOf(it) }.getOrNull() }
                ?: ProviderProtocol.OPENAI_COMPATIBLE
            val enabled = obj["enabled"] as? Boolean ?: true
            val defaultModelId = obj["defaultModelId"] as? String
            val models = (obj["models"] as? List<*>)
                ?.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
                ?.distinct()
                .orEmpty()

            ApiProvider(
                id = id,
                name = name,
                baseUrl = baseUrl,
                apiKey = cipher.decrypt(encryptedKey),
                protocol = protocol,
                models = models,
                defaultModelId = defaultModelId,
                enabled = enabled,
            )
        }
    }
}
