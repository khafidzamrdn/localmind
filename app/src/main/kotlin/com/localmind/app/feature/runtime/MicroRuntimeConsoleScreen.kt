package com.localmind.app.feature.runtime

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.R
import com.localmind.app.core.runtime.AlpineReleaseSpec
import com.localmind.app.core.runtime.RuntimeExecResult
import com.localmind.app.core.runtime.RuntimePresets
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
import java.util.Locale

@Composable
fun MicroRuntimeConsoleScreen(
    viewModel: MicroRuntimeConsoleViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val installing by viewModel.installing.collectAsStateWithLifecycle()
    val installProgress by viewModel.installProgress.collectAsStateWithLifecycle()
    val installError by viewModel.installError.collectAsStateWithLifecycle()
    val installingPresetId by viewModel.installingPresetId.collectAsStateWithLifecycle()
    val cacheMessage by viewModel.cacheMessage.collectAsStateWithLifecycle()
    val command by viewModel.command.collectAsStateWithLifecycle()
    val timeoutSeconds by viewModel.timeoutSeconds.collectAsStateWithLifecycle()
    val running by viewModel.running.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()

    val extras = LocalMindExtras.current
    var showResetDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Micro Runtime?") },
            text = {
                Text(
                    "This removes the installed Alpine rootfs and runtime caches. " +
                        "Files inside /workspace are preserved.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        viewModel.uninstallAlpine()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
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
                        contentDescription = "Back to tools",
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Micro Runtime",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Alpine Linux ARM64 · PRoot internal runtime",
                        style = MaterialTheme.typography.bodySmall,
                        color = extras.mutedText,
                    )
                }
                StatusBadge(
                    text = status.headline,
                    color = when {
                        status.ready -> extras.success
                        !status.abiSupported || !status.binaries.ready -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    },
                )
            }
        }

        item(key = "status-label") { OneUiSectionLabel("Runtime & storage") }
        item(key = "status-card") {
            PanelCard(
                borderColor = if (status.ready) extras.success.copy(alpha = 0.45f) else extras.glassBorder,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lm_terminal),
                        contentDescription = null,
                        tint = if (status.ready) extras.success else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Alpine ${status.alpineVersion ?: AlpineReleaseSpec.VERSION} · PRoot",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "On-demand foreground service · shell_run backend",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                }
                TechnicalDivider()
                KeyValueRow(
                    label = "Device ABI",
                    value = if (status.abiSupported) "arm64-v8a" else "UNSUPPORTED",
                    valueColor = if (status.abiSupported) extras.success else MaterialTheme.colorScheme.error,
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "PRoot binaries",
                    value = "${status.binaries.presentCount}/4 " + if (status.binaries.ready) "READY" else "MISSING",
                    valueColor = if (status.binaries.ready) extras.success else MaterialTheme.colorScheme.error,
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "Active shell",
                    value = when {
                        !status.installed -> "—"
                        status.hasBash -> "/bin/bash"
                        else -> "/bin/sh (busybox)"
                    },
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "Rootfs / Workspace",
                    value = if (status.installed) {
                        "${formatFileSize(status.storage.rootfsBytes)} / ${formatFileSize(status.storage.workspaceBytes)}"
                    } else {
                        "—"
                    },
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "APK cache / Temp",
                    value = "${formatFileSize(status.storage.apkCacheBytes)} / ${formatFileSize(status.storage.tempBytes)}",
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "Total runtime disk",
                    value = formatFileSize(status.storage.totalBytes),
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "DNS",
                    value = status.dnsSummary,
                )

                if (installing) {
                    TechnicalDivider()
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val progress = installProgress
                        LinearProgressIndicator(
                            progress = { ((progress?.percent ?: 0) / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = progress?.let { "${it.stage.name} · ${it.percent}% · ${it.detail}" }
                                ?: "Preparing Alpine download…",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                }

                cacheMessage?.let { msg ->
                    TechnicalDivider()
                    Text(
                        text = msg,
                        style = MonoMetricStyle,
                        color = extras.success,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                installError?.let { error ->
                    TechnicalDivider()
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }

                TechnicalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!status.installed) {
                        Button(
                            onClick = viewModel::installAlpine,
                            enabled = status.abiSupported && status.binaries.ready && !installing,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (installing) "Installing…" else "Install Alpine (3.9 MB)")
                        }
                    } else {
                        OutlinedButton(
                            onClick = viewModel::refreshStatus,
                            enabled = !running && !installing,
                        ) {
                            Text("Refresh")
                        }
                        OutlinedButton(
                            onClick = viewModel::clearCaches,
                            enabled = !running && !installing,
                        ) {
                            Text("Clear cache")
                        }
                        TextButton(
                            onClick = { showResetDialog = true },
                            enabled = !running && !installing,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Reset", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        item(key = "presets-label") { OneUiSectionLabel("Package presets") }
        item(key = "presets-card") {
            PanelCard {
                RuntimePresets.ALL.forEachIndexed { index, preset ->
                    if (index > 0) TechnicalDivider()
                    val presetInstalled = preset.id in status.installedPresetIds
                    val isBusyThis = installingPresetId == preset.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "${preset.summary} · ${preset.approxDisk}",
                                style = MonoMetricStyle,
                                color = extras.mutedText,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (presetInstalled) {
                            StatusBadge(text = "INSTALLED", color = extras.success)
                        } else if (isBusyThis) {
                            StatusBadge(text = "INSTALLING", color = MaterialTheme.colorScheme.primary)
                        } else {
                            OutlinedButton(
                                onClick = { viewModel.installPreset(preset) },
                                enabled = status.ready && !running && !installing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Install", style = MonoMetricStyle)
                            }
                        }
                    }
                }
            }
        }

        item(key = "console-label") { OneUiSectionLabel("Run a command") }
        item(key = "console-card") {
            PanelCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Quick tests (tap to fill, then tap Run)",
                        style = MaterialTheme.typography.labelMedium,
                        color = extras.mutedText,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MicroRuntimeConsoleViewModel.QUICK_TESTS.forEach { (label, presetCmd) ->
                            FilterChip(
                                selected = command.trim() == presetCmd,
                                onClick = { viewModel.onCommandChange(presetCmd) },
                                enabled = !running,
                                label = { Text(label, style = MonoMetricStyle) },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = command,
                        onValueChange = viewModel::onCommandChange,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 8,
                        enabled = !running,
                        textStyle = MonoIdStyle,
                        label = { Text("Command (cwd /workspace)") },
                        placeholder = { Text("uname -a") },
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Timeout",
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.mutedText,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        listOf(15, 30, 60, 180).forEach { seconds ->
                            FilterChip(
                                selected = timeoutSeconds == seconds,
                                onClick = { viewModel.setTimeoutSeconds(seconds) },
                                enabled = !running,
                                label = { Text("${seconds}s", style = MonoMetricStyle) },
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (running) {
                            Button(
                                onClick = viewModel::stop,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Stop,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Stop")
                            }
                        } else {
                            Button(
                                onClick = viewModel::run,
                                enabled = status.ready && command.isNotBlank() && !installing,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Run")
                            }
                        }
                        if (result != null && !running) {
                            TextButton(onClick = viewModel::clearOutput) { Text("Clear output") }
                        }
                    }

                    if (!status.ready) {
                        Text(
                            text = "Install Alpine above before running commands.",
                            style = MaterialTheme.typography.labelSmall,
                            color = extras.warning,
                        )
                    }
                    Text(
                        text = "AI Agent shell_run uses this runtime when enabled in Tools. Room DB, DataStore, and API keys are never mounted inside Alpine.",
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                    )
                }
            }
        }

        result?.let { output ->
            item(key = "result-label") { OneUiSectionLabel("Result") }
            item(key = "result-card") { RuntimeResultCard(output) }
        }
    }
}

@Composable
private fun RuntimeResultCard(output: RuntimeExecResult) {
    val extras = LocalMindExtras.current
    val clipboard = LocalClipboardManager.current

    val copyText = when (output) {
        is RuntimeExecResult.Completed -> listOf(output.stdout, output.stderr)
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        is RuntimeExecResult.Failed -> listOfNotNull(output.message, output.hint).joinToString("\n")
        is RuntimeExecResult.TimedOut -> listOfNotNull(
            "Timed out after ${output.timeoutMs / 1000}s",
            output.hint,
            output.stdout.takeIf { it.isNotBlank() },
            output.stderr.takeIf { it.isNotBlank() },
        ).joinToString("\n")
        is RuntimeExecResult.Cancelled -> listOfNotNull(
            "Stopped after ${String.format(Locale.US, "%.1f s", output.durationMs / 1000.0)}",
            output.stdout.takeIf { it.isNotBlank() },
            output.stderr.takeIf { it.isNotBlank() },
        ).joinToString("\n")
    }

    PanelCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (output) {
                is RuntimeExecResult.Completed -> {
                    ResultHeader(
                        badgeText = "exit ${output.exitCode}",
                        badgeColor = if (output.isSuccess) extras.success else MaterialTheme.colorScheme.error,
                        metaText = String.format(Locale.US, "%.2f s", output.durationMs / 1000.0),
                        canCopy = copyText.isNotBlank(),
                        onCopy = { clipboard.setText(AnnotatedString(copyText)) },
                    )
                    if (output.stdout.isNotBlank()) {
                        OutputBlock("stdout", output.stdout, output.stdoutTruncated)
                    }
                    if (output.stderr.isNotBlank()) {
                        OutputBlock("stderr", output.stderr, output.stderrTruncated, MaterialTheme.colorScheme.error)
                    }
                    if (output.stdout.isBlank() && output.stderr.isBlank()) {
                        Text(
                            text = "Command completed without output.",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                }

                is RuntimeExecResult.Failed -> {
                    StatusBadge("FAILED", MaterialTheme.colorScheme.error)
                    Text(output.message, style = MaterialTheme.typography.bodySmall)
                    output.hint?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = extras.warning)
                    }
                }

                is RuntimeExecResult.TimedOut -> {
                    ResultHeader(
                        badgeText = "TIMEOUT",
                        badgeColor = extras.warning,
                        metaText = "${output.timeoutMs / 1000}s limit",
                        canCopy = copyText.isNotBlank(),
                        onCopy = { clipboard.setText(AnnotatedString(copyText)) },
                    )
                    output.hint?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = extras.mutedText)
                    }
                    if (output.stdout.isNotBlank()) OutputBlock("stdout (partial)", output.stdout, false)
                    if (output.stderr.isNotBlank()) {
                        OutputBlock("stderr (partial)", output.stderr, false, MaterialTheme.colorScheme.error)
                    }
                }

                is RuntimeExecResult.Cancelled -> {
                    ResultHeader(
                        badgeText = "STOPPED",
                        badgeColor = extras.warning,
                        metaText = String.format(Locale.US, "%.2f s", output.durationMs / 1000.0),
                        canCopy = copyText.isNotBlank(),
                        onCopy = { clipboard.setText(AnnotatedString(copyText)) },
                    )
                    if (output.stdout.isNotBlank()) OutputBlock("stdout (partial)", output.stdout, false)
                    if (output.stderr.isNotBlank()) {
                        OutputBlock("stderr (partial)", output.stderr, false, MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultHeader(
    badgeText: String,
    badgeColor: Color,
    metaText: String,
    canCopy: Boolean,
    onCopy: () -> Unit,
) {
    val extras = LocalMindExtras.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusBadge(text = badgeText, color = badgeColor)
        Spacer(Modifier.width(8.dp))
        Text(
            text = metaText,
            style = MonoMetricStyle,
            color = extras.mutedText,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCopy, enabled = canCopy) {
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("Copy")
        }
    }
}

@Composable
private fun OutputBlock(
    label: String,
    text: String,
    truncated: Boolean,
    tone: Color = MaterialTheme.colorScheme.onSurface,
) {
    val extras = LocalMindExtras.current
    val display = if (text.length > MAX_DISPLAY_CHARS) text.take(MAX_DISPLAY_CHARS) else text
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, style = MonoMetricStyle, color = extras.mutedText)
        LogConsoleBlock(text = display, textColor = tone)
        if (truncated || display.length < text.length) {
            Text(
                text = "Output truncated for display.",
                style = MaterialTheme.typography.labelSmall,
                color = extras.mutedText,
            )
        }
    }
}

private const val MAX_DISPLAY_CHARS = 12_000
