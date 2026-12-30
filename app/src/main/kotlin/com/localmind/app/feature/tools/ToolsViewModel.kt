package com.localmind.app.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.termux.TermuxBridge
import com.localmind.app.core.termux.TermuxStatus
import com.localmind.app.core.workspace.WorkspaceGrant
import com.localmind.app.core.workspace.WorkspaceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ToolsViewModel(
    private val settingsRepository: SettingsRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val termuxBridge: TermuxBridge,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val workspaceGrant: StateFlow<WorkspaceGrant?> = workspaceRepository.grant
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _termuxStatus = MutableStateFlow(termuxBridge.status())
    val termuxStatus: StateFlow<TermuxStatus> = _termuxStatus.asStateFlow()

    fun refreshTermuxStatus() {
        _termuxStatus.value = termuxBridge.status()
    }

    fun setWorkspaceToolsEnabled(enabled: Boolean) {
        viewModelScope.launch { workspaceRepository.setFileToolsEnabled(enabled) }
    }

    fun setTermuxEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setToolsEnabled(enabled) }
    }

    fun setAutoReadOnly(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAgentAutoReadOnly(enabled) }
    }

    fun setWebFetchEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWebFetchEnabled(enabled) }
    }
}
