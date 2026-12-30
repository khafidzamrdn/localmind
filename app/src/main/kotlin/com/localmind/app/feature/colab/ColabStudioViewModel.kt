package com.localmind.app.feature.colab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.runtime.MicroRuntimeStatus
import com.localmind.app.core.runtime.RuntimeExecResult
import com.localmind.app.core.tool.ColabBridge
import com.localmind.app.core.tool.ColabRemoteInventory
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Dedicated controller for installing, warming up, inspecting, configuring, and
 * testing Text-to-Image models running on a remote Google Colab GPU.
 */
class ColabStudioViewModel(
    private val settingsRepository: SettingsRepository,
    private val microRuntimeManager: MicroRuntimeManager,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _microRuntimeStatus = MutableStateFlow(microRuntimeManager.status())
    val microRuntimeStatus: StateFlow<MicroRuntimeStatus> = _microRuntimeStatus.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _busyActionLabel = MutableStateFlow<String?>(null)
    val busyActionLabel: StateFlow<String?> = _busyActionLabel.asStateFlow()

    private val _output = MutableStateFlow<String?>(null)
    val output: StateFlow<String?> = _output.asStateFlow()

    private val _inventory = MutableStateFlow(ColabRemoteInventory())
    val inventory: StateFlow<ColabRemoteInventory> = _inventory.asStateFlow()

    private val _galleryImages = MutableStateFlow<List<File>>(emptyList())
    val galleryImages: StateFlow<List<File>> = _galleryImages.asStateFlow()

    private val _latestGeneratedPath = MutableStateFlow<String?>(null)
    val latestGeneratedPath: StateFlow<String?> = _latestGeneratedPath.asStateFlow()

    init {
        refreshGallery()
    }

    fun refreshStatus() {
        _microRuntimeStatus.value = microRuntimeManager.status()
        refreshGallery()
    }

    fun refreshGallery() {
        val imagesDir = File(microRuntimeManager.workspaceDir, "images")
        if (!imagesDir.isDirectory) {
            _galleryImages.value = emptyList()
            return
        }
        val files = imagesDir.listFiles()
            ?.filter { file ->
                file.isFile && IMAGE_EXTENSIONS.any { ext -> file.name.endsWith(ext, ignoreCase = true) }
            }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        _galleryImages.value = files
    }

    fun setColabEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(enabled = enabled))
        }
    }

    fun setGpu(gpu: String) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(gpu = gpu))
        }
    }

    fun setSessionName(sessionName: String) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(
                current.copy(sessionName = ColabBridge.sanitizeSessionName(sessionName)),
            )
        }
    }

    fun selectModel(modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            val catalog = ColabBridge.findCatalogModel(trimmed)
            settingsRepository.setColabSettings(
                current.copy(
                    modelId = trimmed,
                    defaultSize = catalog?.defaultSize ?: current.defaultSize,
                ),
            )
            _output.value = "Selected active model: $trimmed"
        }
    }

    fun setDefaultSize(size: String) {
        if (size !in ColabBridge.SIZE_OPTIONS) return
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(defaultSize = size))
        }
    }

    fun setDefaultSteps(steps: Int) {
        val safe = if (steps <= 0) 0 else steps.coerceIn(1, 50)
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(defaultSteps = safe))
        }
    }

    fun setTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(current.copy(timeoutSeconds = seconds.coerceIn(60, 600)))
        }
    }

    fun saveHfToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.setColabHfToken(trimmed)
            _output.value = "HuggingFace token saved securely in Android Keystore."
        }
    }

    fun clearHfToken() {
        viewModelScope.launch {
            settingsRepository.setColabHfToken("")
            _output.value = "HuggingFace token cleared."
        }
    }

    fun installAndWarmUpModel(modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty() || _busy.value) return
        viewModelScope.launch {
            if (_busy.value) return@launch
            val current = settingsRepository.current().colab
            val catalog = ColabBridge.findCatalogModel(trimmed)
            settingsRepository.setColabSettings(
                current.copy(
                    modelId = trimmed,
                    defaultSize = catalog?.defaultSize ?: current.defaultSize,
                ),
            )
            val hfToken = settingsRepository.getColabHfToken().takeIf { it.isNotBlank() }
            val cmd = ColabBridge.buildInstallModelCommand(
                sessionName = current.sessionName,
                gpu = current.gpu,
                modelId = trimmed,
                hfToken = hfToken,
            )
            // Never include raw HF_TOKEN in labels, activity text, or logs.
            val label = "Installing model on Colab (${current.gpu})"
            _busy.value = true
            _busyActionLabel.value = "Installing $trimmed on ${current.gpu}…"
            _output.value = "Downloading & warming up $trimmed on Colab (${current.gpu})…"
            try {
                val result = microRuntimeManager.run(
                    command = cmd,
                    timeoutMs = INSTALL_MODEL_TIMEOUT_MS,
                    label = label,
                    activityTitle = "Colab Image Studio",
                    activityBadge = "installing",
                )
                if (result is RuntimeExecResult.Completed) {
                    val parsed = ColabBridge.parseRemoteInventory(result.stdout)
                    if (parsed.gpuInfo != null || parsed.loadedModelId != null || parsed.cachedModels.isNotEmpty()) {
                        _inventory.value = _inventory.value.copy(
                            gpuInfo = parsed.gpuInfo ?: _inventory.value.gpuInfo,
                            loadedModelId = parsed.loadedModelId ?: _inventory.value.loadedModelId,
                            diskFreeSummary = parsed.diskFreeSummary ?: _inventory.value.diskFreeSummary,
                            cachedModels = if (parsed.cachedModels.isNotEmpty()) parsed.cachedModels else _inventory.value.cachedModels,
                        )
                    }
                    if (result.isSuccess && ColabBridge.isModelReady(result.stdout)) {
                        _inventory.value = _inventory.value.copy(loadedModelId = trimmed)
                    }
                }
                _output.value = formatResult(result)
            } finally {
                _busy.value = false
                _busyActionLabel.value = null
                refreshStatus()
            }
        }
    }

    fun inspectColabCache() {
        if (_busy.value) return
        viewModelScope.launch {
            if (_busy.value) return@launch
            val session = settingsRepository.current().colab.sessionName
            _busy.value = true
            _busyActionLabel.value = "Inspecting Colab GPU & cache…"
            _output.value = "Inspecting Colab GPU, loaded model, and HuggingFace cache…"
            try {
                val result = microRuntimeManager.run(
                    command = ColabBridge.buildInspectModelsCommand(session),
                    timeoutMs = 60_000L,
                    label = "Inspect Colab models",
                    activityTitle = "Colab Image Studio",
                    activityBadge = "inspecting",
                )
                if (result is RuntimeExecResult.Completed && result.isSuccess) {
                    _inventory.value = ColabBridge.parseRemoteInventory(result.stdout)
                }
                _output.value = formatResult(result)
            } finally {
                _busy.value = false
                _busyActionLabel.value = null
                refreshStatus()
            }
        }
    }

    fun clearColabCache(modelId: String? = null) {
        if (_busy.value) return
        viewModelScope.launch {
            if (_busy.value) return@launch
            val session = settingsRepository.current().colab.sessionName
            _busy.value = true
            _busyActionLabel.value = "Clearing Colab model cache…"
            _output.value = if (modelId.isNullOrBlank()) {
                "Clearing HuggingFace model cache on Colab…"
            } else {
                "Clearing $modelId from Colab cache…"
            }
            try {
                val result = microRuntimeManager.run(
                    command = ColabBridge.buildClearModelCacheCommand(session, modelId),
                    timeoutMs = 60_000L,
                    label = "Clear Colab cache",
                    activityTitle = "Colab Image Studio",
                    activityBadge = "cleaning",
                )
                _output.value = formatResult(result)
                if (result is RuntimeExecResult.Completed && result.isSuccess) {
                    val inspect = microRuntimeManager.run(
                        command = ColabBridge.buildInspectModelsCommand(session),
                        timeoutMs = 60_000L,
                        label = "Refresh Colab cache",
                        activityTitle = "Colab Image Studio",
                        activityBadge = "inspecting",
                    )
                    if (inspect is RuntimeExecResult.Completed && inspect.isSuccess) {
                        _inventory.value = ColabBridge.parseRemoteInventory(inspect.stdout)
                    } else if (modelId == null || _inventory.value.loadedModelId == modelId) {
                        _inventory.value = _inventory.value.copy(loadedModelId = null)
                    }
                }
            } finally {
                _busy.value = false
                _busyActionLabel.value = null
                refreshStatus()
            }
        }
    }

    fun stopColabGpu() {
        if (_busy.value) return
        viewModelScope.launch {
            if (_busy.value) return@launch
            val session = settingsRepository.current().colab.sessionName
            _busy.value = true
            _busyActionLabel.value = "Stopping Colab GPU…"
            _output.value = "Stopping Colab session '$session'…"
            try {
                val result = microRuntimeManager.run(
                    command = ColabBridge.stopCommand(session),
                    timeoutMs = 45_000L,
                    label = "Stop Colab GPU",
                    activityTitle = "Colab Image Studio",
                    activityBadge = "stopping",
                )
                if (result is RuntimeExecResult.Completed && result.isSuccess) {
                    _inventory.value = _inventory.value.copy(loadedModelId = null, gpuInfo = null)
                }
                _output.value = formatResult(result)
            } finally {
                _busy.value = false
                _busyActionLabel.value = null
                refreshStatus()
            }
        }
    }

    fun generateTestImage(prompt: String, negativePrompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || _busy.value) return
        viewModelScope.launch {
            if (_busy.value) return@launch
            val colab = settingsRepository.current().colab
            val hfToken = settingsRepository.getColabHfToken().takeIf { it.isNotBlank() }
            val cmd = ColabBridge.buildGenerateCommand(
                sessionName = colab.sessionName,
                gpu = colab.gpu,
                modelId = colab.modelId,
                prompt = cleanPrompt,
                negativePrompt = negativePrompt.trim().takeIf { it.isNotEmpty() },
                size = colab.defaultSize,
                steps = colab.defaultSteps.takeIf { it > 0 },
                hfToken = hfToken,
            )
            val timeoutMs = colab.timeoutSeconds.coerceIn(60, 600) * 1_000L
            _busy.value = true
            _busyActionLabel.value = "Generating test image on ${colab.gpu}…"
            _output.value = "Generating image with ${colab.modelId} (${colab.defaultSize})…"
            try {
                val result = microRuntimeManager.run(
                    command = cmd,
                    timeoutMs = timeoutMs,
                    label = "Colab Image (${colab.gpu})",
                    activityTitle = "Colab Image Studio",
                    activityBadge = "generating",
                )
                if (result is RuntimeExecResult.Completed && result.isSuccess) {
                    val guestPath = ColabBridge.parseImagePath(result.stdout)
                    val hostPath = guestPath?.let { path ->
                        runCatching {
                            ColabBridge.mapGuestPathToHost(path, microRuntimeManager.workspaceDir)
                        }.getOrNull()
                    }
                    if (hostPath != null) {
                        _latestGeneratedPath.value = hostPath
                        refreshGallery()
                    }
                }
                _output.value = formatResult(result)
            } finally {
                _busy.value = false
                _busyActionLabel.value = null
                refreshStatus()
            }
        }
    }

    fun deleteGalleryImage(file: File) {
        viewModelScope.launch {
            runCatching {
                val imagesRoot = File(microRuntimeManager.workspaceDir, "images").canonicalFile
                val target = file.canonicalFile
                if (target.path.startsWith("${imagesRoot.path}/") && target.isFile) {
                    target.delete()
                    if (_latestGeneratedPath.value == target.absolutePath) {
                        _latestGeneratedPath.value = null
                    }
                }
            }
            refreshGallery()
        }
    }

    fun stopCurrentAction() {
        microRuntimeManager.stopCurrent()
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

    companion object {
        const val INSTALL_MODEL_TIMEOUT_MS = 900_000L
        private val IMAGE_EXTENSIONS = listOf(".png", ".jpg", ".jpeg", ".webp")
    }
}
