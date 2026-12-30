package com.localmind.app.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.runtime.MicroRuntimeStatus
import com.localmind.app.core.termux.TermuxBridge
import com.localmind.app.core.termux.TermuxRunResult
import com.localmind.app.core.termux.TermuxStatus
import com.localmind.app.core.tool.ColabBridge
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
    private val microRuntimeManager: MicroRuntimeManager,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val workspaceGrant: StateFlow<WorkspaceGrant?> = workspaceRepository.grant
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _termuxStatus = MutableStateFlow(termuxBridge.status())
    val termuxStatus: StateFlow<TermuxStatus> = _termuxStatus.asStateFlow()

    private val _microRuntimeStatus = MutableStateFlow(microRuntimeManager.status())
    val microRuntimeStatus: StateFlow<MicroRuntimeStatus> = _microRuntimeStatus.asStateFlow()

    private val _colabBusy = MutableStateFlow(false)
    val colabBusy: StateFlow<Boolean> = _colabBusy.asStateFlow()

    private val _colabOutput = MutableStateFlow<String?>(null)
    val colabOutput: StateFlow<String?> = _colabOutput.asStateFlow()

    fun refreshTermuxStatus() {
        _termuxStatus.value = termuxBridge.status()
    }

    fun refreshMicroRuntimeStatus() {
        _microRuntimeStatus.value = microRuntimeManager.status()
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

    fun setColabEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(enabled = enabled))
        }
    }

    fun setColabGpu(gpu: String) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(gpu = gpu))
        }
    }

    fun setColabModel(modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(modelId = trimmed))
        }
    }

    fun setColabSession(sessionName: String) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(
                current.copy(sessionName = ColabBridge.sanitizeSessionName(sessionName)),
            )
        }
    }

    fun setColabTimeout(seconds: Int) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(timeoutSeconds = seconds.coerceIn(60, 600)))
        }
    }

    fun runColabSetup() {
        runColabCommand(ColabBridge.setupCommand(), "LocalMind Colab Setup", timeoutMs = 30_000L)
    }

    fun checkColabStatus() {
        viewModelScope.launch {
            val session = settingsRepository.current().colab.sessionName
            runColabCommandInternal(ColabBridge.statusCommand(session), "LocalMind Colab Status", timeoutMs = 30_000L)
        }
    }

    fun stopColabSession() {
        viewModelScope.launch {
            val session = settingsRepository.current().colab.sessionName
            runColabCommandInternal(ColabBridge.stopCommand(session), "LocalMind Colab Stop", timeoutMs = 45_000L)
        }
    }

    private fun runColabCommand(command: String, label: String, timeoutMs: Long) {
        viewModelScope.launch { runColabCommandInternal(command, label, timeoutMs) }
    }

    private suspend fun runColabCommandInternal(command: String, label: String, timeoutMs: Long) {
        if (_colabBusy.value) return
        _colabBusy.value = true
        _colabOutput.value = "Running $label…"
        try {
            val result = termuxBridge.run(command = command, timeoutMs = timeoutMs, label = label)
            _colabOutput.value = when (result) {
                is TermuxRunResult.Completed -> {
                    val out = listOf(result.stdout.trim(), result.stderr.trim())
                        .filter { it.isNotEmpty() }
                        .joinToString("\n")
                    if (out.isNotEmpty()) out else "exit ${result.exitCode}"
                }
                is TermuxRunResult.Failed -> buildString {
                    append(result.message)
                    result.hint?.let { append("\n").append(it) }
                }
                is TermuxRunResult.TimedOut -> "Timed out after ${result.timeoutMs / 1000}s."
            }
        } finally {
            _colabBusy.value = false
        }
    }
}
