package com.localmind.app.feature.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.R
import com.localmind.app.core.runtime.RuntimePresets
import com.localmind.app.core.tool.ColabBridge
import com.localmind.app.core.ui.components.KeyValueRow
import com.localmind.app.core.ui.components.LogConsoleBlock
import com.localmind.app.core.ui.components.OneUiCollapsingScaffold
import com.localmind.app.core.ui.components.OneUiSectionLabel
import com.localmind.app.core.ui.components.PanelCard
import com.localmind.app.core.ui.components.StatusBadge
import com.localmind.app.core.ui.components.TechnicalDivider
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.MonoIdStyle
import com.localmind.app.core.ui.theme.MonoMetricStyle
import com.localmind.app.core.util.formatFileSize

@Composable
fun ToolsScreen(
    viewModel: ToolsViewModel,
    onOpenWorkspace: () -> Unit,
    onOpenMicroRuntime: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenColabStudio: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val grant by viewModel.workspaceGrant.collectAsStateWithLifecycle()
    val microStatus by viewModel.microRuntimeStatus.collectAsStateWithLifecycle()
    val colabBusy by viewModel.colabBusy.collectAsStateWithLifecycle()
    val colabOutput by viewModel.colabOutput.collectAsStateWithLifecycle()
    val colabAuthUrl by viewModel.colabAuthUrl.collectAsStateWithLifecycle()
    val colabAccountEmail by viewModel.colabAccountEmail.collectAsStateWithLifecycle()
    val extras = LocalMindExtras.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var colabModelDraft by remember(settings.colab.modelId) { mutableStateOf(settings.colab.modelId) }
    var colabSessionDraft by remember(settings.colab.sessionName) { mutableStateOf(settings.colab.sessionName) }
    var colabAuthCodeDraft by remember(colabAuthUrl) { mutableStateOf("") }

    val workspaceActive = grant != null && grant!!.fileToolsEnabled
    val shellActive = settings.toolsEnabled && microStatus.ready
    val colabActive = settings.colab.enabled && microStatus.ready

    LaunchedEffect(Unit) {
        viewModel.refreshMicroRuntimeStatus()
    }

    OneUiCollapsingScaffold(
        title = "Tools",
        subtitle = "Opt-in developer capabilities & approval gates",
        modifier = modifier,
        bottomContentPadding = 160.dp,
    ) {
        item(key = "cap-title") { OneUiSectionLabel("Agent capabilities") }

        // Workspace File Tools
        item(key = "ws-panel") {
            PanelCard(
                borderColor = if (workspaceActive) extras.success.copy(alpha = 0.45f) else extras.glassBorder,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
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
                        .padding(horizontal = 16.dp, vertical = 6.dp),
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

        // Micro Runtime (Alpine + PRoot, internal)
        item(key = "micro-runtime-panel") {
            PanelCard(
                borderColor = if (shellActive) extras.success.copy(alpha = 0.45f) else extras.glassBorder,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lm_terminal),
                        contentDescription = null,
                        tint = if (shellActive) extras.success else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Micro Runtime (Alpine)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "shell_run · Alpine ${microStatus.alpineVersion ?: "3.25.1"} · arm64",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                    Switch(
                        checked = settings.toolsEnabled,
                        enabled = microStatus.ready || settings.toolsEnabled,
                        onCheckedChange = viewModel::setShellToolsEnabled,
                    )
                }
                TechnicalDivider()
                KeyValueRow(
                    label = "Runtime status",
                    value = microStatus.headline,
                    valueColor = when {
                        microStatus.ready -> extras.success
                        !microStatus.abiSupported || !microStatus.binaries.ready -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    },
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "PRoot binaries",
                    value = "${microStatus.binaries.presentCount}/4 " +
                        if (microStatus.binaries.ready) "READY" else "MISSING",
                    valueColor = if (microStatus.binaries.ready) extras.success else MaterialTheme.colorScheme.error,
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "Shell / Presets",
                    value = buildString {
                        append(
                            when {
                                !microStatus.installed -> "—"
                                microStatus.hasBash -> "bash"
                                else -> "sh"
                            },
                        )
                        val names = RuntimePresets.ALL
                            .filter { it.id in microStatus.installedPresetIds }
                            .joinToString(" · ") { it.name.substringBefore(' ') }
                        if (names.isNotEmpty()) append(" ($names)")
                    },
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "Runtime disk",
                    value = if (microStatus.installed) formatFileSize(microStatus.storage.totalBytes) else "—",
                )
                TechnicalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (shellActive) "Agent shell_run active" else "Isolated · /workspace",
                        style = MonoMetricStyle,
                        color = extras.mutedText,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenMicroRuntime) {
                        Text("Console & Packages →")
                    }
                }
            }
        }

        // Google Colab CLI & Text-to-Image Bridge (opt-in)
        item(key = "colab-title") { OneUiSectionLabel("Google Colab CLI") }
        item(key = "colab-panel") {
            PanelCard(
                borderColor = when {
                    colabActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    microStatus.colabSignedIn -> extras.success.copy(alpha = 0.45f)
                    else -> extras.glassBorder
                },
            ) {
                // Account & CLI Access
                KeyValueRow(
                    label = "Colab CLI",
                    value = if (microStatus.colabCliInstalled) "INSTALLED" else "NOT INSTALLED",
                    valueColor = if (microStatus.colabCliInstalled) extras.success else extras.mutedText,
                )
                TechnicalDivider()
                KeyValueRow(
                    label = "Account",
                    value = when {
                        microStatus.colabSignedIn && !colabAccountEmail.isNullOrBlank() -> "Signed in · $colabAccountEmail"
                        microStatus.colabSignedIn -> "Signed in"
                        else -> "Not signed in"
                    },
                    valueColor = if (microStatus.colabSignedIn) extras.success else extras.warning,
                )
                TechnicalDivider()
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when {
                        !microStatus.ready -> {
                            Text(
                                text = "Install Alpine in Micro Runtime first to use Google Colab CLI.",
                                style = MaterialTheme.typography.labelSmall,
                                color = extras.mutedText,
                            )
                        }
                        !microStatus.colabCliInstalled -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = viewModel::installColabCli,
                                    enabled = !colabBusy,
                                ) {
                                    Text(if (colabBusy) "Installing…" else "Install Colab CLI")
                                }
                                if (colabBusy) {
                                    OutlinedButton(
                                        onClick = viewModel::stopColabAction,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                    ) {
                                        Text("Stop")
                                    }
                                }
                            }
                            Text(
                                text = "Installs python3, py3-pip, and google-colab-cli inside Micro Runtime (~90 MB).",
                                style = MaterialTheme.typography.labelSmall,
                                color = extras.mutedText,
                            )
                        }
                        colabAuthUrl != null -> {
                            val pendingUrl = colabAuthUrl.orEmpty()
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        runCatching {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(pendingUrl))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(intent)
                                        }
                                    },
                                    enabled = !colabBusy,
                                ) {
                                    Text("1. Open Google Login")
                                }
                                OutlinedButton(
                                    onClick = { clipboard.setText(AnnotatedString(pendingUrl)) },
                                    enabled = !colabBusy,
                                ) {
                                    Text("Copy URL")
                                }
                            }
                            Text(
                                text = "Google displays 'Sign in to the gcloud CLI' — approve and copy the authorization code.",
                                style = MaterialTheme.typography.labelSmall,
                                color = extras.mutedText,
                            )
                            OutlinedTextField(
                                value = colabAuthCodeDraft,
                                onValueChange = { colabAuthCodeDraft = it },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !colabBusy,
                                label = { Text("2. Paste authorization code") },
                                textStyle = MonoIdStyle,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { viewModel.finishColabLogin(colabAuthCodeDraft) },
                                    enabled = !colabBusy && colabAuthCodeDraft.isNotBlank(),
                                ) {
                                    Text(if (colabBusy) "Signing in…" else "Complete Login")
                                }
                                if (colabBusy) {
                                    OutlinedButton(
                                        onClick = viewModel::stopColabAction,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                    ) {
                                        Text("Stop")
                                    }
                                } else {
                                    TextButton(onClick = viewModel::cancelColabLogin) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                        !microStatus.colabSignedIn -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = viewModel::startColabLogin,
                                    enabled = !colabBusy,
                                ) {
                                    Text(if (colabBusy) "Preparing…" else "Sign in with Google")
                                }
                                if (colabBusy) {
                                    OutlinedButton(
                                        onClick = viewModel::stopColabAction,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                    ) {
                                        Text("Stop")
                                    }
                                }
                            }
                            Text(
                                text = "Credentials are stored inside Micro Runtime's private headless keyring (0600).",
                                style = MaterialTheme.typography.labelSmall,
                                color = extras.mutedText,
                            )
                        }
                        else -> {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = viewModel::checkColabWhoami,
                                    enabled = !colabBusy,
                                ) { Text("Whoami") }
                                TextButton(
                                    onClick = viewModel::listColabSessions,
                                    enabled = !colabBusy,
                                ) { Text("Sessions") }
                                TextButton(
                                    onClick = viewModel::checkColabUsage,
                                    enabled = !colabBusy,
                                ) { Text("Usage") }
                                TextButton(
                                    onClick = viewModel::startColabSession,
                                    enabled = !colabBusy,
                                ) { Text("Start VM") }
                                TextButton(
                                    onClick = viewModel::checkColabStatus,
                                    enabled = !colabBusy,
                                ) { Text("Status") }
                                TextButton(
                                    onClick = viewModel::stopColabSession,
                                    enabled = !colabBusy,
                                ) { Text("Stop GPU", color = MaterialTheme.colorScheme.error) }
                                TextButton(
                                    onClick = viewModel::logoutColab,
                                    enabled = !colabBusy,
                                ) { Text("Sign out", color = MaterialTheme.colorScheme.error) }
                                if (colabBusy) {
                                    OutlinedButton(
                                        onClick = viewModel::stopColabAction,
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                    ) {
                                        Text("Stop")
                                    }
                                }
                            }
                        }
                    }
                }

                TechnicalDivider()

                // Text-to-Image Bridge
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lm_image),
                        contentDescription = null,
                        tint = if (colabActive) MaterialTheme.colorScheme.primary else extras.mutedText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Text-to-Image via Colab", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "image_generate · ${settings.colab.gpu} · ${settings.colab.timeoutSeconds}s timeout",
                            style = MonoMetricStyle,
                            color = extras.mutedText,
                        )
                    }
                    Switch(
                        checked = settings.colab.enabled,
                        enabled = microStatus.ready || settings.colab.enabled,
                        onCheckedChange = viewModel::setColabEnabled,
                    )
                }
                TechnicalDivider()
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "GPU accelerator",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.GPU_OPTIONS.forEach { gpu ->
                            FilterChip(
                                selected = settings.colab.gpu == gpu,
                                onClick = { viewModel.setColabGpu(gpu) },
                                label = { Text(gpu, style = MonoMetricStyle) },
                            )
                        }
                    }

                    Text(
                        text = "Diffusers model ID",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.MODEL_PRESETS.forEach { (label, id) ->
                            FilterChip(
                                selected = settings.colab.modelId == id,
                                onClick = {
                                    colabModelDraft = id
                                    viewModel.setColabModel(id)
                                },
                                label = { Text(label, style = MonoMetricStyle) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = colabModelDraft,
                        onValueChange = { colabModelDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("HuggingFace model ID") },
                        textStyle = MonoIdStyle,
                        trailingIcon = {
                            if (colabModelDraft.trim() != settings.colab.modelId && colabModelDraft.isNotBlank()) {
                                TextButton(onClick = { viewModel.setColabModel(colabModelDraft) }) {
                                    Text("Save")
                                }
                            }
                        },
                    )

                    OutlinedTextField(
                        value = colabSessionDraft,
                        onValueChange = { colabSessionDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Colab session name (-s)") },
                        textStyle = MonoIdStyle,
                        trailingIcon = {
                            if (colabSessionDraft.trim() != settings.colab.sessionName && colabSessionDraft.isNotBlank()) {
                                TextButton(onClick = { viewModel.setColabSession(colabSessionDraft) }) {
                                    Text("Save")
                                }
                            }
                        },
                    )

                    Text(
                        text = "Wait timeout (per generation)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ColabBridge.TIMEOUT_OPTIONS_SECONDS.forEach { sec ->
                            FilterChip(
                                selected = settings.colab.timeoutSeconds == sec,
                                onClick = { viewModel.setColabTimeout(sec) },
                                label = { Text("${sec}s", style = MonoMetricStyle) },
                            )
                        }
                    }

                    Text(
                        text = "Saves PNG to ${ColabBridge.OUTPUT_DIR} inside Micro Runtime (no storage permission needed).",
                        style = MaterialTheme.typography.labelSmall,
                        color = extras.mutedText,
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = onOpenColabStudio) {
                            Text("Open Model Studio →")
                        }
                        TextButton(
                            onClick = viewModel::runColabSetup,
                            enabled = microStatus.ready && !colabBusy,
                        ) { Text("Setup script") }
                    }

                    if (!colabOutput.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        LogConsoleBlock(
                            text = colabOutput.orEmpty().take(1_200),
                            textColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Web Fetch Tool (opt-in)
        item(key = "web-panel") {
            PanelCard(
                borderColor = if (settings.webFetchEnabled) extras.warning.copy(alpha = 0.55f) else extras.glassBorder,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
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
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }

        // Execution Policy
        item(key = "policy-title") { OneUiSectionLabel("Execution policy") }
        item(key = "policy-panel") {
            PanelCard {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Smart auto-run (read-only)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Auto-run safe reads (file_list, file_read, file_search, ls/cat/git status). Writes, deletes, web_fetch & image_generate always prompt.",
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
                        .padding(horizontal = 16.dp, vertical = 6.dp),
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
            .padding(horizontal = 16.dp, vertical = 10.dp),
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
