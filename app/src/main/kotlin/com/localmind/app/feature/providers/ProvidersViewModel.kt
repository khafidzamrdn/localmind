package com.localmind.app.feature.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.model.InferenceSource
import com.localmind.app.core.domain.model.ProviderProtocol
import com.localmind.app.core.domain.model.normalizeBaseUrl
import com.localmind.app.core.domain.repository.ProviderRepository
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.inference.remote.RemoteProviderClient
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Draft result displayed inside the Add/Edit provider dialog during a test fetch. */
data class ProviderTestState(
    val testing: Boolean = false,
    val error: String? = null,
    val fetchedModels: List<String>? = null,
)

class ProvidersViewModel(
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val remoteClient: RemoteProviderClient,
) : ViewModel() {

    val providers: StateFlow<List<ApiProvider>> = providerRepository.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _fetchingProviderIds = MutableStateFlow<Set<String>>(emptySet())
    val fetchingProviderIds: StateFlow<Set<String>> = _fetchingProviderIds.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _testState = MutableStateFlow(ProviderTestState())
    val testState: StateFlow<ProviderTestState> = _testState.asStateFlow()

    fun clearMessage() {
        _message.value = null
    }

    fun resetTestState() {
        _testState.value = ProviderTestState()
    }

    /** Tests connectivity inside the editor dialog without saving yet. */
    fun testDraft(
        name: String,
        baseUrl: String,
        apiKey: String,
        protocol: ProviderProtocol,
    ) {
        val cleanedUrl = normalizeBaseUrl(baseUrl)
        if (cleanedUrl.isBlank()) {
            _testState.value = ProviderTestState(error = "Enter a base URL first.")
            return
        }
        viewModelScope.launch {
            _testState.value = ProviderTestState(testing = true)
            val draft = ApiProvider(
                id = "draft",
                name = name.ifBlank { "Provider" },
                baseUrl = cleanedUrl,
                apiKey = apiKey.trim(),
                protocol = protocol,
            )
            val result = remoteClient.fetchModels(draft)
            _testState.value = result.fold(
                onSuccess = { models ->
                    ProviderTestState(fetchedModels = models)
                },
                onFailure = { error ->
                    ProviderTestState(error = error.message ?: "Connection failed.")
                },
            )
        }
    }

    fun saveProvider(
        existingId: String?,
        name: String,
        baseUrl: String,
        apiKey: String,
        protocol: ProviderProtocol,
        models: List<String>,
        defaultModelId: String?,
        activateAfterSave: Boolean = false,
    ) {
        val trimmedName = name.trim()
        val cleanedUrl = normalizeBaseUrl(baseUrl)
        if (trimmedName.isEmpty() || cleanedUrl.isEmpty()) {
            _message.value = "Name and base URL are required."
            return
        }
        val cleanedModels = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val resolvedDefault = defaultModelId?.trim()?.takeIf { it.isNotEmpty() && it in cleanedModels }
            ?: cleanedModels.firstOrNull()
        val provider = ApiProvider(
            id = existingId ?: UUID.randomUUID().toString(),
            name = trimmedName,
            baseUrl = cleanedUrl,
            apiKey = apiKey.trim(),
            protocol = protocol,
            models = cleanedModels,
            defaultModelId = resolvedDefault,
            enabled = true,
        )
        viewModelScope.launch {
            providerRepository.upsert(provider)
            if (activateAfterSave && resolvedDefault != null) {
                settingsRepository.setActiveRemoteModel(provider.id, resolvedDefault)
                settingsRepository.setInferenceSource(InferenceSource.REMOTE)
                _message.value = "Saved ${provider.name} and selected $resolvedDefault."
            } else {
                _message.value = "Saved ${provider.name}."
            }
        }
    }

    fun deleteProvider(provider: ApiProvider) {
        viewModelScope.launch {
            providerRepository.delete(provider.id)
            val current = settingsRepository.current()
            if (current.activeProviderId == provider.id) {
                settingsRepository.setActiveRemoteModel(null, null)
                if (current.inferenceSource == InferenceSource.REMOTE) {
                    settingsRepository.setInferenceSource(InferenceSource.LOCAL)
                }
            }
            _message.value = "Removed ${provider.name}."
        }
    }

    fun fetchModels(provider: ApiProvider) {
        if (provider.id in _fetchingProviderIds.value) return
        viewModelScope.launch {
            _fetchingProviderIds.update { it + provider.id }
            try {
                val result = remoteClient.fetchModels(provider)
                result.fold(
                    onSuccess = { fetched ->
                        // Keep any custom model IDs the user already had? Replace with sorted union
                        val merged = (fetched + provider.models).distinct()
                        providerRepository.updateModels(provider.id, merged)
                        val current = settingsRepository.current()
                        if (current.activeProviderId == provider.id && current.activeRemoteModelId.isNullOrBlank()) {
                            merged.firstOrNull()?.let { first ->
                                settingsRepository.setActiveRemoteModel(provider.id, first)
                            }
                        }
                        _message.value = "Loaded ${fetched.size} models from ${provider.name}."
                    },
                    onFailure = { error ->
                        _message.value = "${provider.name}: ${error.message ?: "Failed to fetch models."}"
                    },
                )
            } finally {
                _fetchingProviderIds.update { it - provider.id }
            }
        }
    }

    fun addManualModel(provider: ApiProvider, modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val updated = (listOf(trimmed) + provider.models).distinct()
            providerRepository.upsert(
                provider.copy(
                    models = updated,
                    defaultModelId = provider.defaultModelId ?: trimmed,
                ),
            )
            _message.value = "Added $trimmed to ${provider.name}."
        }
    }

    fun selectRemoteModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            settingsRepository.setActiveRemoteModel(providerId, modelId)
            settingsRepository.setInferenceSource(InferenceSource.REMOTE)
            val provider = providerRepository.getProvider(providerId)
            if (provider != null && provider.defaultModelId != modelId) {
                providerRepository.upsert(provider.copy(defaultModelId = modelId))
            }
            _message.value = "Active model: $modelId"
        }
    }

    fun switchToLocal() {
        viewModelScope.launch {
            settingsRepository.setInferenceSource(InferenceSource.LOCAL)
            _message.value = "Switched back to local inference."
        }
    }
}
