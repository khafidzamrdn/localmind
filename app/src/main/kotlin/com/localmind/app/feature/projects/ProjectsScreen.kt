package com.localmind.app.feature.projects

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localmind.app.core.i18n.UiKey
import com.localmind.app.core.i18n.t
import com.localmind.app.core.ui.components.ConfirmDialog
import com.localmind.app.core.ui.components.EmptyState
import com.localmind.app.core.ui.components.InfoBanner
import com.localmind.app.core.ui.components.ScreenHeader
import com.localmind.app.core.ui.components.ScreenSectionTitle
import com.localmind.app.core.ui.components.StatusPill
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.util.formatFileSize
import com.localmind.app.core.workspace.WorkspaceEntry

@Composable
fun ProjectsScreen(
    viewModel: ProjectsViewModel,
    modifier: Modifier = Modifier,
) {
    val grant by viewModel.grant.collectAsStateWithLifecycle()
    val currentPath by viewModel.currentPath.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var confirmRemove by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> viewModel.onFolderPicked(uri) }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    val filteredEntries = remember(entries, filter) {
        val q = filter.trim()
        if (q.isEmpty()) entries else entries.filter { it.name.contains(q, ignoreCase = true) }
    }
    val extras = LocalMindExtras.current

    Scaffold(
        modifier = modifier.statusBarsPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                ScreenHeader(
                    title = t(UiKey.projectsTitle),
                    subtitle = t(UiKey.projectsSubtitle),
                    modifier = Modifier.padding(horizontal = 0.dp),
                    actions = {
                        if (grant != null) {
                            IconButton(onClick = viewModel::refresh, enabled = !loading) {
                                Icon(Icons.Outlined.Refresh, contentDescription = t(UiKey.actionRefresh))
                            }
                        }
                    },
                )
            }

            if (grant == null) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Outlined.FolderOpen,
                        title = t(UiKey.projectsNoWorkspaceTitle),
                        body = t(UiKey.projectsNoWorkspaceBody),
                        modifier = Modifier.padding(vertical = 28.dp),
                    ) {
                        FilledTonalButton(onClick = { folderPicker.launch(null) }) {
                            Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(t(UiKey.projectsChooseFolder))
                        }
                    }
                }
                item(key = "privacy-note") {
                    InfoBanner(
                        icon = Icons.Outlined.Lock,
                        text = "Workspace access uses Android's Storage Access Framework with a persisted grant. " +
                            "The assistant can only touch files inside the folder you pick; writes and deletes always wait for your tap.",
                    )
                }
            } else {
                val activeGrant = grant!!
                item(key = "workspace-card") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.large,
                        border = BorderStroke(1.dp, extras.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeGrant.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = t(UiKey.projectsPermission),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                                StatusPill(
                                    text = if (activeGrant.fileToolsEnabled) "tools on" else "browse only",
                                    color = if (activeGrant.fileToolsEnabled) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        extras.mutedText
                                    },
                                )
                            }

                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.Build,
                                    contentDescription = null,
                                    tint = extras.mutedText,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Workspace file tools",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Allow the assistant to list, read, search, write, and delete files here (writes/deletes need approval).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extras.mutedText,
                                    )
                                }
                                Switch(
                                    checked = activeGrant.fileToolsEnabled,
                                    onCheckedChange = viewModel::setFileToolsEnabled,
                                )
                            }

                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { folderPicker.launch(null) }) {
                                    Text(t(UiKey.projectsChangeFolder))
                                }
                                TextButton(onClick = { confirmRemove = true }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        t(UiKey.projectsRemoveAccess),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "nav-row") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (currentPath.isNotEmpty()) {
                            IconButton(onClick = viewModel::navigateUp, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = t(UiKey.actionBack))
                            }
                        }
                        Text(
                            text = if (currentPath.isEmpty()) {
                                "/${activeGrant.displayName}"
                            } else {
                                "/${activeGrant.displayName}/$currentPath"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = extras.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (loading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    }
                }

                if (entries.size > 4 || filter.isNotBlank()) {
                    item(key = "filter") {
                        OutlinedTextField(
                            value = filter,
                            onValueChange = viewModel::onFilterChange,
                            placeholder = { Text("Filter files in this folder…", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                error?.let { err ->
                    item(key = "error") {
                        InfoBanner(
                            icon = Icons.Outlined.Info,
                            tone = MaterialTheme.colorScheme.error,
                            text = err,
                        )
                    }
                }

                item(key = "files-title") {
                    ScreenSectionTitle("${t(UiKey.projectsFiles)} (${filteredEntries.size})")
                }

                if (filteredEntries.isEmpty() && !loading && error == null) {
                    item(key = "empty-folder") {
                        Text(
                            text = if (filter.isBlank()) {
                                t(UiKey.projectsEmptyFolder)
                            } else {
                                "No files match \"$filter\"."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = extras.mutedText,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                        )
                    }
                } else {
                    items(filteredEntries, key = { it.documentId }) { entry ->
                        WorkspaceEntryRow(
                            entry = entry,
                            onClick = {
                                if (entry.isDirectory) {
                                    viewModel.openFolder(entry.relativePath)
                                } else {
                                    viewModel.openFilePreview(entry)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    preview?.let { filePreview ->
        FilePreviewDialog(
            preview = filePreview,
            onDismiss = viewModel::dismissPreview,
        )
    }

    if (confirmRemove) {
        ConfirmDialog(
            title = t(UiKey.projectsRemoveTitle),
            message = t(UiKey.projectsRemoveBody),
            confirmLabel = t(UiKey.projectsRemoveAccess),
            destructive = true,
            onConfirm = viewModel::removeGrant,
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun WorkspaceEntryRow(
    entry: WorkspaceEntry,
    onClick: () -> Unit,
) {
    val extras = LocalMindExtras.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, extras.border.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (entry.isDirectory) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile,
                contentDescription = null,
                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else extras.mutedText,
                modifier = Modifier.size(19.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (entry.isDirectory) "Folder" else formatFileSize(entry.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = extras.mutedText,
                )
            }
        }
    }
}

@Composable
private fun FilePreviewDialog(
    preview: FilePreview,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(preview.entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = preview.entry.relativePath,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = LocalMindExtras.current.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column {
                if (preview.truncated) {
                    Text(
                        text = "Showing first ${preview.content.length} characters.",
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalMindExtras.current.warning,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = preview.content.ifEmpty { "(empty file)" },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(t(UiKey.actionClose)) }
        },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(preview.content)) }) {
                Text(t(UiKey.actionCopy))
            }
        },
    )
}
