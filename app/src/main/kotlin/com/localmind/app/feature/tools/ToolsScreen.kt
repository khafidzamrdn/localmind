package com.localmind.app.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.R
import com.localmind.app.core.ui.components.KeyValueRow
import com.localmind.app.core.ui.components.PanelCard
import com.localmind.app.core.ui.components.ScreenHeader
import com.localmind.app.core.ui.components.ScreenSectionTitle
import com.localmind.app.core.ui.components.StatusBadge
import com.localmind.app.core.ui.components.TechnicalDivider
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.LocalMindSpacing
import com.localmind.app.core.ui.theme.MonoIdStyle
import com.localmind.app.core.ui.theme.MonoMetricStyle

@Composable
fun ToolsScreen(
    viewModel: ToolsViewModel,
    onOpenWorkspace: () -> Unit,
    onOpenTermux: () -> Unit,
    onOpenProviders: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val grant by viewModel.workspaceGrant.collectAsStateWithLifecycle()
    val termuxStatus by viewModel.termuxStatus.collectAsStateWithLifecycle()
    val extras = LocalMindExtras.current

    val workspaceActive = grant != null && grant!!.fileToolsEnabled
    val termuxActive = settings.toolsEnabled && termuxStatus.ready

    LaunchedEffect(Unit) { viewModel.refreshTermuxStatus() }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = LocalMindSpacing.lg, end = LocalMindSpacing.lg, bottom = LocalMindSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(LocalMindSpacing.sm),
    ) {
        item(key = "header") {
            ScreenHeader(
                title = "Tools",
                subtitle = "Tool registry, permissions & execution policy",
                modifier = Modifier.padding(horizontal = 0.dp),
            )
        }

        // Workspace File Tools
        item(key = "ws-panel") {
            PanelCard(
                borderColor = if (workspaceActive) extras.success.copy(alpha = 0.45f) else extras.border,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lm_folder),
                        contentDescription = null,
                        tint = if (workspaceActive) MaterialTheme.colorScheme.primary else extras.mutedText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Workspace File Tools", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = grant?.let { "/${it.displayName} · SAF grant" } ?: "No folder granted",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                    Switch(
                        checked = grant?.fileToolsEnabled == true,
                        enabled = grant != null,
                        onCheckedChange = viewModel::setWorkspaceToolsEnabled,
                    )
                }
                TechnicalDivider()
                ToolRegistryRow("file_list", if (workspaceActive) "auto read" else "off", workspaceActive, extras.success, extras.mutedText)
                TechnicalDivider()
                ToolRegistryRow("file_read", if (workspaceActive) "auto read" else "off", workspaceActive, extras.success, extras.mutedText)
                TechnicalDivider()
                ToolRegistryRow("file_search", if (workspaceActive) "auto read" else "off", workspaceActive, extras.success, extras.mutedText)
                TechnicalDivider()
                ToolRegistryRow("file_write", if (workspaceActive) "approval" else "off", workspaceActive, extras.warning, extras.mutedText)
                TechnicalDivider()
                ToolRegistryRow("file_delete", if (workspaceActive) "confirm" else "off", workspaceActive, extras.warning, extras.mutedText)
                TechnicalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Scoped · anti path traversal",
                        style = MonoMetricStyle,
                        color = extras.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenWorkspace) {
                        Text(if (grant == null) "Choose folder →" else "Open Explorer →")
                    }
                }
            }
        }

        // Termux Shell Bridge
        item(key = "termux-panel") {
            PanelCard(
                borderColor = if (termuxActive) extras.success.copy(alpha = 0.45f) else extras.border,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lm_terminal),
                        contentDescription = null,
                        tint = if (termuxActive) extras.success else extras.mutedText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Termux Shell Bridge", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "termux_run · ${termuxStatus.versionName ?: "not installed"}",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                    Switch(
                        checked = settings.toolsEnabled,
                        enabled = termuxStatus.ready || settings.toolsEnabled,
                        onCheckedChange = viewModel::setTermuxEnabled,
                    )
                }
                TechnicalDivider()
                KeyValueRow(
                    label = "Bridge status",
                    value = termuxStatus.headline,
                    valueColor = when {
                        termuxStatus.ready -> extras.success
                        termuxStatus.installed -> extras.warning
                        else -> extras.mutedText
                    },
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "RUN_COMMAND permission",
                    value = if (termuxStatus.permissionGranted) "GRANTED" else "NOT GRANTED",
                    valueColor = if (termuxStatus.permissionGranted) extras.success else extras.warning,
                )
                TechnicalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (termuxActive) "Hard-block list enforced" else "Disabled by default",
                        style = MonoMetricStyle,
                        color = extras.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenTermux) {
                        Text("Open Console →")
                    }
                }
            }
        }

        // Web Fetch Tool (opt-in)
        item(key = "web-panel") {
            PanelCard(
                borderColor = if (settings.webFetchEnabled) extras.warning.copy(alpha = 0.55f) else extras.border,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lm_globe),
                        contentDescription = null,
                        tint = if (settings.webFetchEnabled) extras.warning else extras.mutedText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Web Fetch", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "web_fetch · public HTTP/HTTPS GET",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                    Switch(
                        checked = settings.webFetchEnabled,
                        onCheckedChange = viewModel::setWebFetchEnabled,
                    )
                }
                TechnicalDivider()
                Text(
                    text = "Lets local or API models request a public URL and receive cleaned plain text (max 4,000 chars). " +
                        "Local/private IPs are blocked and every fetch always requires your tap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = extras.mutedText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }

        // Execution Policy
        item(key = "policy-title") { ScreenSectionTitle("Execution policy") }
        item(key = "policy-panel") {
            PanelCard {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Smart auto-run (read-only)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Auto-run safe reads (file_list, file_read, file_search, ls/cat/git status). Writes, deletes & web_fetch always prompt.",
                            style = MaterialTheme.typography.labelSmall,
                            color = extras.mutedText,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = settings.agentAutoReadOnly,
                        onCheckedChange = viewModel::setAutoReadOnly,
                    )
                }
                TechnicalDivider()
                KeyValueRow(label = "Step budget per request", value = "6 steps")
                TechnicalDivider()
                KeyValueRow(label = "Consecutive failure stop", value = "2 failures")
                TechnicalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Configure cloud / Vikey endpoints",
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenProviders) {
                        Text("API Providers →")
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolRegistryRow(
    name: String,
    badgeText: String,
    active: Boolean,
    activeColor: androidx.compose.ui.graphics.Color,
    inactiveColor: androidx.compose.ui.graphics.Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MonoIdStyle,
            color = if (active) MaterialTheme.colorScheme.onSurface else inactiveColor,
            modifier = Modifier.weight(1f),
        )
        StatusBadge(
            text = badgeText,
            color = if (active) activeColor else inactiveColor,
        )
    }
}
