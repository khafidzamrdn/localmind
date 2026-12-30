package com.localmind.app.feature.colab

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localmind.app.core.domain.model.AppSettings
import com.localmind.app.core.domain.model.ColabLocalModel
import com.localmind.app.core.domain.repository.SettingsRepository
import com.localmind.app.core.runtime.MicroRuntimeManager
import com.localmind.app.core.runtime.MicroRuntimeStatus
import com.localmind.app.core.runtime.RuntimeExecResult
import com.localmind.app.core.tool.ColabBridge
import com.localmind.app.core.tool.ColabCachedModel
import com.localmind.app.core.tool.ColabRemoteInventory
import com.localmind.app.core.util.formatFileSize
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated controller for installing, uploading (resumable 16 MiB SHA-256 chunks),
 * warming up, inspecting, configuring, and testing Text-to-Image models running on
 * a remote Google Colab GPU.
 */
class ColabStudioViewModel(
    private val settingsRepository: SettingsRepository,
    private val microRuntimeManager: MicroRuntimeManager,
    private val contentResolver: ContentResolver,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _microRuntimeStatus = MutableStateFlow(microRuntimeManager.status())
    val microRuntimeStatus: StateFlow<MicroRuntimeStatus> = _microRuntimeStatus.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _busyActionLabel = MutableStateFlow<String?>(null)
    val busyActionLabel: StateFlow<String?> = _busyActionLabel.asStateFlow()

    private val _uploadProgress = MutableStateFlow<Float?>(null)
    val uploadProgress: StateFlow<Float?> = _uploadProgress.asStateFlow()

    private val _output = MutableStateFlow<String?>(null)
    val output: StateFlow<String?> = _output.asStateFlow()

    private val _inventory = MutableStateFlow(ColabRemoteInventory())
    val inventory: StateFlow<ColabRemoteInventory> = _inventory.asStateFlow()

    private val _galleryImages = MutableStateFlow<List<File>>(emptyList())
    val galleryImages: StateFlow<List<File>> = _galleryImages.asStateFlow()

    private val _latestGeneratedPath = MutableStateFlow<String?>(null)
    val latestGeneratedPath: StateFlow<String?> = _latestGeneratedPath.asStateFlow()

    private val uploadCancelRequested = AtomicBoolean(false)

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
                    modelFamilyHint = "AUTO",
                ),
            )
            _output.value = "Selected active model: $trimmed"
        }
    }

    fun importLocalModel(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val meta = withContext(Dispatchers.IO) { readUriMetadata(uri) }
            if (meta == null) {
                _output.value = "Could not inspect the selected file. Make sure read permission is available."
                return@launch
            }
            val (displayName, sizeBytes) = meta
            if (!ColabBridge.isSupportedLocalModelFile(displayName)) {
                _output.value = "Unsupported file format ($displayName). Choose a .safetensors, .ckpt, or .gguf file."
                return@launch
            }
            if (sizeBytes <= 0L) {
                _output.value = "Selected file appears empty or its size could not be read ($displayName)."
                return@launch
            }

            val remotePath = ColabBridge.remoteModelPathFor(displayName)
            val familyHint = ColabBridge.defaultFamilyHintFor(displayName, sizeBytes)
            val entry = ColabLocalModel(
                id = UUID.randomUUID().toString(),
                displayName = displayName,
                uriString = uri.toString(),
                sizeBytes = sizeBytes,
                remotePath = remotePath,
                familyHint = familyHint,
            )

            val current = settingsRepository.current().colab
            val filtered = current.localModels.filterNot {
                it.uriString == entry.uriString || it.remotePath == entry.remotePath
            }
            settingsRepository.setColabSettings(current.copy(localModels = listOf(entry) + filtered))
            _output.value = "Imported $displayName (${formatFileSize(sizeBytes)}) → ready to upload to $remotePath"
        }
    }

    fun updateLocalModelFamily(modelId: String, familyHint: String) {
        if (familyHint !in ColabBridge.FAMILY_HINTS) return
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            var updatedRemotePath: String? = null
            val updatedList = current.localModels.map { item ->
                if (item.id == modelId) {
                    updatedRemotePath = item.remotePath
                    item.copy(familyHint = familyHint)
                } else {
                    item
                }
            }
            val activeHint = if (updatedRemotePath != null && current.modelId == updatedRemotePath) {
                familyHint
            } else {
                current.modelFamilyHint
            }
            settingsRepository.setColabSettings(
                current.copy(localModels = updatedList, modelFamilyHint = activeHint),
            )
        }
    }

    fun removeLocalModel(modelId: String) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            val target = current.localModels.firstOrNull { it.id == modelId }
            val updatedList = current.localModels.filterNot { it.id == modelId }
            settingsRepository.setColabSettings(current.copy(localModels = updatedList))
            if (target != null) {
                _output.value = "Removed ${target.displayName} from list (original file on phone was kept)."
            }
        }
    }

    fun selectLocalModel(localModel: ColabLocalModel) {
        viewModelScope.launch {
            val current = settingsRepository.current().colab
            settingsRepository.setColabSettings(
                current.copy(
                    modelId = localModel.remotePath,
                    modelFamilyHint = localModel.familyHint,
                    defaultSize = if (localModel.familyHint == "SDXL" || localModel.familyHint == "FLUX_GGUF") {
                        "1024x1024"
                    } else {
                        current.defaultSize
                    },
                ),
            )
            _output.value = "Active Colab model set to ${localModel.remotePath} [${localModel.familyHint}]."
        }
    }

    fun uploadAndWarmUpLocalModel(localModel: ColabLocalModel) {
        if (_busy.value) return
        viewModelScope.launch {
            if (_busy.value) return@launch
            uploadCancelRequested.set(false)
            _busy.value = true
            _uploadProgress.value = 0f
            val chunkFile = File(microRuntimeManager.workspaceDir, "upload_chunk.bin")
            try {
                val current = settingsRepository.current().colab
                val hfToken = settingsRepository.getColabHfToken().takeIf { it.isNotBlank() }

                // Step 1: Probe remote Colab VM (start session if needed, check resume offset).
                _busyActionLabel.value = "Probing Colab VM for ${localModel.displayName}…"
                _output.value = "Checking remote Colab disk for ${localModel.remotePath}…"
                val probeResult = microRuntimeManager.run(
                    command = ColabBridge.buildUploadProbeCommand(
                        sessionName = current.sessionName,
                        gpu = current.gpu,
                        remotePath = localModel.remotePath,
                        expectedSizeBytes = localModel.sizeBytes,
                    ),
                    timeoutMs = 90_000L,
                    label = "Probe Colab upload",
                    activityTitle = "Colab Image Studio",
                    activityBadge = "probing",
                )
                if (uploadCancelRequested.get()) {
                    _output.value = "Upload stopped."
                    return@launch
                }
                if (probeResult !is RuntimeExecResult.Completed || !probeResult.isSuccess) {
                    _output.value = formatResult(probeResult)
                    return@launch
                }
                val probe = ColabBridge.parseUploadProbe(probeResult.stdout)
                if (probe == null) {
                    _output.value = "Could not parse upload probe response.\n${formatResult(probeResult)}"
                    return@launch
                }

                // Step 2: Stream 16 MiB SHA-256 verified chunks if not already complete on Colab.
                if (probe.state != "COMPLETE") {
                    val totalSize = localModel.sizeBytes
                    val chunkSize = ColabBridge.UPLOAD_CHUNK_BYTES
                    val totalChunks = ((totalSize + chunkSize - 1L) / chunkSize).toInt().coerceAtLeast(1)
                    var offset = probe.offsetBytes.coerceIn(0L, totalSize)
                    val remotePartPath = "${localModel.remotePath}.part"

                    if (probe.state == "RESUME" && offset > 0L) {
                        _output.value = "Resuming upload at ${formatFileSize(offset)} / ${formatFileSize(totalSize)}…"
                    }

                    val uri = Uri.parse(localModel.uriString)
                    val inputOpened = withContext(Dispatchers.IO) {
                        runCatching { contentResolver.openInputStream(uri) }.getOrNull()
                    }
                    if (inputOpened == null) {
                        _output.value = "Cannot open ${localModel.displayName}. Please re-import the file."
                        return@launch
                    }

                    inputOpened.use { input ->
                        if (offset > 0L) {
                            val skipped = withContext(Dispatchers.IO) { skipFully(input, offset) }
                            if (!skipped) {
                                _output.value = "Could not seek to resume offset ${formatFileSize(offset)}."
                                return@launch
                            }
                        }

                        var chunkIndex = (offset / chunkSize).toInt()
                        while (offset < totalSize) {
                            if (uploadCancelRequested.get()) {
                                _output.value = "Upload paused at ${formatFileSize(offset)} / ${formatFileSize(totalSize)} (resumable)."
                                return@launch
                            }
                            chunkIndex++
                            val expectedLen = minOf(chunkSize.toLong(), totalSize - offset).toInt()
                            val chunkMeta = withContext(Dispatchers.IO) {
                                writeNextChunk(input, chunkFile, expectedLen)
                            }
                            if (chunkMeta == null || chunkMeta.first <= 0) {
                                _output.value = "Unexpected end of file while reading chunk $chunkIndex."
                                return@launch
                            }
                            val (bytesRead, sha256Hex) = chunkMeta
                            val pct = ((offset.toDouble() / totalSize.toDouble()) * 100.0).toInt().coerceIn(0, 99)
                            _uploadProgress.value = (offset.toFloat() / totalSize.toFloat()).coerceIn(0f, 0.99f)
                            _busyActionLabel.value =
                                "Uploading chunk $chunkIndex/$totalChunks ($pct%) · ${formatFileSize(offset)} / ${formatFileSize(totalSize)}"

                            val chunkCmd = ColabBridge.buildUploadChunkCommand(
                                sessionName = current.sessionName,
                                remotePartPath = remotePartPath,
                                chunkSha256Hex = sha256Hex,
                                expectedOffsetBytes = offset,
                            )

                            var chunkOk = false
                            var lastChunkResult: RuntimeExecResult? = null
                            for (attempt in 1..3) {
                                if (uploadCancelRequested.get()) {
                                    _output.value = "Upload paused at ${formatFileSize(offset)} / ${formatFileSize(totalSize)} (resumable)."
                                    return@launch
                                }
                                val res = microRuntimeManager.run(
                                    command = chunkCmd,
                                    timeoutMs = 300_000L,
                                    label = "Upload chunk $chunkIndex/$totalChunks",
                                    activityTitle = "Colab Image Studio",
                                    activityBadge = "$pct%",
                                )
                                lastChunkResult = res
                                if (res is RuntimeExecResult.Completed && res.isSuccess && ColabBridge.isChunkAppended(res.stdout)) {
                                    chunkOk = true
                                    break
                                }
                                if (res is RuntimeExecResult.Cancelled || uploadCancelRequested.get()) {
                                    _output.value = "Upload paused at ${formatFileSize(offset)} / ${formatFileSize(totalSize)} (resumable)."
                                    return@launch
                                }
                            }
                            if (!chunkOk) {
                                _output.value = buildString {
                                    append("Chunk $chunkIndex/$totalChunks failed at ${formatFileSize(offset)} / ${formatFileSize(totalSize)}. ")
                                    append("Tap Upload & Warm Up again to resume.\n")
                                    lastChunkResult?.let { append(formatResult(it)) }
                                }
                                return@launch
                            }

                            offset += bytesRead.toLong()
                            _uploadProgress.value = (offset.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f)
                        }
                    }

                    // Step 3: Atomically finalize partial upload on Colab.
                    _busyActionLabel.value = "Finalizing ${localModel.displayName} on Colab…"
                    val finResult = microRuntimeManager.run(
                        command = ColabBridge.buildUploadFinalizeCommand(
                            sessionName = current.sessionName,
                            remotePath = localModel.remotePath,
                            expectedSizeBytes = localModel.sizeBytes,
                        ),
                        timeoutMs = 60_000L,
                        label = "Finalize Colab upload",
                        activityTitle = "Colab Image Studio",
                        activityBadge = "finalizing",
                    )
                    if (finResult !is RuntimeExecResult.Completed || !finResult.isSuccess || !ColabBridge.isUploadFinalized(finResult.stdout)) {
                        _output.value = "Finalize failed:\n${formatResult(finResult)}"
                        return@launch
                    }
                }

                // Step 4: Set active and warm-load into Colab GPU RAM.
                _uploadProgress.value = null
                settingsRepository.setColabSettings(
                    current.copy(
                        modelId = localModel.remotePath,
                        modelFamilyHint = localModel.familyHint,
                        defaultSize = if (localModel.familyHint == "SDXL" || localModel.familyHint == "FLUX_GGUF") {
                            "1024x1024"
                        } else {
                            current.defaultSize
                        },
                    ),
                )
                _busyActionLabel.value = "Loading ${localModel.displayName} into ${current.gpu}…"
                _output.value = "Upload complete! Warming up ${localModel.remotePath} [${localModel.familyHint}] on ${current.gpu}…"
                val warmResult = microRuntimeManager.run(
                    command = ColabBridge.buildInstallModelCommand(
                        sessionName = current.sessionName,
                        gpu = current.gpu,
                        modelId = localModel.remotePath,
                        hfToken = hfToken,
                        familyHint = localModel.familyHint,
                    ),
                    timeoutMs = INSTALL_MODEL_TIMEOUT_MS,
                    label = "Warm up ${localModel.displayName}",
                    activityTitle = "Colab Image Studio",
                    activityBadge = "loading",
                )
                if (warmResult is RuntimeExecResult.Completed) {
                    val parsed = ColabBridge.parseRemoteInventory(warmResult.stdout)
                    val cached = _inventory.value.cachedModels.toMutableList()
                    if (cached.none { it.id == localModel.remotePath }) {
                        cached += ColabCachedModel(id = localModel.remotePath, sizeBytes = localModel.sizeBytes)
                    }
                    _inventory.value = _inventory.value.copy(
                        gpuInfo = parsed.gpuInfo ?: _inventory.value.gpuInfo,
                        loadedModelId = if (warmResult.isSuccess && ColabBridge.isModelReady(warmResult.stdout)) {
                            localModel.remotePath
                        } else {
                            parsed.loadedModelId ?: _inventory.value.loadedModelId
                        },
                        diskFreeSummary = parsed.diskFreeSummary ?: _inventory.value.diskFreeSummary,
                        cachedModels = cached,
                    )
                }
                _output.value = formatResult(warmResult)
            } finally {
                runCatching { if (chunkFile.exists()) chunkFile.delete() }
                _uploadProgress.value = null
                _busy.value = false
                _busyActionLabel.value = null
                uploadCancelRequested.set(false)
                refreshStatus()
            }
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
                    modelFamilyHint = "AUTO",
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
                "Clearing HuggingFace & uploaded model cache on Colab…"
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
                    _inventory.value = _inventory.value.copy(loadedModelId = null, gpuInfo = null, cachedModels = emptyList())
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
                familyHint = colab.modelFamilyHint.takeIf { it != "AUTO" },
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
        uploadCancelRequested.set(true)
        microRuntimeManager.stopCurrent()
    }

    private fun readUriMetadata(uri: Uri): Pair<String, Long>? = runCatching {
        var name: String? = null
        var size = -1L
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        val finalName = name?.trim()?.takeIf { it.isNotEmpty() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
            ?: "model.safetensors"
        if (size <= 0L) {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) size = afd.length
            }
        }
        finalName to size
    }.getOrNull()

    private fun skipFully(input: InputStream, bytesToSkip: Long): Boolean {
        var remaining = bytesToSkip
        val discard = ByteArray(64 * 1024)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = input.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
                if (read <= 0) return false
                remaining -= read.toLong()
            }
        }
        return true
    }

    private fun writeNextChunk(
        input: InputStream,
        target: File,
        maxBytes: Int,
    ): Pair<Int, String>? = runCatching {
        target.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var totalRead = 0
        FileOutputStream(target, false).use { out ->
            while (totalRead < maxBytes) {
                val want = minOf(buffer.size, maxBytes - totalRead)
                val n = input.read(buffer, 0, want)
                if (n < 0) break
                if (n > 0) {
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    totalRead += n
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        totalRead to hex
    }.getOrNull()

    private fun formatResult(result: RuntimeExecResult): String = when (result) {
        is RuntimeExecResult.Completed -> {
            val out = listOf(result.stdout.trim(), result.stderr.trim())
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (out.isNotEmpty()) ColabBridge.stripAnsi(out) else "exit ${result.exitCode}"
        }
        is RuntimeExecResult.Failed -> buildString {
            append(ColabBridge.stripAnsi(result.message))
            result.hint?.let { append("\n").append(ColabBridge.stripAnsi(it)) }
        }
        is RuntimeExecResult.TimedOut -> buildString {
            append("Timed out after ${result.timeoutMs / 1000}s.")
            if (result.stdout.isNotBlank()) append("\n").append(ColabBridge.stripAnsi(result.stdout.trim()))
            if (result.stderr.isNotBlank()) append("\n").append(ColabBridge.stripAnsi(result.stderr.trim()))
        }
        is RuntimeExecResult.Cancelled -> "Stopped."
    }

    companion object {
        const val INSTALL_MODEL_TIMEOUT_MS = 900_000L
        private val IMAGE_EXTENSIONS = listOf(".png", ".jpg", ".jpeg", ".webp")
    }
}
