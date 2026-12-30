package com.localmind.app.feature.runtime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.runtime.MicroRuntimeStatus
import com.localmind.app.core.runtime.RuntimeExecResult
import com.localmind.app.core.runtime.RuntimeInstallProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Manual test console for LocalMind Micro Runtime (Phase 1).
 *
 * No command runs automatically: the user installs Alpine and explicitly taps
 * Run for every command.
 */
class MicroRuntimeConsoleViewModel(
    private val runtimeManager: MicroRuntimeManager,
) : ViewModel() {

    private val _status = MutableStateFlow(runtimeManager.status())
    val status: StateFlow<MicroRuntimeStatus> = _status.asStateFlow()

    private val _installing = MutableStateFlow(false)
    val installing: StateFlow<Boolean> = _installing.asStateFlow()

    private val _installProgress = MutableStateFlow<RuntimeInstallProgress?>(null)
    val installProgress: StateFlow<RuntimeInstallProgress?> = _installProgress.asStateFlow()

    private val _installError = MutableStateFlow<String?>(null)
    val installError: StateFlow<String?> = _installError.asStateFlow()

    private val _command = MutableStateFlow(DEFAULT_COMMAND)
    val command: StateFlow<String> = _command.asStateFlow()

    private val _timeoutSeconds = MutableStateFlow(DEFAULT_TIMEOUT_SECONDS)
    val timeoutSeconds: StateFlow<Int> = _timeoutSeconds.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _result = MutableStateFlow<RuntimeExecResult?>(null)
    val result: StateFlow<RuntimeExecResult?> = _result.asStateFlow()

    fun refreshStatus() {
        _status.value = runtimeManager.status()
    }

    fun onCommandChange(value: String) {
        _command.value = value
    }

    fun setTimeoutSeconds(seconds: Int) {
        _timeoutSeconds.value = seconds
    }

    fun clearOutput() {
        _result.value = null
    }

    fun installAlpine() {
        if (_installing.value || _running.value) return
        viewModelScope.launch {
            _installing.value = true
            _installError.value = null
            _installProgress.value = null
            try {
                runtimeManager.install { progress ->
                    _installProgress.value = progress
                }
                refreshStatus()
            } catch (error: Exception) {
                _installError.value = error.message ?: "Failed to install Alpine minirootfs."
                refreshStatus()
            } finally {
                _installing.value = false
            }
        }
    }

    fun uninstallAlpine() {
        if (_installing.value) return
        viewModelScope.launch {
            runtimeManager.uninstall()
            _installProgress.value = null
            _installError.value = null
            _result.value = null
            refreshStatus()
        }
    }

    fun run() {
        val cmd = _command.value.trim()
        if (cmd.isEmpty() || _running.value || _installing.value) return
        refreshStatus()
        viewModelScope.launch {
            _running.value = true
            _result.value = null
            try {
                _result.value = runtimeManager.run(
                    command = cmd,
                    timeoutMs = _timeoutSeconds.value * 1_000L,
                )
            } finally {
                _running.value = false
                refreshStatus()
            }
        }
    }

    fun stop() {
        runtimeManager.stopCurrent()
    }

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 30
        const val DEFAULT_COMMAND = "uname -a && cat /etc/alpine-release && id && pwd"

        val QUICK_TESTS: List<Pair<String, String>> = listOf(
            "System info" to "uname -a && cat /etc/alpine-release && id && pwd",
            "apk update" to "apk update",
            "Install bash" to "apk add --no-cache bash curl ca-certificates",
            "bash --version" to "bash --version",
            "DNS check" to "cat /etc/resolv.conf && nslookup alpinelinux.org",
            "Sleep 10s (test Stop)" to "echo start && sleep 10 && echo done",
        )
    }
}
