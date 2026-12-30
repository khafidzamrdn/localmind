package com.localmind.app.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.runtime.MicroRuntimeStatus
import com.localmind.app.core.runtime.RuntimeExecResult
import com.localmind.app.core.runtime.RuntimePresets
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
    private val microRuntimeManager: MicroRuntimeManager,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val workspaceGrant: StateFlow<WorkspaceGrant?> = workspaceRepository.grant
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _microRuntimeStatus = MutableStateFlow(microRuntimeManager.status())
    val microRuntimeStatus: StateFlow<MicroRuntimeStatus> = _microRuntimeStatus.asStateFlow()

    private val _colabBusy = MutableStateFlow(false)
    val colabBusy: StateFlow<Boolean> = _colabBusy.asStateFlow()

    private val _colabOutput = MutableStateFlow<String?>(null)
    val colabOutput: StateFlow<String?> = _colabOutput.asStateFlow()

    private val _colabAuthUrl = MutableStateFlow<String?>(null)
    val colabAuthUrl: StateFlow<String?> = _colabAuthUrl.asStateFlow()

    private val _colabAccountEmail = MutableStateFlow<String?>(null)
    val colabAccountEmail: StateFlow<String?> = _colabAccountEmail.asStateFlow()

    fun refreshMicroRuntimeStatus() {
        _microRuntimeStatus.value = microRuntimeManager.status()
    }

    fun setWorkspaceToolsEnabled(enabled: Boolean) {
        viewModelScope.launch { workspaceRepository.setFileToolsEnabled(enabled) }
    }

    fun setShellToolsEnabled(enabled: Boolean) {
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

    fun installColabCli() {
        val preset = RuntimePresets.ALL.firstOrNull { it.id == "colab" } ?: return
        viewModelScope.launch {
            if (_colabBusy.value) return@launch
            _colabBusy.value = true
            _colabOutput.value = "Installing ${preset.name}…"
            try {
                val result = microRuntimeManager.installPreset(preset)
                _colabOutput.value = formatResult(result)
            } finally {
                _colabBusy.value = false
                refreshMicroRuntimeStatus()
            }
        }
    }

    fun startColabLogin() {
        viewModelScope.launch {
            if (_colabBusy.value) return@launch
            _colabBusy.value = true
            _colabAuthUrl.value = null
            _colabOutput.value = "Preparing Google Colab login…"
            try {
                val result = microRuntimeManager.run(
                    command = ColabBridge.startLoginCommand(),
                    timeoutMs = 30_000L,
                    label = "Preparing Google Colab login",
                    activityTitle = "Google Colab CLI",
                    activityBadge = "auth",
                )
                if (result is RuntimeExecResult.Completed && result.isSuccess) {
                    val url = ColabBridge.parseAuthUrl(result.stdout)
                    if (url != null) {
                        _colabAuthUrl.value = url
                        _colabOutput.value = "Step 1: Open the Google login link, approve access, then copy and paste the authorization code below."
                    } else {
                        _colabOutput.value = "Could not generate Google login URL.\n${formatResult(result)}"
                    }
                } else {
                    _colabOutput.value = formatResult(result)
                }
            } finally {
                _colabBusy.value = false
                refreshMicroRuntimeStatus()
            }
        }
    }

    fun finishColabLogin(authCode: String) {
        val trimmed = authCode.trim()
        if (trimmed.isEmpty()) {
            _colabOutput.value = "Paste the authorization code from Google first."
            return
        }
        viewModelScope.launch {
            if (_colabBusy.value) return@launch
            _colabBusy.value = true
            _colabOutput.value = "Completing Google Colab sign-in…"
            try {
                // Never include the raw authorization code in labels, logs, or UI output.
                val result = microRuntimeManager.run(
                    command = ColabBridge.finishLoginCommand(trimmed),
                    timeoutMs = 45_000L,
                    label = "Completing Google Colab sign-in",
                    activityTitle = "Google Colab CLI",
                    activityBadge = "auth",
                )
                if (result is RuntimeExecResult.Completed && result.isSuccess && ColabBridge.isAuthCompleted(result.stdout)) {
                    _colabAuthUrl.value = null
                    val email = ColabBridge.parseEmail(result.stdout)
                    if (email != null) _colabAccountEmail.value = email
                    _colabOutput.value = buildString {
                        append("Signed in to Google Colab CLI")
                        if (email != null) append(" ($email)")
                        append(".")
                    }
                } else {
                    _colabOutput.value = formatResult(result)
                }
            } finally {
                _colabBusy.value = false
                refreshMicroRuntimeStatus()
            }
        }
    }

    fun cancelColabLogin() {
        _colabAuthUrl.value = null
    }

    fun checkColabWhoami() {
        viewModelScope.launch {
            val result = runColabCommandInternal(ColabBridge.whoamiCommand(), "Colab Whoami", timeoutMs = 30_000L)
            if (result is RuntimeExecResult.Completed && result.isSuccess) {
                ColabBridge.parseEmail(result.stdout)?.let { _colabAccountEmail.value = it }
            }
        }
    }

    fun listColabSessions() {
        runColabCommand(ColabBridge.sessionsCommand(), "Colab Sessions", timeoutMs = 30_000L)
    }

    fun checkColabUsage() {
        runColabCommand(ColabBridge.usageCommand(), "Colab Usage", timeoutMs = 30_000L)
    }

    fun startColabSession() {
        viewModelScope.launch {
            val colab = settingsRepository.current().colab
            runColabCommandInternal(
                ColabBridge.startVmCommand(colab.sessionName, colab.gpu),
                "Colab Start VM",
                timeoutMs = 90_000L,
            )
        }
    }

    fun logoutColab() {
        viewModelScope.launch {
            runColabCommandInternal(ColabBridge.logoutCommand(), "Colab Sign Out", timeoutMs = 30_000L)
            _colabAccountEmail.value = null
            _colabAuthUrl.value = null
            refreshMicroRuntimeStatus()
        }
    }

    fun stopColabAction() {
        microRuntimeManager.stopCurrent()
    }

    fun runColabSetup() {
        runColabCommand(ColabBridge.setupCommand(), "Colab Setup", timeoutMs = 30_000L)
    }

    fun checkColabStatus() {
        viewModelScope.launch {
            val session = settingsRepository.current().colab.sessionName
            runColabCommandInternal(ColabBridge.statusCommand(session), "Colab Status", timeoutMs = 30_000L)
        }
    }

    fun stopColabSession() {
        viewModelScope.launch {
            val session = settingsRepository.current().colab.sessionName
            runColabCommandInternal(ColabBridge.stopCommand(session), "Colab Stop", timeoutMs = 45_000L)
        }
    }

    private fun runColabCommand(command: String, label: String, timeoutMs: Long) {
        viewModelScope.launch { runColabCommandInternal(command, label, timeoutMs) }
    }

    private suspend fun runColabCommandInternal(
        command: String,
        label: String,
        timeoutMs: Long,
    ): RuntimeExecResult? {
        if (_colabBusy.value) return null
        _colabBusy.value = true
        _colabOutput.value = "Running $label…"
        return try {
            val result = microRuntimeManager.run(
                command = command,
                timeoutMs = timeoutMs,
                label = label,
                activityTitle = "Google Colab CLI",
                activityBadge = "running",
            )
            _colabOutput.value = formatResult(result)
            result
        } finally {
            _colabBusy.value = false
            refreshMicroRuntimeStatus()
        }
    }

    private fun formatResult(result: RuntimeExecResult): String = when (result) {
        is RuntimeExecResult.Completed -> {
            val out = listOf(result.stdout.trim(), result.stderr.trim())
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (out.isNotEmpty()) out else "exit ${result.exitCode}"
        }
        is RuntimeExecResult.Failed -> buildString {
            append(result.message)
            result.hint?.let { append("\n").append(it) }
        }
        is RuntimeExecResult.TimedOut -> buildString {
            append("Timed out after ${result.timeoutMs / 1000}s.")
            if (result.stdout.isNotBlank()) append("\n").append(result.stdout.trim())
            if (result.stderr.isNotBlank()) append("\n").append(result.stderr.trim())
        }
        is RuntimeExecResult.Cancelled -> "Stopped."
    }
}
