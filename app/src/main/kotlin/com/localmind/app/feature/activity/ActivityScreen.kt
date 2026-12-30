package com.localmind.app.feature.activity

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.R
import com.localmind.app.core.domain.model.InferenceSource
import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t
import com.localmind.app.core.inference.ModelRuntimeState
import com.localmind.app.core.tool.ToolStatus
import com.localmind.app.core.ui.components.EmptyState
import com.localmind.app.core.ui.components.KeyValueRow
import com.localmind.app.core.ui.components.LogConsoleBlock
import com.localmind.app.core.ui.components.MetricBar
import com.localmind.app.core.ui.components.OneUiCollapsingScaffold
import com.localmind.app.core.ui.components.OneUiSectionLabel
import com.localmind.app.core.ui.components.PanelCard
import com.localmind.app.core.ui.components.StatusBadge
import com.localmind.app.core.ui.components.TechnicalDivider
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.LocalMindSpacing
import com.localmind.app.core.ui.theme.MonoIdStyle
import com.localmind.app.core.ui.theme.MonoMetricStyle
import com.localmind.app.core.util.formatFileSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityScreen(
    viewModel: ActivityViewModel,
    modifier: Modifier = Modifier,
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val grant by viewModel.workspaceGrant.collectAsStateWithLifecycle()
    val runtime by viewModel.runtimeState.collectAsStateWithLifecycle()
    val memory by viewModel.memory.collectAsStateWithLifecycle()
    val microRuntimeReady by viewModel.microRuntimeReady.collectAsStateWithLifecycle()

    var filter by remember { mutableStateOf(ActivityFilter.ALL) }
    var expandedId by remember { mutableStateOf<Long?>(null) }

    val extras = LocalMindExtras.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) { viewModel.refresh() }

    val okCount = remember(entries) { entries.count { it.status == ToolStatus.OK } }
    val failCount = remember(entries) { entries.count { it.status == ToolStatus.ERROR || it.status == ToolStatus.TIMEOUT } }
    val blockCount = remember(entries) { entries.count { it.status == ToolStatus.BLOCKED || it.status == ToolStatus.DECLINED } }

    val filtered = remember(entries, filter) {
        when (filter) {
            ActivityFilter.ALL -> entries
            ActivityFilter.OK -> entries.filter { it.status == ToolStatus.OK }
            ActivityFilter.ERROR -> entries.filter { it.status == ToolStatus.ERROR || it.status == ToolStatus.TIMEOUT || it.status == ToolStatus.CANCELLED }
            ActivityFilter.BLOCKED -> entries.filter { it.status == ToolStatus.BLOCKED }
            ActivityFilter.DECLINED -> entries.filter { it.status == ToolStatus.DECLINED }
        }
    }

    val activeProvider = providers.firstOrNull { it.id == settings.activeProviderId }
    val engineSummary = when {
        settings.inferenceSource == InferenceSource.REMOTE && activeProvider != null ->
            "${activeProvider.name} · ${settings.activeRemoteModelId ?: "API"}"
        runtime is ModelRuntimeState.Loaded ->
            "Loaded · ${(runtime as ModelRuntimeState.Loaded).backendId}"
        runtime is ModelRuntimeState.Loading ->
            "Loading ${(runtime as ModelRuntimeState.Loading).percent}%"
        runtime is ModelRuntimeState.Failed ->
            "Error"
        else -> viewModel.backendName
    }
    val ramUsedFraction = if (memory.totalBytes > 0) {
        ((memory.totalBytes - memory.availableBytes).toFloat() / memory.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    OneUiCollapsingScaffold(
        title = t(UiKey.activityTitle),
        subtitle = t(UiKey.activitySubtitle),
        modifier = modifier,
        bottomContentPadding = 160.dp,
    ) {
        // Counters strip
        item(key = "counts") {
            Row(horizontalArrangement = Arrangement.spacedBy(LocalMindSpacing.sm)) {
                MetricTile(
                    label = t(UiKey.activityCompleted),
                    value = okCount.toString(),
                    tone = extras.success,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = t(UiKey.activityFailed),
                    value = failCount.toString(),
                    tone = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = t(UiKey.activityBlockSkip),
                    value = blockCount.toString(),
                    tone = extras.warning,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Live system status panel
        item(key = "system-title") { OneUiSectionLabel(t(UiKey.activitySystemStatus)) }
        item(key = "system") {
            PanelCard {
                KeyValueRow(
                    label = t(UiKey.activityEngine),
                    value = engineSummary,
                    valueColor = when (runtime) {
                        is ModelRuntimeState.Loading -> extras.running
                        is ModelRuntimeState.Failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                TechnicalDivider()
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = t(UiKey.activityDeviceRam),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = t(
                                UiKey.activityFreeOf,
                                formatFileSize(memory.availableBytes),
                                formatFileSize(memory.totalBytes),
                            ),
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    MetricBar(
                        fraction = ramUsedFraction,
                        color = if (ramUsedFraction > 0.85f) extras.warning else extras.success,
                    )
                }
                TechnicalDivider()
                KeyValueRow(
                    label = t(UiKey.activityCapabilities),
                    value = buildString {
                        append(if (grant?.fileToolsEnabled == true) "WS:ON" else "WS:OFF")
                        append(" · ")
                        append(if (settings.toolsEnabled && microRuntimeReady) "RT:ON" else "RT:OFF")
                        append(" · ")
                        append(if (settings.webFetchEnabled) "WEB:ON" else "WEB:OFF")
                    },
                )
            }
        }

        // Filter row
        item(key = "logs-title") { OneUiSectionLabel(t(UiKey.activityToolLog, filtered.size)) }
        item(key = "filters") {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ActivityFilter.entries.forEach { option ->
                    val label = when (option) {
                        ActivityFilter.ALL -> t(UiKey.activityFilterAll)
                        ActivityFilter.OK -> t(UiKey.activityFilterOk)
                        ActivityFilter.ERROR -> t(UiKey.activityFilterError)
                        ActivityFilter.BLOCKED -> t(UiKey.activityFilterBlocked)
                        ActivityFilter.DECLINED -> t(UiKey.activityFilterDeclined)
                    }
                    FilterChip(
                        selected = filter == option,
                        onClick = { filter = option },
                        label = { Text(label, style = MonoMetricStyle) },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty") {
                PanelCard {
                    Column(modifier = Modifier.padding(vertical = 24.dp, horizontal = 16.dp)) {
                        Text(
                            text = if (entries.isEmpty()) {
                                t(UiKey.activityEmptyTitle)
                            } else {
                                t(UiKey.activityEmptyFiltered)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = t(UiKey.activityEmptyBody),
                            style = MaterialTheme.typography.bodySmall,
                            color = extras.mutedText,
                        )
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { entry ->
                val expanded = expandedId == entry.id
                val statusColor = when (entry.status) {
                    ToolStatus.OK -> extras.success
                    ToolStatus.DECLINED -> extras.mutedText
                    ToolStatus.BLOCKED, ToolStatus.ERROR -> MaterialTheme.colorScheme.error
                    ToolStatus.TIMEOUT, ToolStatus.CANCELLED -> extras.warning
                }
                PanelCard(
                    borderColor = if (expanded) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else extras.border,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedId = if (expanded) null else entry.id }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = entry.toolName,
                                    style = MonoIdStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = formatTimestamp(entry.createdAt),
                                    style = MonoMetricStyle,
                                    color = extras.mutedText,
                                )
                                if (entry.result?.auto == true) {
                                    Text(
                                        text = "· auto",
                                        style = MonoMetricStyle,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = entry.target,
                                style = MonoMetricStyle,
                                color = extras.mutedText,
                                maxLines = if (expanded) 4 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        StatusBadge(
                            text = entry.result?.exitCode?.let { "${entry.status.label} ($it)" } ?: entry.status.label,
                            color = statusColor,
                        )
                    }
                    if (expanded) {
                        TechnicalDivider()
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val out = entry.result?.stdout.orEmpty()
                            val err = entry.result?.stderr.orEmpty()
                            val note = entry.result?.note.orEmpty()
                            if (out.isNotBlank()) {
                                LogConsoleBlock(text = out, textColor = MaterialTheme.colorScheme.onSurface)
                            }
                            if (err.isNotBlank()) {
                                LogConsoleBlock(text = err, textColor = MaterialTheme.colorScheme.error)
                            }
                            if (note.isNotBlank()) {
                                Text(text = note, style = MonoMetricStyle, color = extras.mutedText)
                            }
                            if (out.isBlank() && err.isBlank() && note.isBlank()) {
                                LogConsoleBlock(text = entry.rawFallback.take(1_200))
                            }
                            val copyPayload = listOf(out, err, note).filter { it.isNotBlank() }.joinToString("\n")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(
                                    onClick = { clipboard.setText(AnnotatedString(copyPayload.ifBlank { entry.rawFallback })) },
                                ) {
                                    Text(t(UiKey.activityCopyLog))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    tone: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    PanelCard(modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MonoMetricStyle,
                color = LocalMindExtras.current.mutedText,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = tone,
            )
        }
    }
}

private fun formatTimestamp(millis: Long): String {
    if (millis <= 0L) return "--:--"
    return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(millis))
}
