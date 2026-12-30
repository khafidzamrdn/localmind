package com.localmind.app.feature.colab

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.core.domain.model.ColabLocalModel
import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t
import com.localmind.app.core.tool.ColabBridge
import com.localmind.app.core.tool.ColabImageModel
import com.localmind.app.core.ui.components.KeyValueRow
import com.localmind.app.core.ui.components.LogConsoleBlock
import com.localmind.app.core.ui.components.OneUiSectionLabel
import com.localmind.app.core.ui.components.PanelCard
import com.localmind.app.core.ui.components.StatusBadge
import com.localmind.app.core.ui.components.TechnicalDivider
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.MonoIdStyle
import com.localmind.app.core.ui.theme.MonoMetricStyle
import com.localmind.app.core.util.formatFileSize
import java.io.File

@Composable
fun ColabStudioScreen(
    viewModel: ColabStudioViewModel,
    onBack: () -> Unit,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val microStatus by viewModel.microRuntimeStatus.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val busyActionLabel by viewModel.busyActionLabel.collectAsStateWithLifecycle()
    val uploadProgress by viewModel.uploadProgress.collectAsStateWithLifecycle()
    val output by viewModel.output.collectAsStateWithLifecycle()
    val inventory by viewModel.inventory.collectAsStateWithLifecycle()
    val galleryImages by viewModel.galleryImages.collectAsStateWithLifecycle()

    val extras = LocalMindExtras.current
    val colab = settings.colab
    val canRunColab = microStatus.ready && microStatus.colabCliInstalled && microStatus.colabSignedIn

    val localModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::importLocalModel) }

    var sessionDraft by remember(colab.sessionName) { mutableStateOf(colab.sessionName) }
    var customModelDraft by remember { mutableStateOf("") }
    var hfTokenDraft by remember { mutableStateOf("") }
    var testPromptDraft by remember { mutableStateOf("") }
    var testNegativeDraft by remember { mutableStateOf("") }
    var confirmClearCache by remember { mutableStateOf(false) }
    var pendingDeleteFile by remember { mutableStateOf<File?>(null) }
    var viewerFile by remember { mutableStateOf<File?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text(t(UiKey.colabClearCacheTitle)) },
            text = { Text(t(UiKey.colabClearCacheBody)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearCache = false
                        viewModel.clearColabCache(null)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text(t(UiKey.colabClearCache)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) { Text(t(UiKey.actionCancel)) }
            },
        )
    }

    pendingDeleteFile?.let { fileToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFile = null },
            title = { Text(t(UiKey.colabDeleteImageTitle)) },
            text = { Text(t(UiKey.colabDeleteImageBody, fileToDelete.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteFile = null
                        viewModel.deleteGalleryImage(fileToDelete)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text(t(UiKey.actionDelete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFile = null }) { Text(t(UiKey.actionCancel)) }
            },
        )
    }

    viewerFile?.let { file ->
        FullscreenImageDialog(
            file = file,
            onDismiss = { viewerFile = null },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = t(UiKey.actionBack),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = t(UiKey.colabStudioTitle),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = t(UiKey.colabStudioSubtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = extras.mutedText,
                    )
                }
            }
        }

        if (busy) {
            item(key = "busy-banner") {
                PanelCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = busyActionLabel ?: t(UiKey.commonLoading),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = viewModel::stopCurrentAction,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                            ) { Text(t(UiKey.actionStop)) }
                        }
                        val progress = uploadProgress
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        // Quick Start 3-Step Guide (simple UX)
        item(key = "quick-start") {
            PanelCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = t(UiKey.colabQuickStartTitle),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(t(UiKey.colabQuickStart1), style = MaterialTheme.typography.bodySmall, color = extras.mutedText)
                    Text(t(UiKey.colabQuickStart2), style = MaterialTheme.typography.bodySmall, color = extras.mutedText)
                    Text(t(UiKey.colabQuickStart3), style = MaterialTheme.typography.bodySmall, color = extras.mutedText)
                }
            }
        }

        // 1. Runtime & Session
        item(key = "session-label") { OneUiSectionLabel(t(UiKey.colabRuntimeSession)) }
        item(key = "session-card") {
            PanelCard {
                KeyValueRow(
                    label = t(UiKey.toolsColabCli),
                    value = if (microStatus.colabCliInstalled) t(UiKey.toolsInstalled) else t(UiKey.toolsNotInstalled),
                    valueColor = if (microStatus.colabCliInstalled) extras.success else extras.mutedText,
                )
                TechnicalDivider()
                KeyValueRow(
                    label = t(UiKey.colabGoogleAccount),
                    value = if (microStatus.colabSignedIn) t(UiKey.toolsSignedIn) else t(UiKey.toolsNotSignedIn),
                    valueColor = if (microStatus.colabSignedIn) extras.success else extras.warning,
                )
                if (!canRunColab) {
                    TechnicalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when {
                                !microStatus.ready -> t(UiKey.toolsInstallAlpineFirst)
                                !microStatus.colabCliInstalled -> t(UiKey.toolsInstallColabCli)
                                else -> t(UiKey.toolsNotSignedIn)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = extras.warning,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onOpenTools) { Text(t(UiKey.colabGoToTools)) }
                    }
                }
                TechnicalDivider()
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t(UiKey.colabEnableInChat), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = t(UiKey.colabEnableInChatBody),
                            style = MaterialTheme.typography.labelSmall,
                            color = extras.mutedText,
                        )
                    }
                    Switch(
                        checked = colab.enabled,
                        enabled = microStatus.ready || colab.enabled,
                        onCheckedChange = viewModel::setColabEnabled,
                    )
                }
                TechnicalDivider()
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = t(UiKey.toolsGpuAccelerator),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.GPU_OPTIONS.forEach { gpu ->
                            FilterChip(
                                selected = colab.gpu == gpu,
                                onClick = { viewModel.setGpu(gpu) },
                                enabled = !busy,
                                label = { Text(gpu, style = MonoMetricStyle) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = sessionDraft,
                        onValueChange = { sessionDraft = it },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(t(UiKey.toolsSessionName)) },
                        textStyle = MonoIdStyle,
                        trailingIcon = {
                            if (sessionDraft.trim() != colab.sessionName && sessionDraft.isNotBlank()) {
                                TextButton(onClick = { viewModel.setSessionName(sessionDraft) }) {
                                    Text(t(UiKey.actionSave))
                                }
                            }
                        },
                    )
                }

                if (inventory.gpuInfo != null || inventory.loadedModelId != null || inventory.diskFreeSummary != null) {
                    TechnicalDivider()
                    inventory.gpuInfo?.let { gpu ->
                        KeyValueRow(label = t(UiKey.colabRemoteGpu), value = gpu, valueColor = extras.success)
                        TechnicalDivider()
                    }
                    inventory.loadedModelId?.let { loaded ->
                        KeyValueRow(label = t(UiKey.colabLoadedInGpu), value = loaded, valueColor = MaterialTheme.colorScheme.primary)
                        TechnicalDivider()
                    }
                    inventory.diskFreeSummary?.let { disk ->
                        KeyValueRow(label = t(UiKey.colabRemoteDisk), value = disk)
                        TechnicalDivider()
                    }
                } else {
                    TechnicalDivider()
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TextButton(
                        onClick = viewModel::inspectColabCache,
                        enabled = canRunColab && !busy,
                    ) { Text(t(UiKey.colabInspectGpuCache)) }
                    TextButton(
                        onClick = viewModel::stopColabGpu,
                        enabled = canRunColab && !busy,
                    ) { Text(t(UiKey.toolsStopGpu), color = MaterialTheme.colorScheme.error) }
                }
            }
        }

        // 2. Local model files (import to Colab)
        item(key = "local-models-label") { OneUiSectionLabel(t(UiKey.colabLocalModelsTitle)) }
        item(key = "local-models-import") {
            PanelCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = t(UiKey.colabLocalModelsBody),
                        style = MaterialTheme.typography.bodySmall,
                        color = extras.mutedText,
                    )
                    Button(
                        onClick = { localModelLauncher.launch(arrayOf("*/*")) },
                        enabled = !busy,
                    ) { Text(t(UiKey.colabImportModelFile)) }
                }
            }
        }
        items(colab.localModels, key = { "local-${it.id}" }) { localModel ->
            val isActive = colab.modelId == localModel.remotePath
            val isLoaded = inventory.loadedModelId == localModel.remotePath
            val isOnColab = inventory.cachedModels.any {
                it.id.equals(localModel.remotePath, ignoreCase = true) ||
                    it.id.equals(localModel.displayName, ignoreCase = true)
            }
            LocalModelCard(
                model = localModel,
                isActive = isActive,
                isLoaded = isLoaded,
                isOnColab = isOnColab,
                canRunColab = canRunColab,
                busy = busy,
                onSelectFamily = { hint -> viewModel.updateLocalModelFamily(localModel.id, hint) },
                onUploadAndWarmUp = { viewModel.uploadAndWarmUpLocalModel(localModel) },
                onUseOnColab = { viewModel.selectLocalModel(localModel) },
                onRemove = { viewModel.removeLocalModel(localModel.id) },
            )
        }

        // 3. Curated Model Catalog
        item(key = "catalog-label") { OneUiSectionLabel(t(UiKey.colabCatalogTitle)) }
        items(ColabBridge.MODEL_CATALOG, key = { it.id }) { model ->
            val isActive = colab.modelId.equals(model.id, ignoreCase = true)
            val isLoaded = inventory.loadedModelId?.equals(model.id, ignoreCase = true) == true
            val cachedEntry = inventory.cachedModels.firstOrNull { it.id.equals(model.id, ignoreCase = true) }
            ModelCatalogCard(
                model = model,
                isActive = isActive,
                isLoaded = isLoaded,
                cachedBytes = cachedEntry?.sizeBytes,
                canRunColab = canRunColab,
                busy = busy,
                onSelect = { viewModel.selectModel(model.id) },
                onInstallAndWarmUp = { viewModel.installAndWarmUpModel(model.id) },
                onStop = viewModel::stopCurrentAction,
            )
        }

        // 4. Custom Model & Generation Defaults
        item(key = "custom-label") { OneUiSectionLabel(t(UiKey.colabCustomDefaultsTitle)) }
        item(key = "custom-card") {
            PanelCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = customModelDraft,
                        onValueChange = { customModelDraft = it },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(t(UiKey.colabCustomModelLabel)) },
                        placeholder = { Text("owner/repo or https://.../model.safetensors") },
                        textStyle = MonoIdStyle,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.selectModel(customModelDraft) },
                            enabled = !busy && customModelDraft.isNotBlank(),
                        ) { Text(t(UiKey.colabSelect)) }
                        Button(
                            onClick = { viewModel.installAndWarmUpModel(customModelDraft) },
                            enabled = canRunColab && !busy && customModelDraft.isNotBlank(),
                        ) { Text(t(UiKey.colabInstallWarmUp)) }
                    }
                }
                TechnicalDivider()
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = t(UiKey.colabDefaultSize),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.SIZE_OPTIONS.forEach { size ->
                            FilterChip(
                                selected = colab.defaultSize == size,
                                onClick = { viewModel.setDefaultSize(size) },
                                enabled = !busy,
                                label = { Text(size, style = MonoMetricStyle) },
                            )
                        }
                    }

                    Text(
                        text = t(UiKey.colabDefaultSteps),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.STEP_OPTIONS.forEach { step ->
                            FilterChip(
                                selected = colab.defaultSteps == step,
                                onClick = { viewModel.setDefaultSteps(step) },
                                enabled = !busy,
                                label = { Text(if (step == 0) t(UiKey.colabAutoSteps) else "$step", style = MonoMetricStyle) },
                            )
                        }
                    }

                    Text(
                        text = t(UiKey.colabGenTimeout),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.TIMEOUT_OPTIONS_SECONDS.forEach { sec ->
                            FilterChip(
                                selected = colab.timeoutSeconds == sec,
                                onClick = { viewModel.setTimeoutSeconds(sec) },
                                enabled = !busy,
                                label = { Text("${sec}s", style = MonoMetricStyle) },
                            )
                        }
                    }
                }
                TechnicalDivider()
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = t(UiKey.colabHfTokenTitle),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (colab.hasHfToken) {
                            StatusBadge(text = "KEYSTORE", color = extras.success)
                        }
                    }
                    Text(
                        text = t(UiKey.colabHfTokenBody),
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                    )
                    OutlinedTextField(
                        value = hfTokenDraft,
                        onValueChange = { hfTokenDraft = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("hf_...") },
                        textStyle = MonoIdStyle,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                viewModel.saveHfToken(hfTokenDraft)
                                hfTokenDraft = ""
                            },
                            enabled = hfTokenDraft.isNotBlank(),
                        ) { Text(t(UiKey.actionSave)) }
                        if (colab.hasHfToken) {
                            TextButton(onClick = viewModel::clearHfToken) {
                                Text(t(UiKey.actionDelete), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                TechnicalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (inventory.cachedModels.isEmpty()) {
                            "Remote HF cache"
                        } else {
                            "${inventory.cachedModels.size} cached model(s)"
                        },
                        style = MonoMetricStyle,
                        color = extras.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { confirmClearCache = true },
                        enabled = canRunColab && !busy,
                    ) {
                        Text(t(UiKey.colabClearCache), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        // 5. Test Generator
        item(key = "test-label") { OneUiSectionLabel(t(UiKey.colabTestGeneratorTitle)) }
        item(key = "test-card") {
            PanelCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = t(
                            UiKey.colabActiveSummary,
                            colab.modelId,
                            colab.defaultSize,
                            if (colab.defaultSteps == 0) t(UiKey.colabAutoSteps) else "${colab.defaultSteps}",
                        ),
                        style = MonoMetricStyle,
                        color = extras.mutedText,
                    )
                    OutlinedTextField(
                        value = testPromptDraft,
                        onValueChange = { testPromptDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                        enabled = !busy,
                        label = { Text(t(UiKey.colabPromptLabel)) },
                        placeholder = { Text("minimalist developer desk at night, soft blue light") },
                    )
                    OutlinedTextField(
                        value = testNegativeDraft,
                        onValueChange = { testNegativeDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        label = { Text(t(UiKey.colabNegativePromptLabel)) },
                        placeholder = { Text("blurry, low quality, watermark") },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { viewModel.generateTestImage(testPromptDraft, testNegativeDraft) },
                            enabled = canRunColab && !busy && testPromptDraft.isNotBlank(),
                        ) { Text(t(UiKey.colabGenerateTestImage)) }
                        if (busy) {
                            OutlinedButton(
                                onClick = viewModel::stopCurrentAction,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                            ) { Text(t(UiKey.actionStop)) }
                        }
                    }
                    if (!output.isNullOrBlank()) {
                        LogConsoleBlock(
                            text = ColabBridge.formatTailLog(output.orEmpty(), 3_500),
                            textColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // 6. Generated Images Gallery
        item(key = "gallery-label") {
            OneUiSectionLabel(t(UiKey.colabGalleryTitle, galleryImages.size))
        }
        if (galleryImages.isEmpty()) {
            item(key = "gallery-empty") {
                PanelCard {
                    Text(
                        text = t(UiKey.colabGalleryEmpty),
                        style = MaterialTheme.typography.bodySmall,
                        color = extras.mutedText,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(galleryImages, key = { it.absolutePath }) { file ->
                GalleryImageCard(
                    file = file,
                    onOpen = { viewerFile = file },
                    onDelete = { pendingDeleteFile = file },
                )
            }
        }
    }
}

@Composable
private fun LocalModelCard(
    model: ColabLocalModel,
    isActive: Boolean,
    isLoaded: Boolean,
    isOnColab: Boolean,
    canRunColab: Boolean,
    busy: Boolean,
    onSelectFamily: (String) -> Unit,
    onUploadAndWarmUp: () -> Unit,
    onUseOnColab: () -> Unit,
    onRemove: () -> Unit,
) {
    val extras = LocalMindExtras.current
    PanelCard(
        borderColor = when {
            isLoaded -> extras.success.copy(alpha = 0.55f)
            isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else -> extras.glassBorder
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${formatFileSize(model.sizeBytes)} · ${model.remotePath}",
                        style = MonoIdStyle,
                        color = extras.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    isLoaded -> StatusBadge(text = "IN GPU", color = extras.success)
                    isActive -> StatusBadge(text = "ACTIVE", color = MaterialTheme.colorScheme.primary)
                }
            }

            if (isOnColab) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadge(text = "ON COLAB", color = extras.success)
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ColabBridge.FAMILY_HINTS.forEach { hint ->
                    FilterChip(
                        selected = model.familyHint == hint,
                        onClick = { onSelectFamily(hint) },
                        enabled = !busy,
                        label = { Text(hint, style = MonoMetricStyle) },
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onUploadAndWarmUp,
                    enabled = canRunColab && !busy,
                ) { Text(t(UiKey.colabUploadWarmUp)) }
                OutlinedButton(
                    onClick = onUseOnColab,
                    enabled = !busy,
                ) { Text(t(UiKey.colabUseOnColab)) }
                TextButton(
                    onClick = onRemove,
                    enabled = !busy,
                ) {
                    Text(t(UiKey.colabRemove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun ModelCatalogCard(
    model: ColabImageModel,
    isActive: Boolean,
    isLoaded: Boolean,
    cachedBytes: Long?,
    canRunColab: Boolean,
    busy: Boolean,
    onSelect: () -> Unit,
    onInstallAndWarmUp: () -> Unit,
    onStop: () -> Unit,
) {
    val extras = LocalMindExtras.current
    PanelCard(
        borderColor = when {
            isLoaded -> extras.success.copy(alpha = 0.55f)
            isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else -> extras.glassBorder
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(model.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = model.id,
                        style = MonoIdStyle,
                        color = extras.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isLoaded) {
                    StatusBadge(text = "IN GPU", color = extras.success)
                } else if (isActive) {
                    StatusBadge(text = "ACTIVE", color = MaterialTheme.colorScheme.primary)
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusBadge(text = model.family, color = MaterialTheme.colorScheme.primary)
                StatusBadge(text = model.styleTag, color = extras.mutedText)
                StatusBadge(text = model.approxSize, color = extras.mutedText)
                StatusBadge(text = model.minGpu, color = extras.mutedText)
                if (cachedBytes != null) {
                    StatusBadge(text = "CACHED ${formatFileSize(cachedBytes)}", color = extras.success)
                }
                if (model.requiresHfToken) {
                    StatusBadge(text = "HF TOKEN", color = extras.warning)
                }
            }

            Text(
                text = model.summary,
                style = MaterialTheme.typography.bodySmall,
                color = extras.mutedText,
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isActive) {
                    OutlinedButton(onClick = {}, enabled = false) { Text(t(UiKey.colabSelected)) }
                } else {
                    OutlinedButton(onClick = onSelect, enabled = !busy) { Text(t(UiKey.colabSelect)) }
                }
                Button(
                    onClick = onInstallAndWarmUp,
                    enabled = canRunColab && !busy,
                ) { Text(t(UiKey.colabInstallWarmUp)) }
                if (busy && isActive) {
                    TextButton(onClick = onStop) {
                        Text(t(UiKey.actionStop), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryImageCard(
    file: File,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val extras = LocalMindExtras.current
    val bitmap = remember(file.absolutePath, file.lastModified()) {
        loadSampledBitmap(file.absolutePath, maxDim = 640)
    }

    PanelCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MonoIdStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatFileSize(file.length()),
                    style = MonoMetricStyle,
                    color = extras.mutedText,
                )
            }
            IconButton(
                onClick = { shareImageFile(context, file) },
            ) {
                Icon(imageVector = Icons.Outlined.Share, contentDescription = "Share image")
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete image",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun FullscreenImageDialog(
    file: File,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap = remember(file.absolutePath, file.lastModified()) {
        loadSampledBitmap(file.absolutePath, maxDim = 1600)
    } ?: return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = Color.Black.copy(alpha = 0.94f),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                ) {
                    Button(onClick = { shareImageFile(context, file) }) { Text("Share") }
                    TextButton(onClick = onDismiss) { Text("Close", color = Color.White) }
                }
            }
        }
    }
}

private fun shareImageFile(context: android.content.Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val mime = when {
            file.name.endsWith(".jpg", true) || file.name.endsWith(".jpeg", true) -> "image/jpeg"
            file.name.endsWith(".webp", true) -> "image/webp"
            else -> "image/png"
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share generated image"))
    }
}

private fun loadSampledBitmap(path: String, maxDim: Int): Bitmap? = runCatching {
    val file = File(path)
    if (!file.exists() || !file.canRead()) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(path, opts)
}.getOrNull()
