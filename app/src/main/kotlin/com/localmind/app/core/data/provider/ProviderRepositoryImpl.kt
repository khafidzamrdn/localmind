package com.localmind.app.core.data.provider

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.repository.ProviderRepository
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.providersDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "localmind_providers",
)

class ProviderRepositoryImpl(
    private val context: Context,
    private val cipher: ApiKeyCipher = KeystoreApiKeyCipher(),
) : ProviderRepository {

    override val providers: Flow<List<ApiProvider>> = context.providersDataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { prefs -> ProviderCodec.decodeList(prefs[KEY_PROVIDERS_JSON], cipher) }

    override suspend fun current(): List<ApiProvider> = providers.first()

    override suspend fun getProvider(id: String): ApiProvider? =
        current().firstOrNull { it.id == id }

    override suspend fun upsert(provider: ApiProvider) {
        context.providersDataStore.edit { prefs ->
            val existing = ProviderCodec.decodeList(prefs[KEY_PROVIDERS_JSON], cipher).toMutableList()
            val index = existing.indexOfFirst { it.id == provider.id }
            val normalized = provider.copy(
                name = provider.name.trim(),
                baseUrl = provider.normalizedBaseUrl,
                apiKey = provider.apiKey.trim(),
                models = provider.models.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                defaultModelId = provider.defaultModelId?.trim()?.takeIf { it.isNotEmpty() },
            )
            if (index >= 0) {
                existing[index] = normalized
            } else {
                existing.add(normalized)
            }
            prefs[KEY_PROVIDERS_JSON] = ProviderCodec.encodeList(existing, cipher)
        }
    }

    override suspend fun delete(id: String) {
        context.providersDataStore.edit { prefs ->
            val remaining = ProviderCodec.decodeList(prefs[KEY_PROVIDERS_JSON], cipher)
                .filterNot { it.id == id }
            prefs[KEY_PROVIDERS_JSON] = ProviderCodec.encodeList(remaining, cipher)
        }
    }

    override suspend fun updateModels(providerId: String, models: List<String>) {
        context.providersDataStore.edit { prefs ->
            val existing = ProviderCodec.decodeList(prefs[KEY_PROVIDERS_JSON], cipher).toMutableList()
            val index = existing.indexOfFirst { it.id == providerId }
            if (index < 0) return@edit
            val currentProvider = existing[index]
            val cleaned = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val defaultModel = currentProvider.defaultModelId?.takeIf { it in cleaned }
                ?: cleaned.firstOrNull()
            existing[index] = currentProvider.copy(
                models = cleaned,
                defaultModelId = defaultModel,
            )
            prefs[KEY_PROVIDERS_JSON] = ProviderCodec.encodeList(existing, cipher)
        }
    }

    private companion object {
        val KEY_PROVIDERS_JSON = stringPreferencesKey("providers_json")
    }
}
