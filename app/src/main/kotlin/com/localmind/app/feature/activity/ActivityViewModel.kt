package com.localmind.app.feature.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.ApiProvider
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.repository.ConversationRepository
import com.localmind.app.core.domain.repository.ProviderRepository
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.inference.DeviceMemory
import com.localmind.app.core.inference.LocalInferenceController
import com.localmind.app.core.inference.ModelRuntimeState
import com.localmind.app.core.inference.ResourceEstimator
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.tool.ToolResultCodec
import com.localmind.app.core.tool.ToolResultContent
import com.localmind.app.core.tool.ToolStatus
import com.localmind.app.core.workspace.WorkspaceGrant
import com.localmind.app.core.workspace.WorkspaceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ActivityLogEntry(
    val id: Long,
    val conversationId: String,
    val createdAt: Long,
    val result: ToolResultContent?,
    val rawFallback: String,
) {
    val status: ToolStatus get() = result?.status ?: ToolStatus.ERROR
    val toolName: String get() = result?.tool ?: "tool"
    val target: String get() = result?.command.orEmpty().ifBlank { rawFallback.take(80) }
}

enum class ActivityFilter(val label: String) {
    ALL("All"),
    OK("OK"),
    ERROR("Failed"),
    BLOCKED("Blocked"),
    DECLINED("Declined"),
}

class ActivityViewModel(
    conversationRepository: ConversationRepository,
    settingsRepository: SettingsRepository,
    providerRepository: ProviderRepository,
    workspaceRepository: WorkspaceRepository,
    private val resourceEstimator: ResourceEstimator,
    private val controller: LocalInferenceController,
    private val microRuntimeManager: MicroRuntimeManager,
) : ViewModel() {

    val entries: StateFlow<List<ActivityLogEntry>> = conversationRepository.observeToolMessages(100)
        .map { messages ->
            messages.map { msg ->
                ActivityLogEntry(
                    id = msg.id,
                    conversationId = msg.conversationId,
                    createdAt = msg.createdAt,
                    result = ToolResultCodec.decode(msg.content),
                    rawFallback = msg.content,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val providers: StateFlow<List<ApiProvider>> = providerRepository.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val workspaceGrant: StateFlow<WorkspaceGrant?> = workspaceRepository.grant
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val runtimeState: StateFlow<ModelRuntimeState> = controller.state

    private val _memory = MutableStateFlow(resourceEstimator.deviceMemory())
    val memory: StateFlow<DeviceMemory> = _memory.asStateFlow()

    private val _microRuntimeReady = MutableStateFlow(microRuntimeManager.status().ready)
    val microRuntimeReady: StateFlow<Boolean> = _microRuntimeReady.asStateFlow()

    val backendName: String get() = controller.backendName

    fun refresh() {
        _memory.value = resourceEstimator.deviceMemory()
        _microRuntimeReady.value = microRuntimeManager.status().ready
    }
}
